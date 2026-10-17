package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject
import android.net.Uri

/** KAA JSON endpoints, observed in third-party clients Oct 2026. Subject to upstream changes. */
class KaaSource {
    private val base = "https://kaa.lt"

    suspend fun search(anime: Anime): List<KaaShow> {
        val term = anime.englishTitle.ifBlank { anime.romajiTitle }.take(70)
        if (term.isBlank()) return emptyList()
        val json = Http.jsonPost("$base/api/fsearch", JSONObject().put("query", term).put("page", 1))
        val list = json.optJSONArray("result") ?: JSONArray()
        return (0 until list.length()).mapNotNull { i ->
            val item = list.optJSONObject(i) ?: return@mapNotNull null
            val slug = item.optString("slug")
            if (!slug.matches(Regex("[A-Za-z0-9_-]+"))) return@mapNotNull null
            val en = item.optString("title_en").takeUnless { it == "null" }.orEmpty()
            val orig = item.optString("title").takeUnless { it == "null" }.orEmpty()
            val locales = item.optJSONArray("locales") ?: JSONArray()
            val hasJapanese = (0 until locales.length()).any { locales.optString(it) == "ja-JP" }
            if (!hasJapanese && item.isNull("watch_uri")) return@mapNotNull null
            KaaShow(slug, en.ifBlank { orig }, orig, item.optInt("year").takeIf { it > 1900 },
                (matchScore(en.ifBlank { orig }, anime.title) * 100).toInt())
        }.distinctBy { it.slug }.sortedByDescending { it.score }
    }

    suspend fun episodes(show: KaaShow): List<Episode> {
        val slug = safeSegment(show.slug)
        val showInfo = Http.jsonGet("$base/api/show/$slug")
        if (showInfo.optString("type") == "movie") {
            val full = Regex("/(ep-[0-9]+-[a-zA-Z0-9]+)\\b").find(showInfo.optString("watch_uri"))?.groupValues?.get(1)
            if (full != null) return listOf(Episode(1, full, "Movie"))
        }
        val first = episodePage(slug, 1)
        val collected = ArrayList<Episode>()
        readEpisodes(first, collected)
        val pages = first.optJSONArray("pages") ?: JSONArray()
        // Upper bound protects against broken APIs and unbounded requests.
        for (i in 1 until minOf(pages.length(), 25)) {
            val pageNumber = pages.optJSONObject(i)?.optInt("number")?.takeIf { it > 0 } ?: continue
            runCatching { readEpisodes(episodePage(slug, pageNumber), collected) }
        }
        return collected.distinctBy { it.number }.sortedBy { it.number }
    }

    private suspend fun episodePage(slug: String, ep: Int): JSONObject =
        Http.jsonGet("$base/api/show/$slug/episodes?ep=$ep&lang=ja-JP")

    private fun readEpisodes(json: JSONObject, output: MutableList<Episode>) {
        val rows = json.optJSONArray("result") ?: return
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val number = row.optInt("episode_number")
            val hash = row.optString("slug")
            if (number < 1 || number > 10000 || !hash.matches(Regex("[a-zA-Z0-9_-]+"))) continue
            output += Episode(number, "ep-$number-$hash", row.optString("title").takeUnless { it == "null" }.orEmpty(),
                row.optLong("duration_ms").takeIf { it > 0 }?.div(60000)?.toInt())
        }
    }

    suspend fun stream(show: KaaShow, episode: Episode): StreamInfo {
        val data = Http.jsonGet("$base/api/show/${safeSegment(show.slug)}/episode/${safeSegment(episode.slug)}")
        val servers = data.optJSONArray("servers") ?: JSONArray()
        var parsedWithoutEnglish: StreamInfo? = null
        var emergencyFallback: StreamInfo? = null
        val failures = mutableListOf<String>()

        for (i in 0 until servers.length()) {
            val item = servers.optJSONObject(i) ?: continue
            val src = item.optString("src")
            val uri = runCatching { Uri.parse(src) }.getOrNull() ?: continue
            if (uri.scheme != "https") continue
            val host = uri.host.orEmpty().lowercase()
            if (host != "krussdomi.com" && !host.endsWith(".krussdomi.com")) continue
            if (uri.path?.contains("cat-player") != true) continue
            val serverName = item.optString("name", "CatStream")

            val id = uri.getQueryParameter("id")
            val knownFallback = id?.takeIf {
                it.matches(Regex("[a-zA-Z0-9_-]{6,160}"))
            }?.let { "https://hls.krussdomi.com/manifest/$it/master.m3u8" }

            if (emergencyFallback == null && knownFallback != null) {
                emergencyFallback = StreamInfo(
                    knownFallback,
                    "https://krussdomi.com/", "https://krussdomi.com",
                    "$serverName · резервный HLS"
                )
            }

            try {
                val inspection = KaaPlayerParser.inspect(Http.textGet(src))
                val player = inspection.parsed
                // The Astro manifest and the Astro subtitles are independent.
                // A DASH/non-standard manifest is NOT grounds to discard WebVTT.
                val playbackUrl = player?.url ?: knownFallback
                if (player != null && playbackUrl != null) {
                    val fallbackUsed = player.url == null
                    val candidate = StreamInfo(
                        playbackUrl, "https://krussdomi.com/", "https://krussdomi.com",
                        if (fallbackUsed) "$serverName · резервный HLS + WebVTT" else serverName,
                        player.subtitles,
                        inspection.reason
                    )
                    if (player.subtitles.any { it.language.equals("en", true) ||
                                it.language.startsWith("en-", true) ||
                                it.language.equals("eng", true) }) {
                        return candidate
                    }
                    if (parsedWithoutEnglish == null) parsedWithoutEnglish = candidate
                } else {
                    failures.add("$serverName: ${inspection.reason}")
                }
            } catch (e: Exception) {
                val reason = if (e.message?.contains("HTTP ") == true)
                    e.message!!.substringAfter("HTTP ").take(3) else "ошибка сети"
                failures.add("$serverName: не удалось прочитать плеер ($reason)")
            }
        }
        val note = failures.take(3).joinToString("; ")
        return parsedWithoutEnglish ?: emergencyFallback?.copy(
            extractionNote = "Субтитры не проверены: $note"
        ) ?: error("Не удалось получить HLS. $note")
    }

    private fun safeSegment(value: String): String = value.takeIf { it.matches(Regex("[a-zA-Z0-9_-]+")) }
        ?: throw IllegalArgumentException("Недопустимый идентификатор источника")

    private fun matchScore(a: String, b: String): Double {
        fun tokens(s: String) = s.lowercase().split(Regex("[^a-z0-9]+"))
            .filter { it.length > 1 }.toSet()
        val ta = tokens(a); val tb = tokens(b)
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        return (2.0 * ta.intersect(tb).size) / (ta.size + tb.size)
    }
}
