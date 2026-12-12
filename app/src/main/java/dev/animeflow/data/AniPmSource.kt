package dev.animeflow.data

import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import org.json.JSONArray
import org.json.JSONObject

/** Independent public Ani.pm/Settlar adapter. IDs are verified before any playback session is opened. */
internal class AniPmSource(
    private val base: String = "https://ani.pm",
    val providerId: String = "anipm",
    private val request: suspend (String, Map<String, String>) -> JSONObject = { url, headers -> Http.jsonGet(url, headers) }
) {
    private val label = AnivexaSource.name(providerId)
    private val embedBase = "https://embed.settlar.io"
    private data class Cached<T>(val until: Long, val value: T)
    private val shows = ConcurrentHashMap<Int, Cached<ProviderTitle>>()
    private val bootstrapCache = ConcurrentHashMap<String, Cached<JSONObject>>()
    private val locks = KeyedMutex<Int>()
    private val bootstrapLocks = KeyedMutex<String>()
    private fun <T> fresh(entry: Cached<T>?): T? = entry?.takeIf { it.until > System.currentTimeMillis() }?.value
    private fun headers(referer: String = "$base/"): Map<String, String> = mapOf(
        "Referer" to referer, "Origin" to URI(referer).let { "${it.scheme}://${it.host}" })
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun invalidate(id: Int) {
        shows.remove(id)
        bootstrapCache.keys.removeAll { it.startsWith("$id:") }
    }

    suspend fun show(anime: Anime): ProviderTitle? = locks.withLock(anime.id) {
        fresh(shows[anime.id])?.let { return@withLock it }
        val terms = listOf(anime.englishTitle, anime.romajiTitle, anime.title).filter { it.isNotBlank() }.distinct().take(2)
        for (term in terms) {
            val response = try { request("$base/api/anime/search?q=${encode(term)}", headers()) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { continue }
            val rows = response.optJSONArray("items") ?: response.optJSONArray("results")
                ?: response.optJSONArray("data") ?: continue
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i) ?: continue
                if (!identityMatches(item, anime.id, anime.malId)) continue
                val source = item.optString("source").ifBlank { item.optString("provider") }.lowercase()
                val id = if (source == "anilist") anime.id.toString() else item.optString("id")
                if (source !in setOf("settlar", "anilist") || !id.matches(Regex("[0-9]{1,12}"))) continue
                val show = ProviderTitle("${anime.id}:$source:$id", anime.title, "", anime.year, 100, providerId)
                val data = try { bootstrap(show, 1, anime.malId) }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { continue }
                if (parseEpisodes(data).isEmpty()) continue
                if (shows.size > 96) shows.clear()
                shows[anime.id] = Cached(System.currentTimeMillis() + 10 * 60_000, show)
                return@withLock show
            }
        }
        null
    }

    private suspend fun bootstrap(show: ProviderTitle, episode: Int, malId: Int? = null): JSONObject {
        val parts = show.slug.split(':')
        require(parts.size == 3 && parts[0].toIntOrNull()?.let { it > 0 } == true && parts[1] in setOf("settlar", "anilist") &&
            parts[2].matches(Regex("[0-9]{1,12}")) && episode in 1..10000)
        val key = "${show.slug}:$episode"
        return bootstrapLocks.withLock(key) {
        fresh(bootstrapCache[key])?.let { return@withLock it }
        val data = request("$base/api/anime/playback-bootstrap/${parts[1]}/${parts[2]}?ep=$episode&lang=sub&routes=e4", headers())
        require(identityMatches(data.optJSONObject("core") ?: JSONObject(), parts[0].toInt(), malId)) { "Ani.pm: другой тайтл" }
        require(data.optString("effectiveLanguage", "sub") == "sub") { "Ani.pm: японская версия недоступна" }
        if (bootstrapCache.size > 128) bootstrapCache.clear()
        bootstrapCache[key] = Cached(System.currentTimeMillis() + 60_000, data)
        data
        }
    }

    suspend fun episodes(show: ProviderTitle): List<Episode> = parseEpisodes(bootstrap(show, 1))

    suspend fun streams(show: ProviderTitle, episode: Episode,
        onCandidates: suspend (List<StreamInfo>) -> Unit = {}): List<StreamInfo> = supervisorScope {
        val data = bootstrap(show, episode.number)
        require(parseEpisodes(data).any { it.number == episode.number }) { "Ani.pm: серия недоступна" }
        val packages = data.optJSONObject("anipmPackages")?.optJSONObject("episodes")
            ?: data.optJSONObject("packages")?.optJSONObject("episodes")
        val info = packages?.optJSONObject(episode.number.toString()) ?: JSONObject()
        require(info.optBoolean("sub")) { "Ani.pm: версия с субтитрами недоступна" }
        val selection = data.optString("settlarSelection").takeIf { it.isNotBlank() && it != "null" }
            ?: error("Ani.pm: сессия не получена")
        val result = java.util.Collections.synchronizedList(ArrayList<StreamInfo>())
        val channels = listOf("sub") + if (info.optBoolean("subhard")) listOf("subhard") else emptyList()
        val jobs = channels.map { channel -> launch {
            try {
                // Soft subtitles get a head start; the baked-in version remains a backup.
                if (channel == "subhard") delay(250)
                val session = request("$base/api/anime/settlar/session?selection=${encode(selection)}&provider=anipm&ep=${episode.number}&channel=$channel&telemetry=0", headers())
                val embed = session.optString("embedUrl").ifBlank { session.optString("url") }
                val direct = parseSources(session, channel == "subhard", "$base/")
                    .filterNot { embedToken(it.url) != null }
                if (direct.isNotEmpty()) {
                    result.addAll(direct)
                    onCandidates(direct)
                }
                val token = embedToken(embed) ?: return@launch
                val source = request("$embedBase/api/embed/session?t=${encode(token)}", headers(embed))
                val variants = parseSources(source, channel == "subhard")
                if (variants.isNotEmpty()) {
                    result.addAll(variants)
                    onCandidates(variants)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Other channels and the independent primary source remain available. */ }
        } }
        // supervisorScope waits for the channel jobs before returning the merged result.
        // The callback above exposes each result as soon as that channel resolves.
        jobs.forEach { it.join() }
        StreamRanking.rank(synchronized(result) { result.toList() })
    }

    internal fun parseSource(data: JSONObject, hardSub: Boolean = false): StreamInfo? =
        parseSources(data, hardSub).firstOrNull()

    internal fun parseSources(data: JSONObject, hardSub: Boolean, defaultReferer: String = "$embedBase/"): List<StreamInfo> {
        val variants = mutableListOf<StreamInfo>()
        fun add(value: Any?, name: String = "") {
            val item = when (value) {
                is JSONObject -> value
                is String -> JSONObject().put("url", value)
                else -> return
            }
            val url = listOf("source", "url", "src", "file", "streamUrl").firstNotNullOfOrNull {
                item.optString(it).takeIf(AnivexaSource::safeHttps)
            } ?: return
            val kind = item.optString("type").ifBlank { item.optString("kind").ifBlank { data.optString("kind", "hls") } }.lowercase()
            if (kind !in setOf("hls", "dash", "mp4")) return
            val audio = item.optString("audioLang").ifBlank { item.optString("audio") }.ifBlank {
                data.optString("audioLang").ifBlank { data.optString("audio") }
            }
            if (!originalAudio(audio)) return
            val rows = item.optJSONArray("subtitles") ?: item.optJSONArray("tracks")
                ?: data.optJSONArray("subtitles") ?: data.optJSONArray("tracks") ?: JSONArray()
            val tracks = (0 until rows.length()).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                if (row.optString("kind") in setOf("chapters", "thumbnails")) return@mapNotNull null
                val src = row.optString("url").ifBlank { row.optString("src").ifBlank { row.optString("file") } }
                    .takeIf(AnivexaSource::safeHttps) ?: return@mapNotNull null
                val caption = row.optString("label").ifBlank { row.optString("srclang", "Субтитры") }
                SubtitleTrack(normalizeSubtitleLanguage(row.optString("srclang").ifBlank { row.optString("lang") }, caption),
                    caption, src, subtitleMimeType(src, row.optString("type")))
            }.distinctBy { it.url }
            val server = item.optString("serverName").ifBlank { item.optJSONObject("server")?.optString("name").orEmpty() }
                .ifBlank { item.optString("server") }.ifBlank { item.optString("name") }.ifBlank { name }.take(40)
            val referer = item.optString("referer").takeIf(AnivexaSource::safeHttps) ?: defaultReferer
            val title = listOf(label, server, if (hardSub) "встроенные субтитры" else "soft-subs")
                .filter { it.isNotBlank() }.joinToString(" · ")
            variants += StreamInfo(url, referer, "https://${URI(referer).rawAuthority}", title, tracks,
                format = kind, hardSub = hardSub, maxVideoHeight = VideoQuality.providerHeight(item))
        }
        add(data)
        for (key in listOf("sources", "servers")) {
            data.optJSONArray(key)?.let { rows -> repeat(minOf(rows.length(), 16)) { add(rows.opt(it)) } }
            data.optJSONObject(key)?.let { obj ->
                obj.keys().asSequence().take(16).forEach { add(obj.opt(it), it) }
            }
        }
        return StreamRanking.rank(variants)
    }

    internal fun parseEpisodes(data: JSONObject): List<Episode> {
        val rows = data.optJSONObject("core")?.optJSONArray("episodes") ?: JSONArray()
        val packages = data.optJSONObject("anipmPackages")?.optJSONObject("episodes")
            ?: data.optJSONObject("packages")?.optJSONObject("episodes") ?: JSONObject()
        return (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val number = row.optInt("number").takeIf { it in 1..10000 } ?: return@mapNotNull null
            if (!packages.optJSONObject(number.toString()).let { it?.optBoolean("sub") == true }) return@mapNotNull null
            Episode(number, number.toString(), row.optString("title").takeUnless { it == "null" }.orEmpty(),
                row.optInt("runtimeSeconds").takeIf { it > 0 }?.div(60),
                row.optString("thumbnail").takeIf(AnivexaSource::safeHttps).orEmpty(),
                row.optInt("runtimeSeconds").takeIf { it > 0 })
        }.distinctBy { it.number }.sortedBy { it.number }
    }

    companion object {
        internal fun identityMatches(item: JSONObject, anilistId: Int, malId: Int?): Boolean {
            val aid = item.optString("anilistId").toIntOrNull()
            val mid = item.optInt("malId").takeIf { it > 0 }
            if (aid != null && aid != anilistId) return false
            if (malId != null && mid != null && mid != malId) return false
            return aid == anilistId || (malId != null && mid == malId)
        }
        internal fun embedToken(value: String): String? = runCatching {
            val uri = URI(value)
            if (uri.scheme != "https" || uri.host != "embed.settlar.io" || uri.userInfo != null) return null
            uri.rawQuery.orEmpty().split('&').firstNotNullOfOrNull {
                val pair = it.split('=', limit = 2)
                if (pair.firstOrNull() == "t" && pair.size == 2)
                    URLDecoder.decode(pair[1], "UTF-8").takeIf { token -> token.isNotBlank() && token.length <= 8192 } else null
            }
        }.getOrNull()
    }
}
