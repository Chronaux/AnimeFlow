package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** KAA adapter only: matching, episode pages and CatStream extraction. */
class KaaSource(
    private val requestPage: suspend (String) -> JSONObject = { Http.jsonGet(it) }
) : AnimeProvider {
    override val id = "kaa"
    private val base = "https://kaa.lt"
    private data class CacheEntry<T>(val until: Long, val data: T)
    private val searchCache = BoundedCache<Int, CacheEntry<List<ProviderTitle>>>(64)
    private val episodesCache = BoundedCache<String, CacheEntry<List<Episode>>>(96)
    private val pageCache = BoundedCache<String, CacheEntry<JSONObject>>(256)
    private val pageLocks = KeyedMutex<String>()
    private val episodeLocks = KeyedMutex<String>()
    override fun invalidate(animeId: Int) {
        searchCache.remove(animeId)?.data.orEmpty().forEach(::invalidateTitle)
    }
    override fun invalidateTitle(title: ProviderTitle) {
        episodesCache.remove(title.slug)
        pageCache.removeIf { it.startsWith(title.slug + ":") }
    }
    override suspend fun episodeForPlayback(show: ProviderTitle, number: Int,
        all: suspend () -> List<Episode>): Episode? {
        if (number !in 1..10000) return null
        cached(episodesCache[show.slug])?.firstOrNull { it.number == number }?.let { return it }
        val page = ArrayList<Episode>()
        try {
            readEpisodes(episodePage(safeSegment(show.slug), number), page)
        } catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* Movie pages can use a separate endpoint. */ }
        return page.firstOrNull { it.number == number } ?: all().firstOrNull { it.number == number }
    }

    override suspend fun previewEpisode(show: ProviderTitle): Episode? {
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

    private fun <T> cached(entry: CacheEntry<T>?): T? =
        entry?.takeIf { it.until > System.currentTimeMillis() }?.data

    override suspend fun search(
        anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit
    ): List<ProviderTitle> = supervisorScope {
        cached(searchCache[anime.id])?.let { onResults(it); return@supervisorScope it }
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
                parseSearch(reply, anime).filter { it.score >= 55 &&
                    (anime.year == null || it.year == null || it.year == anime.year) }.also { onResults(it) }
            }
        }.awaitAll()
        val found = replies.flatten().distinctBy { it.slug }.sortedByDescending { it.score }
        if (found.isNotEmpty()) searchCache[anime.id] = CacheEntry(System.currentTimeMillis() + 4 * 60_000, found)
        found
    }

    private fun parseSearch(json: JSONObject, anime: Anime): List<ProviderTitle> {
        val list = json.optJSONArray("result") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
                val item = list.optJSONObject(i) ?: return@mapNotNull null
                val slug = item.optString("slug")
                if (!slug.matches(Regex("[A-Za-z0-9_-]+"))) return@mapNotNull null
                val en = item.optString("title_en").takeUnless { it == "null" }.orEmpty()
                val orig = item.optString("title").takeUnless { it == "null" }.orEmpty()
                val locales = item.optJSONArray("locales") ?: JSONArray()
                val japanese = (0 until locales.length()).any { locales.optString(it) == "ja-JP" }
                if (!japanese && (locales.length() > 0 || item.isNull("watch_uri"))) return@mapNotNull null
                if (!compatibleEdition(anime, en, orig, item.optString("type"))) return@mapNotNull null
                val match = listOf(anime.title, anime.englishTitle, anime.romajiTitle)
                    .filter { it.isNotBlank() }.maxOfOrNull { title ->
                        maxOf(matchScore(en.ifBlank { orig }, title),
                            matchScore(orig, title))
                    } ?: 0.0
                ProviderTitle(slug, en.ifBlank { orig }, orig,
                    item.optInt("year").takeIf { it > 1900 }, (match * 100).toInt())
            }
    }

    override suspend fun episodes(show: ProviderTitle) = episodePages(show, 1) {}.rows

    override suspend fun episodePages(show: ProviderTitle, preferred: Int,
        publish: (List<Episode>) -> Unit): EpisodeBatch = episodeLocks.withLock(show.slug) {
        cached(episodesCache[show.slug])?.let { return@withLock EpisodeBatch(it) }
        val slug = safeSegment(show.slug)
        val start = preferred.coerceIn(1, 10000)
        suspend fun fetch(number: Int): Pair<JSONObject, List<Episode>>? {
            repeat(2) { attempt ->
                try {
                    val json = episodePage(slug, number)
                    val rows = ArrayList<Episode>()
                    readEpisodes(json, rows)
                    if (rows.any { it.number == number }) return json to rows
                    pageCache.remove("$slug:$number")
                    if (number == 1 && rows.isNotEmpty()) return json to rows
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* Retry only the missing page. */ }
                if (attempt == 0) kotlinx.coroutines.delay(240)
            }
            return null
        }
        val collected = sortedMapOf<Int, Episode>()
        fun merge(rows: List<Episode>) {
            rows.forEach { collected[it.number] = it }
        }
        val initial = fetch(start)
        if (initial != null) {
            merge(initial.second)
            publish(collected.values.toList())
        }
        val index = if (start != 1 && (initial?.first?.optJSONArray("pages")?.length() ?: 0) == 0) {
            fetch(1)?.also { merge(it.second) }
        } else initial
        if (collected.isEmpty()) {
            val info = Http.jsonGet("$base/api/show/$slug")
            if (info.optString("type") == "movie") {
                val full = Regex("/(ep-[0-9]+-[a-zA-Z0-9]+)\\b").find(info.optString("watch_uri"))?.groupValues?.get(1)
                if (full != null) collected[1] = Episode(1, full, "Movie")
            }
            return@withLock EpisodeBatch(collected.values.toList(), collected.isNotEmpty())
        }
        val pages = index?.first?.optJSONArray("pages") ?: JSONArray()
        val numbers = (0 until minOf(pages.length(), 400)).mapNotNull { i ->
            pages.optJSONObject(i)?.let(::pageStart)?.takeIf { it <= 10000 }
        }
        var complete = index != null && numbers.size == pages.length()
        // Prefetch the boundary after the resume page first. Merge on the caller's dispatcher.
        val missing = (numbers + 1).distinct().filterNot(collected::containsKey)
            .sortedBy { kotlin.math.abs(it - start) }
        for (group in missing.chunked(3)) {
            val replies = supervisorScope { group.map { n -> async { fetch(n) } }.awaitAll() }
            replies.forEach { page -> if (page == null) complete = false else merge(page.second) }
            publish(collected.values.toList())
        }
        val rows = distinctThumbnails(collected.values.toList())
        complete = complete && rows.isNotEmpty() && rows.last().number == rows.size
        if (complete) episodesCache[slug] = CacheEntry(System.currentTimeMillis() + 240_000L, rows)
        EpisodeBatch(rows, complete)
    }

    /** KAA uses pages[i].eps[0] as the first episode of the page. */
    internal fun pageStart(page: JSONObject): Int? {
        val fromEps = page.optJSONArray("eps")?.optInt(0)?.takeIf { it > 0 }
        return fromEps ?: page.optInt("number").takeIf { it > 0 }
    }

    private suspend fun episodePage(slug: String, ep: Int): JSONObject {
        val key = "$slug:$ep"
        return pageLocks.withLock(key) {
            cached(pageCache[key])?.let { return@withLock it }
            val response = requestPage("$base/api/show/$slug/episodes?ep=$ep&lang=ja-JP")
            if ((response.optJSONArray("result")?.length() ?: 0) > 0) pageCache[key] = CacheEntry(System.currentTimeMillis() + 240_000, response)
            response
        }
    }

    private fun readEpisodes(json: JSONObject, output: MutableList<Episode>) {
        val rows = json.optJSONArray("result") ?: return
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val number = row.optString("episode_number").toIntOrNull() ?: continue
            val hash = row.optString("slug")
            if (number < 1 || number > 10000 || !hash.matches(Regex("[a-zA-Z0-9_-]+"))) continue
            output += Episode(number, "ep-$number-$hash", row.optString("title").takeUnless { it == "null" }.orEmpty(),
                row.optLong("duration_ms").takeIf { it > 0 }?.div(60000)?.toInt(),
                kaaThumbnail(row),
                row.optLong("duration_ms").takeIf { it > 0 }?.div(1000)?.toInt())
        }
    }

    /** All candidate HLS links, including each independent CatStream host from KAA. */
    override suspend fun streams(show: ProviderTitle, episode: Episode,
        onCandidates: suspend (List<StreamInfo>) -> Unit): List<StreamInfo> {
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
        }.distinctBy { it.optString("src") }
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
                        val routes = buildList {
                            if (candidate != null) add(candidate)
                            if (fallback != null && candidate?.url != fallback) {
                                add(StreamInfo(fallback, "https://krussdomi.com/", "https://krussdomi.com",
                                    "$serverName · HLS", candidate?.subtitles.orEmpty()))
                            }
                        }
                        if (routes.isNotEmpty()) onCandidates(routes)
                        routes
                    }
                }
            }.awaitAll()
        }.flatten()
        if (results.isEmpty()) error("Видеосерверы недоступны")
        return StreamRanking.rank(results)
    }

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


internal fun kaaThumbnail(row: JSONObject): String {
    val sizes = row.optJSONObject("thumbnail")
    val values = if (sizes == null) listOf(row.optString("thumbnail"))
        else listOf("md", "sm", "lg", "hq", "url").map { sizes.optString(it) }
    for (raw in values) {
        val value = raw.trim()
        if (AnivexaSource.safeHttps(value)) return value
        val path = value.removePrefix("/").removePrefix("image/thumbnail/")
        if (path == "null" || !path.matches(Regex("""[a-zA-Z0-9_-]+(?:/[a-zA-Z0-9_-]+)*(?:\.(?:webp|jpe?g|png))?"""))) continue
        return "https://kaa.lt/image/thumbnail/" + path + if ('.' in path) "" else ".webp"
    }
    return ""
}
