package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** KAA JSON endpoints, observed in third-party clients Oct 2026. Subject to upstream changes. */
class KaaSource(private val persistentDir: File? = null) {
    private val base = "https://kaa.lt"
    private val alternate = AnivexaSource()
    private val dunya = AnimeDunyaSource()
    private val anipm = AniPmSource()
    private data class CacheEntry<T>(val until: Long, val data: T)
    private val searchCache = ConcurrentHashMap<Int, CacheEntry<List<KaaShow>>>()
    private val episodesCache = ConcurrentHashMap<String, CacheEntry<List<Episode>>>()
    private val verifiedCache = ConcurrentHashMap<String, CacheEntry<List<StreamInfo>>>()
    private val extractionComplete = ConcurrentHashMap<String, Long>()
    private val pageCache = ConcurrentHashMap<String, CacheEntry<JSONObject>>()
    private val pageLocks = Array(32) { Mutex() }
    private val episodeLocks = Array(32) { Mutex() }
    private val discoveryCache = ConcurrentHashMap<Int, CacheEntry<List<KaaShow>>>()

    // Persistent metadata only. Never write expiring HLS URLs, cookies or tokens to disk.
    private fun fileFor(prefix: String, key: String): File? {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return persistentDir?.resolve("$prefix-$digest.json")
    }

    private suspend fun storedShows(anime: Anime): List<KaaShow> = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileFor("matches", anime.id.toString()) ?: return@withContext emptyList()
            if (!file.exists()) return@withContext emptyList()
            val json = JSONObject(file.readText())
            if (json.optInt("animeId") != anime.id || System.currentTimeMillis() - json.optLong("savedAt") > 3 * 86_400_000L)
                return@withContext emptyList()
            val rows = json.optJSONArray("shows") ?: JSONArray()
            (0 until minOf(rows.length(), 8)).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                val provider = row.optString("provider")
                val slug = row.optString("slug")
                if (provider !in listOf("kaa", "anipm", "dunya") && !provider.startsWith("anivexa:"))
                    return@mapNotNull null
                if (slug.isBlank() || slug.length > 220) return@mapNotNull null
                val year = row.optInt("year").takeIf { it > 1900 }
                if (year != null && anime.year != null && year != anime.year) return@mapNotNull null
                KaaShow(slug, row.optString("title"), row.optString("originalTitle"),
                    year, row.optInt("score").coerceIn(0, 100), provider)
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun storeShows(anime: Anime, shows: List<KaaShow>) = withContext(Dispatchers.IO) {
        if (shows.isEmpty()) return@withContext
        runCatching {
            val file = fileFor("matches", anime.id.toString()) ?: return@runCatching
            file.parentFile?.mkdirs()
            val rows = JSONArray()
            shows.distinctBy { it.provider to it.slug }.take(8).forEach { show ->
                rows.put(JSONObject().put("provider", show.provider).put("slug", show.slug)
                    .put("title", show.title).put("originalTitle", show.originalTitle)
                    .put("year", show.year).put("score", show.score))
            }
            val json = JSONObject().put("animeId", anime.id)
                .put("savedAt", System.currentTimeMillis()).put("shows", rows)
            val temp = File(file.path + ".tmp")
            temp.writeText(json.toString())
            if (!temp.renameTo(file)) { file.writeText(json.toString()); temp.delete() }
        }
    }

    private suspend fun storedEpisodes(show: KaaShow): List<Episode> = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileFor("episodes", "${show.provider}:${show.slug}")
                ?: return@withContext emptyList()
            if (!file.exists()) return@withContext emptyList()
            val json = JSONObject(file.readText())
            val now = System.currentTimeMillis()
            val yearNow = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
            val ttl = if (show.year != null && show.year < yearNow) 24 * 60 * 60_000L else 4 * 60 * 60_000L
            if (now - json.optLong("savedAt") > ttl) return@withContext emptyList()
            val rows = json.optJSONArray("episodes") ?: JSONArray()
            (0 until minOf(rows.length(), 10_000)).mapNotNull { i ->
                val ep = rows.optJSONObject(i) ?: return@mapNotNull null
                val num = ep.optInt("number")
                val slug = ep.optString("slug")
                if (num !in 1..10000 || slug.isBlank() || slug.length > 300) return@mapNotNull null
                Episode(num, slug, ep.optString("title"),
                    ep.optInt("minutes").takeIf { it > 0 },
                    ep.optString("thumbnail").takeIf { it.startsWith("https://") }.orEmpty(),
                    ep.optInt("seconds").takeIf { it > 0 })
            }
        }.getOrDefault(emptyList())
    }

    private suspend fun storeEpisodes(show: KaaShow, episodes: List<Episode>) = withContext(Dispatchers.IO) {
        if (episodes.isEmpty()) return@withContext
        runCatching {
            val file = fileFor("episodes", "${show.provider}:${show.slug}") ?: return@runCatching
            file.parentFile?.mkdirs()
            val rows = JSONArray()
            episodes.forEach { ep -> rows.put(JSONObject().put("number", ep.number)
                .put("slug", ep.slug).put("title", ep.title).put("minutes", ep.durationMinutes)
                .put("thumbnail", ep.thumbnail).put("seconds", ep.durationSeconds)) }
            val json = JSONObject().put("savedAt", System.currentTimeMillis()).put("episodes", rows)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) { file.writeText(json.toString()); tmp.delete() }
        }
    }


    private fun streamKey(show: KaaShow, episode: Episode): String =
        "${show.provider}:${show.slug}:${episode.slug}"

    /**
     * Verify a representative episode (normally episode 1) before exposing a
     * provider in the UI. Verified results arrive independently, not as one
     * all-or-nothing blocking request.
     */
    fun invalidate(animeId: Int) {
        // Explicit refresh also removes the persistent lookup for this title.
        fileFor("matches", animeId.toString())?.delete()
        // Retry must not discard caches of unrelated titles/episodes.
        val shows = discoveryCache.remove(animeId)?.data.orEmpty() +
            searchCache.remove(animeId)?.data.orEmpty()
        val known = shows.map { it.provider to it.slug }.toSet()
        for ((provider, slug) in known) {
            fileFor("episodes", "$provider:$slug")?.delete()
            episodesCache.remove("$provider:$slug")
            val prefix = "$provider:$slug:"
            verifiedCache.keys.removeAll { it.startsWith(prefix) }
            extractionComplete.keys.removeAll { it.startsWith(prefix) }
            if (provider == "kaa") {
                episodesCache.remove(slug)
                pageCache.keys.removeAll { it.startsWith("$slug:") }
            }
        }
        alternate.invalidate(animeId)
        dunya.invalidate()
        anipm.invalidate(animeId)
    }

    suspend fun discoverAvailable(anime: Anime, onFound: (KaaShow) -> Unit) = supervisorScope {
        cached(discoveryCache[anime.id])?.takeIf { it.isNotEmpty() }?.let {
            it.forEach(onFound)
            return@supervisorScope
        }
        if (discoveryCache.size > 64) discoveryCache.clear()
        val permits = Semaphore(6)
        val scheduled = ConcurrentHashMap.newKeySet<String>()
        val seen = ConcurrentHashMap.newKeySet<String>()
        val verified = java.util.Collections.synchronizedList(ArrayList<KaaShow>())

        suspend fun check(show: KaaShow) {
            if (!scheduled.add("${show.provider}:${show.slug}")) return
            permits.withPermit {
                val result = withTimeoutOrNull(if (show.provider == "anipm") 14_000L else 7000L) {
                    try {
                        val preview = previewEpisode(show) ?: return@withTimeoutOrNull null
                        var first: KaaShow? = null
                        streams(show, preview) { candidates ->
                            StreamRanking.probeAndRank(candidates) { stream ->
                                cacheVerified(show, preview, listOf(stream))
                                if (first == null) {
                                    first = show.copy(latencyMs = stream.latencyMs,
                                        hasEnglishSubs = StreamRanking.hasEnglish(stream))
                                    if (seen.add("${show.provider}:${show.slug}")) {
                                        verified.add(first!!)
                                        onFound(first!!)
                                    }
                                }
                            }
                        }
                        // A later player may expose soft subtitles missed by the first one.
                        first?.let { original ->
                            val upgraded = cached(verifiedCache[streamKey(show, preview)])
                                .orEmpty().let(StreamRanking::rank)
                                .any(StreamRanking::hasEnglish)
                            if (upgraded && !original.hasEnglishSubs) {
                                val richer = original.copy(hasEnglishSubs = true)
                                synchronized(verified) {
                                    val index = verified.indexOfFirst { it.provider == show.provider && it.slug == show.slug }
                                    if (index >= 0) verified[index] = richer
                                }
                                onFound(richer)
                            }
                        }
                        first
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        null
                    }
                }
                if (result != null && seen.add("${show.provider}:${show.slug}")) {
                    verified.add(result)
                    onFound(result)
                }
            }
        }

        // Verify remembered IDs first; bypass all title-search APIs on a hit.
        val previous = storedShows(anime)
        if (previous.isNotEmpty()) {
            val checks = previous.take(6).map { candidate -> launch { check(candidate) } }
            checks.forEach { it.join() }
            val ready = synchronized(verified) { verified.toList() }
            if (ready.isNotEmpty()) {
                discoveryCache[anime.id] = CacheEntry(System.currentTimeMillis() + 90_000L, ready)
                return@supervisorScope
            }
        }
        val kaaJob = launch {
            try {
                search(anime) { matches ->
                    matches.filter { it.score >= 55 && (anime.year == null || it.year == null ||
                        it.year == anime.year) }.take(2).forEach { candidate ->
                        launch { check(candidate) }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { }
        }
        val extraJob = launch {
            try {
                alternate.discoverProgressively(anime) { candidate -> check(candidate) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) { }
        }
        val dunyaJob = launch {
            try { dunya.show(anime)?.let { check(it) } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
        }
        val anipmJob = launch {
            try { withTimeoutOrNull(22_000L) { anipm.show(anime)?.let { check(it) } } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
        }
        kaaJob.join()
        extraJob.join()
        dunyaJob.join()
        anipmJob.join()
        // Reuse successful checks when navigating back.
        val finalResults = synchronized(verified) { verified.toList() }
        discoveryCache[anime.id] = CacheEntry(System.currentTimeMillis() + 90_000L, finalResults)
        storeShows(anime, finalResults)
    }

    private suspend fun previewEpisode(show: KaaShow): Episode? {
        if (show.provider != "kaa") {
            return episodes(show).firstOrNull { it.number == 1 } ?: episodes(show).firstOrNull()
        }
        cached(episodesCache[show.slug])?.let { episodes ->
            return episodes.firstOrNull { it.number == 1 } ?: episodes.firstOrNull()
        }
        // Fetch the first page, not all 25 pages, while checking availability.
        val result = ArrayList<Episode>()
        try {
            readEpisodes(episodePage(safeSegment(show.slug), 1), result)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // Movies may have no paginated episode endpoint.
            return episodes(show).firstOrNull()
        }
        return result.firstOrNull { it.number == 1 } ?: result.minByOrNull { it.number }
            ?: episodes(show).firstOrNull()
    }

    /**
     * Return to independent KAA when a selected provider only offers embeds.
     * Avoid wrong-season playback: require a good title/year match and episode.
     */
    suspend fun alternatives(
        anime: Anime, episodeNumber: Int, exclude: String?,
        onStreams: suspend (List<StreamInfo>) -> Unit
    ) = supervisorScope {
        launch {
            try {
                if (exclude != "anipm") anipm.show(anime)?.let { show ->
                    episodes(show).firstOrNull { it.number == episodeNumber }?.let { ep ->
                        streams(show, ep, onStreams)
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
        }
        launch {
            try {
                if (exclude != "dunya") dunya.show(anime)?.let { show ->
                    episodes(show).firstOrNull { it.number == episodeNumber }?.let { ep ->
                        onStreams(streams(show, ep))
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
        }
        launch {
            alternate.availableStreams(anime, episodeNumber, exclude, onStreams)
        }
        launch {
            if (exclude != "kaa") try { onStreams(fallbackFromKaa(anime, episodeNumber)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { }
        }
    }

    private suspend fun fallbackFromKaa(anime: Anime, episodeNumber: Int): List<StreamInfo> {
        val plausible = search(anime)
            .filter { it.score >= 55 && (anime.year == null ||
                it.year == null || it.year == anime.year) }.take(2)
        for (show in plausible) {
            val ep = try { episodes(show).firstOrNull { it.number == episodeNumber } }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { null }
            if (ep == null) continue
            try { return streams(show, ep) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { continue }
        }
        return emptyList()
    }

    private fun <T> cached(entry: CacheEntry<T>?): T? =
        entry?.takeIf { it.until > System.currentTimeMillis() }?.data

    suspend fun search(
        anime: Anime, onResults: (List<KaaShow>) -> Unit = {}
    ): List<KaaShow> = supervisorScope {
        cached(searchCache[anime.id])?.let { onResults(it); return@supervisorScope it }
        if (searchCache.size > 64) searchCache.clear()
        val terms = searchTerms(anime).take(4)
        val replies = terms.map { term ->
            async {
                val reply = try {
                    withTimeoutOrNull(6500L) {
                        Http.jsonPost("$base/api/fsearch",
                            JSONObject().put("query", term).put("page", 1))
                    } ?: JSONObject()
                }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { JSONObject() }
                parseSearch(reply, anime).also(onResults)
            }
        }.awaitAll()
        val found = replies.flatten().distinctBy { it.slug }.sortedByDescending { it.score }
        searchCache[anime.id] = CacheEntry(System.currentTimeMillis() + 4 * 60_000, found)
        found
    }

    private fun parseSearch(json: JSONObject, anime: Anime): List<KaaShow> {
        val list = json.optJSONArray("result") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
                val item = list.optJSONObject(i) ?: return@mapNotNull null
                val slug = item.optString("slug")
                if (!slug.matches(Regex("[A-Za-z0-9_-]+"))) return@mapNotNull null
                val en = item.optString("title_en").takeUnless { it == "null" }.orEmpty()
                val orig = item.optString("title").takeUnless { it == "null" }.orEmpty()
                val locales = item.optJSONArray("locales") ?: JSONArray()
                val japanese = (0 until locales.length()).any { locales.optString(it) == "ja-JP" }
                if (!japanese && item.isNull("watch_uri")) return@mapNotNull null
                val match = listOf(anime.title, anime.englishTitle, anime.romajiTitle)
                    .filter { it.isNotBlank() }.maxOfOrNull { title ->
                        maxOf(matchScore(en.ifBlank { orig }, title),
                            matchScore(orig, title))
                    } ?: 0.0
                KaaShow(slug, en.ifBlank { orig }, orig,
                    item.optInt("year").takeIf { it > 1900 }, (match * 100).toInt())
            }
    }

    suspend fun episodes(show: KaaShow): List<Episode> {
        val key = "${show.provider}:${show.slug}"
        cached(episodesCache[key])?.let { return it }
        storedEpisodes(show).takeIf { it.isNotEmpty() }?.let {
            episodesCache[key] = CacheEntry(System.currentTimeMillis() + 4 * 60_000L, it)
            return it
        }
        val results = networkEpisodes(show)
        if (results.isNotEmpty()) {
            episodesCache[key] = CacheEntry(System.currentTimeMillis() + 4 * 60_000L, results)
            storeEpisodes(show, results)
        }
        return results
    }

    private suspend fun networkEpisodes(show: KaaShow): List<Episode> {
        if (episodesCache.size > 96) episodesCache.clear()
        if (show.provider == "anipm") return anipm.episodes(show)
        if (show.provider == "dunya") return dunya.episodes(show)
        if (show.provider != "kaa") return alternate.episodes(show)
        cached(episodesCache[show.slug])?.let { return it }
        return episodeLocks[(show.slug.hashCode() and Int.MAX_VALUE) % episodeLocks.size].withLock {
        cached(episodesCache[show.slug])?.let { return@withLock it }
        val slug = safeSegment(show.slug)
        val first = try { episodePage(slug, 1) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { JSONObject() }
        if ((first.optJSONArray("result")?.length() ?: 0) == 0) {
            val showInfo = Http.jsonGet("$base/api/show/$slug")
            if (showInfo.optString("type") == "movie") {
                val full = Regex("/(ep-[0-9]+-[a-zA-Z0-9]+)\\b").find(showInfo.optString("watch_uri"))?.groupValues?.get(1)
                if (full != null) return@withLock listOf(Episode(1, full, "Movie")).also {
                    episodesCache[slug] = CacheEntry(System.currentTimeMillis() + 4 * 60_000, it)
                }
            }
        }
        val collected = ArrayList<Episode>()
        readEpisodes(first, collected)
        val pages = first.optJSONArray("pages") ?: JSONArray()
        // Parallel page requests with bounded concurrency and graceful partial failures.
        val pageNumbers = (1 until minOf(pages.length(), 400)).mapNotNull { i ->
            pages.optJSONObject(i)?.let(::pageStart)?.takeIf { it > 1 }
        }.distinct()
        val more = supervisorScope {
            val permits = Semaphore(4)
            pageNumbers.map { n ->
                async {
                    permits.withPermit {
                        try { episodePage(slug, n) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { null }
                    }
                }
            }.awaitAll()
        }
        more.filterNotNull().forEach { readEpisodes(it, collected) }
        collected.distinctBy { it.number }.sortedBy { it.number }.also {
            episodesCache[slug] = CacheEntry(System.currentTimeMillis() + 4 * 60_000, it)
        }
        }
    }

    /** KAA uses pages[i].eps[0] as the first episode of the page. */
    internal fun pageStart(page: JSONObject): Int? {
        val fromEps = page.optJSONArray("eps")?.optInt(0)?.takeIf { it > 0 }
        return fromEps ?: page.optInt("number").takeIf { it > 0 }
    }

    private suspend fun episodePage(slug: String, ep: Int): JSONObject {
        val key = "$slug:$ep"
        return pageLocks[(key.hashCode() and Int.MAX_VALUE) % pageLocks.size].withLock {
            cached(pageCache[key])?.let { return@withLock it }
            val response = Http.jsonGet("$base/api/show/$slug/episodes?ep=$ep&lang=ja-JP")
            if (pageCache.size > 256) pageCache.clear()
            pageCache[key] = CacheEntry(System.currentTimeMillis() + 240_000, response)
            response
        }
    }

    internal fun cacheVerified(show: KaaShow, episode: Episode, streams: List<StreamInfo>) {
        val key = streamKey(show, episode)
        if (verifiedCache.size > 128) verifiedCache.clear()
        verifiedCache.compute(key) { _, old -> CacheEntry(System.currentTimeMillis() + 90_000,
            StreamRanking.verified(cached(old).orEmpty() + streams)) }
    }

    fun reject(show: KaaShow, episode: Episode, stream: StreamInfo) {
        StreamRanking.invalidate(stream)
        val key = streamKey(show, episode)
        extractionComplete.remove(key)
        verifiedCache.computeIfPresent(key) { _, old -> old.copy(data = old.data.filterNot { it.url == stream.url }) }
    }

    suspend fun preload(show: KaaShow, episode: Episode) {
        streams(show, episode) { candidates ->
            StreamRanking.probeAndRank(candidates) { cacheVerified(show, episode, listOf(it)) }
        }
    }

    private fun readEpisodes(json: JSONObject, output: MutableList<Episode>) {
        val rows = json.optJSONArray("result") ?: return
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val number = row.optInt("episode_number")
            val hash = row.optString("slug")
            if (number < 1 || number > 10000 || !hash.matches(Regex("[a-zA-Z0-9_-]+"))) continue
            output += Episode(number, "ep-$number-$hash", row.optString("title").takeUnless { it == "null" }.orEmpty(),
                row.optLong("duration_ms").takeIf { it > 0 }?.div(60000)?.toInt(),
                row.optJSONObject("thumbnail")?.optString("sm")?.takeIf {
                    it.matches(Regex("[a-zA-Z0-9/_-]+"))
                }?.let { "$base/image/thumbnail/$it.webp" }.orEmpty(),
                row.optLong("duration_ms").takeIf { it > 0 }?.div(1000)?.toInt())
        }
    }

    /** All candidate HLS links, including each independent CatStream host from KAA. */
    suspend fun streams(show: KaaShow, episode: Episode,
        onCandidates: suspend (List<StreamInfo>) -> Unit = {}): List<StreamInfo> {
        if (verifiedCache.size > 128) verifiedCache.clear()
        val key = streamKey(show, episode)
        val previous = cached(verifiedCache[key]).orEmpty()
        if (previous.isNotEmpty()) {
            onCandidates(previous)
            if ((extractionComplete[key] ?: 0) > System.currentTimeMillis()) return previous
            // A details-screen check may have been cancelled after its first result.
            // Keep that instant start, then finish collecting the remaining backups.
        }
        fun complete(candidates: List<StreamInfo>): List<StreamInfo> {
            if (extractionComplete.size > 128) extractionComplete.clear()
            extractionComplete[key] = System.currentTimeMillis() + 90_000
            return StreamRanking.rank(previous + candidates)
        }
        if (show.provider == "anipm") return complete(anipm.streams(show, episode, onCandidates))
        if (show.provider == "dunya") return complete(dunya.streams(show, episode).also { onCandidates(it) })
        if (show.provider != "kaa") return complete(alternate.streams(show, episode).also { onCandidates(it) })
        val data = Http.jsonGet("$base/api/show/${safeSegment(show.slug)}/episode/${safeSegment(episode.slug)}")
        val servers = data.optJSONArray("servers") ?: JSONArray()
        val inputs = (0 until minOf(servers.length(), 12)).mapNotNull { i ->
            val item = servers.optJSONObject(i) ?: return@mapNotNull null
            val src = item.optString("src")
            val uri = runCatching { Uri.parse(src) }.getOrNull() ?: return@mapNotNull null
            if (uri.scheme != "https") return@mapNotNull null
            val host = uri.host.orEmpty().lowercase()
            if (host.isBlank()) return@mapNotNull null
            val knownPlayer = host == "krussdomi.com" || host.endsWith(".krussdomi.com")
            val videoId = uri.getQueryParameter("id")?.takeIf {
                it.matches(Regex("[a-zA-Z0-9_-]{6,160}"))
            }
            // Do not read arbitrary embed pages. For hosts other than the
            // known KAA player only use an ID to form a fixed, known CDN URL.
            if (!knownPlayer && videoId == null) return@mapNotNull null
            item
        }
        val results = supervisorScope {
            val permits = Semaphore(3)
            inputs.map { item ->
                async {
                    permits.withPermit {
                        val src = item.optString("src")
                        val uri = Uri.parse(src)
                        val serverName = item.optString("name", "CatStream")
                        val fallback = uri.getQueryParameter("id")?.takeIf {
                            it.matches(Regex("[a-zA-Z0-9_-]{6,160}"))
                        }?.let { "https://hls.krussdomi.com/manifest/$it/master.m3u8" }
                        val candidate = try {
                            val trustedHost = uri.host.orEmpty().lowercase()
                            val inspect = trustedHost == "krussdomi.com" ||
                                trustedHost.endsWith(".krussdomi.com")
                            val inspection = if (inspect) withTimeoutOrNull(5000) { KaaPlayerParser.inspect(Http.textGet(src)) }
                                else null
                            val parsed = inspection?.parsed
                            val playback = parsed?.url ?: fallback
                            if (playback == null) null else StreamInfo(
                                playback, "https://krussdomi.com/", "https://krussdomi.com",
                                serverName, parsed?.subtitles ?: emptyList(),
                                inspection?.reason ?: "KAA CDN", format = parsed?.format ?: "hls"
                            )
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (_: Exception) {
                            fallback?.let {
                                StreamInfo(it, "https://krussdomi.com/", "https://krussdomi.com",
                                    "$serverName · HLS")
                            }
                        }
                        candidate?.also { onCandidates(listOf(it)) }
                    }
                }
            }.awaitAll()
        }.filterNotNull()
        if (results.isEmpty()) error("Видеосерверы недоступны")
        return complete(results)
    }

    suspend fun stream(show: KaaShow, episode: Episode): StreamInfo =
        streams(show, episode).first()

    /** Extra short queries cover different season naming conventions on KAA. */
    internal fun searchTerms(anime: Anime): List<String> {
        val titles = listOf(anime.englishTitle, anime.romajiTitle, anime.title)
            .filter { it.isNotBlank() }.distinct()
        val queries = LinkedHashSet<String>()
        for (raw in titles) {
            val clean = raw.replace(Regex("[^A-Za-z0-9 ]"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (clean.length < 3) continue
            val words = clean.split(" ")
            queries.add(clean.take(70))
            if (words.size >= 3) {
                queries.add(words.take(3).joinToString(" "))
                queries.add(words.take(2).joinToString(" "))
            }
            if (clean.contains("Steel Ball Run", ignoreCase = true))
                queries.add("Steel Ball Run")
        }
        val filtered = queries.filter { it.length >= 3 }
        // The distinctive short title is far more useful than the franchise prefix.
        return (filtered.filter { it.equals("Steel Ball Run", true) } +
            filtered.filterNot { it.equals("Steel Ball Run", true) }).distinct().take(6)
    }

    private fun safeSegment(value: String): String = value.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) }
        ?: throw IllegalArgumentException("Недопустимый идентификатор источника")

    private fun matchScore(a: String, b: String): Double {
        fun tokens(s: String) = s.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.length > 1 }.toSet()
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val overlap = (2.0 * ta.intersect(tb).size) / (ta.size + tb.size)
        // Strong shared multi-word subtitles (e.g. "Steel Ball Run") can be
        // buried in different franchise prefixes, without being a wrong season.
        val common = ta.intersect(tb)
        return if (common.size >= 3 && common.sumOf { it.length } >= 12)
            maxOf(overlap, 0.62) else overlap
    }
}

