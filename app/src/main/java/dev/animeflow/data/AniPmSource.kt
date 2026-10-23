package dev.animeflow.data

import java.net.URI
import java.net.URLEncoder
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject

/** Independent public Ani.pm/Settlar adapter. IDs are verified before any playback session is opened. */
internal class AniPmSource(
    private val request: suspend (String, Map<String, String>) -> JSONObject = { url, headers -> Http.jsonGet(url, headers) }
) {
    private val base = "https://ani.pm"
    private val embedBase = "https://embed.settlar.io"
    private data class Cached<T>(val until: Long, val value: T)
    private val shows = ConcurrentHashMap<Int, Cached<ProviderTitle>>()
    private val bootstrapCache = ConcurrentHashMap<String, Cached<JSONObject>>()
    private val locks = Array(32) { Mutex() }
    private val bootstrapLocks = Array(32) { Mutex() }
    private fun <T> fresh(entry: Cached<T>?): T? = entry?.takeIf { it.until > System.currentTimeMillis() }?.value
    private fun headers(referer: String = "$base/"): Map<String, String> = mapOf(
        "Referer" to referer, "Origin" to URI(referer).let { "${it.scheme}://${it.host}" })
    private fun encode(value: String): String = URLEncoder.encode(value, "UTF-8")

    fun invalidate(id: Int) {
        shows.remove(id)
        bootstrapCache.keys.removeAll { it.startsWith("$id:") }
    }

    suspend fun show(anime: Anime): ProviderTitle? = locks[(anime.id and Int.MAX_VALUE) % locks.size].withLock {
        fresh(shows[anime.id])?.let { return@withLock it }
        val terms = listOf(anime.englishTitle, anime.romajiTitle, anime.title).filter { it.isNotBlank() }.distinct().take(2)
        for (term in terms) {
            val response = try { request("$base/api/anime/search?q=${encode(term)}", headers()) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { continue }
            val rows = response.optJSONArray("items") ?: continue
            for (i in 0 until rows.length()) {
                val item = rows.optJSONObject(i) ?: continue
                if (!identityMatches(item, anime.id, anime.malId)) continue
                val source = item.optString("source")
                val id = item.optString("id")
                if (source != "settlar" || !id.matches(Regex("[0-9]{1,12}"))) continue
                val show = ProviderTitle("${anime.id}:$source:$id", anime.title, "", anime.year, 100, "anipm")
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
        require(parts.size == 3 && parts[0].toIntOrNull()?.let { it > 0 } == true && parts[1] == "settlar" &&
            parts[2].matches(Regex("[0-9]{1,12}")) && episode in 1..10000)
        val key = "${show.slug}:$episode"
        return bootstrapLocks[(key.hashCode() and Int.MAX_VALUE) % bootstrapLocks.size].withLock {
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
                if (channel == "subhard") delay(1200)
                val session = request("$base/api/anime/settlar/session?selection=${encode(selection)}&provider=anipm&ep=${episode.number}&channel=$channel&telemetry=0", headers())
                val embed = session.optString("embedUrl").ifBlank { session.optString("url") }
                val token = embedToken(embed) ?: error("Ani.pm: некорректная сессия плеера")
                val source = request("$embedBase/api/embed/session?t=${encode(token)}", headers(embed))
                val stream = parseSource(source, channel == "subhard") ?: return@launch
                result.add(stream)
                onCandidates(listOf(stream))
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Other channels and the independent primary source remain available. */ }
        } }
        // supervisorScope waits for the channel jobs before returning the merged result.
        // The callback above exposes each result as soon as that channel resolves.
        jobs.forEach { it.join() }
        StreamRanking.rank(synchronized(result) { result.toList() })
    }

    internal fun parseSource(data: JSONObject, hardSub: Boolean = false): StreamInfo? {
        val url = data.optString("source").takeIf(AnivexaSource::safeHttps) ?: return null
        if (data.optString("kind", "hls") != "hls") return null
        val audio = data.optString("audioLang").lowercase()
        if (audio.isNotBlank() && audio !in listOf("ja", "jpn", "japanese", "und")) return null
        val rows = data.optJSONArray("subtitles") ?: data.optJSONArray("tracks") ?: JSONArray()
        val tracks = (0 until rows.length()).mapNotNull { i ->
            val row = rows.optJSONObject(i) ?: return@mapNotNull null
            val src = row.optString("url").ifBlank { row.optString("src").ifBlank { row.optString("file") } }
                .takeIf(AnivexaSource::safeHttps) ?: return@mapNotNull null
            val label = row.optString("label").ifBlank { row.optString("srclang", "Субтитры") }
            SubtitleTrack(normalizeSubtitleLanguage(row.optString("srclang").ifBlank { row.optString("lang") }, label),
                label, src, subtitleMimeType(src, row.optString("type")))
        }.distinctBy { it.url }
        return StreamInfo(url, "$embedBase/", embedBase,
            if (hardSub) "Ani.pm · встроенные субтитры" else "Ani.pm · soft-subs", tracks,
            format = "hls", hardSub = hardSub)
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
