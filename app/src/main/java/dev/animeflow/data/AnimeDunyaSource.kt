package dev.animeflow.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap

/** Independent MAL-ID adapter: does not rely on the availability of Anivexa. */
internal class AnimeDunyaSource {
    private val base = "https://anime-dunya.com"
    private val cache = ConcurrentHashMap<String, Pair<Long, List<Episode>>>()
    private val locks = Array(16) { Mutex() }

    fun invalidate() { cache.clear() }

    fun show(anime: Anime): ProviderTitle? = anime.malId?.takeIf { it > 0 }?.let {
        ProviderTitle(it.toString(), anime.title, "", anime.year, 100, "dunya")
    }

    suspend fun episodes(show: ProviderTitle): List<Episode> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        return locks[(show.slug.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
            cache[show.slug]?.takeIf { it.first > System.currentTimeMillis() }?.let { return@withLock it.second }
            val rows = field(Http.textGet("$base/en/anime/$id", "$base/"), "episodes") as? JSONArray
                ?: return@withLock emptyList()
            val result = (0 until rows.length()).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                if (row.isNull("streamId")) return@mapNotNull null
                val number = row.optInt("episodeNumber").takeIf { it in 1..10000 } ?: return@mapNotNull null
                val translations = row.optJSONArray("translations")
                val english = translations?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }
                    .firstOrNull { it.optString("language") == "en" } }
                Episode(number, number.toString(), english?.optString("title").orEmpty())
            }.distinctBy { it.number }.sortedBy { it.number }
            if (cache.size >= 64) cache.clear()
            cache[show.slug] = (System.currentTimeMillis() + 240_000) to result
            result
        }
    }

    suspend fun streams(show: ProviderTitle, episode: Episode): List<StreamInfo> {
        val id = show.slug.toIntOrNull()?.takeIf { it > 0 } ?: return emptyList()
        val html = Http.textGet("$base/en/play/$id/${episode.number}", "$base/")
        return parseStreams(html)
    }

    internal fun parseStreams(html: String): List<StreamInfo> {
        val data = field(html, "stream") as? JSONObject ?: return emptyList()
        val url = data.optString("source").takeIf(AnivexaSource::safeHttps) ?: return emptyList()
        val rows = data.optJSONArray("subtitles") ?: JSONArray()
        val tracks = (0 until rows.length()).mapNotNull { i ->
            val item = rows.optJSONObject(i) ?: return@mapNotNull null
            val src = item.optString("src").takeIf(AnivexaSource::safeHttps) ?: return@mapNotNull null
            val label = item.optString("label").ifBlank { item.optString("srclang") }
            SubtitleTrack(normalizeSubtitleLanguage(item.optString("srclang"), label), label, src,
                subtitleMimeType(src, item.optString("type")))
        }
        return listOf(StreamInfo(url, "$base/", base, "AnimeDunya", tracks))
    }

    /** Decode Next.js string serialization first; then parse JSON with proper string escaping. */
    internal fun field(html: String, name: String): Any? {
        val pattern = Regex("<script[^>]*>self\\.__next_f\\.push\\((.*?)\\)</script>", RegexOption.DOT_MATCHES_ALL)
        val fragments = pattern.findAll(html).mapNotNull { match ->
            runCatching { JSONArray(match.groupValues[1]).optString(1) }.getOrNull()
        }.toList()
        for (text in fragments + fragments.joinToString("") + html) {
            for (match in Regex("\"${Regex.escape(name)}\"\\s*:").findAll(text)) {
                val value = runCatching { JSONTokener(text.substring(match.range.last + 1)).nextValue() }.getOrNull()
                if (value is JSONObject || value is JSONArray) return value
            }
        }
        return null
    }
}
