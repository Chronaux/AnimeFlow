package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * KAA embeds WebVTT files and its HLS manifest in Astro island "props".
 *
 * Parse only server-sent metadata (no WebView or injected player JavaScript).
 * Astro serializes values as [0, value] and arrays as [1, items].
 * Whitespace, attribute order and quoting must not matter.
 */
object KaaPlayerParser {
    data class Parsed(
        val url: String?, val subtitles: List<SubtitleTrack>, val format: String = "hls"
    )
    data class Inspection(val parsed: Parsed?, val reason: String)

    fun parse(html: String): Parsed? = inspect(html).parsed

    fun inspect(html: String): Inspection {
        var cursor = 0
        var islands = 0
        var propsWithManifest = 0
        var invalidManifest = 0
        while (true) {
            val index = html.indexOf("<astro-island", cursor, ignoreCase = true)
            if (index < 0) break
            islands++
            val tagEnd = findTagEnd(html, index)
            if (tagEnd < 0) break
            val tag = html.substring(index, tagEnd + 1)
            cursor = tagEnd + 1
            val encoded = attribute(tag, "props") ?: continue
            if (!encoded.contains("manifest", ignoreCase = true)) continue
            propsWithManifest++
            val json = unescapeHtml(encoded)
            val root = runCatching { JSONObject(json) }.getOrNull() ?: continue
            val decoded = root.keys().asSequence().associateWith { decode(root.opt(it)) }
            // Important: KAA often includes perfectly valid WebVTT tracks
            // alongside a DASH or otherwise unusable manifest. The previous
            // parser threw away ALL subtitles when it rejected the video URL.
            val url = https(decoded["manifest"] as? String, video = true)
            if (url == null) invalidManifest++

            val tracks = decoded["subtitles"] as? List<*> ?: emptyList<Any>()
            val subtitles = tracks.mapNotNull { raw ->
                val item = raw as? Map<*, *> ?: return@mapNotNull null
                val language = (item["language"] as? String)?.trim()
                    ?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val subtitleUrl = https(item["src"] as? String, video = false)
                    ?: return@mapNotNull null
                SubtitleTrack(
                    language,
                    (item["name"] as? String)?.takeIf { it.isNotBlank() } ?: language,
                    subtitleUrl
                )
            }.distinctBy { it.language.lowercase() + "|" + it.url }

            if (url != null || subtitles.isNotEmpty()) {
                val reason = if (url == null) {
                    "Astro: получено субтитров ${subtitles.size}; видеоманифест не поддерживается"
                } else {
                    "Astro: получено субтитров ${subtitles.size}; видеоманифест найден"
                }
                return Inspection(
                    Parsed(url, subtitles, if (url?.substringBefore("?")?.endsWith(".mpd") == true)
                        "dash" else "hls"), reason
                )
            }
        }
        val reason = when {
            islands == 0 -> "Astro-компоненты отсутствуют (возможно, другая HTML-страница)"
            propsWithManifest == 0 -> "Astro обнаружен ($islands), но manifest отсутствует в props"
            invalidManifest > 0 -> "Найден manifest, но адрес видео не подходит или небезопасен"
            else -> "Поля Astro manifest/subtitles не удалось декодировать"
        }
        return Inspection(null, reason)
    }

    private fun findTagEnd(html: String, start: Int): Int {
        var quote: Char? = null
        for (i in start until minOf(html.length, start + 1_000_000)) {
            val c = html[i]
            if (quote == null) {
                if (c == '"' || c == '\'') quote = c
                else if (c == '>') return i
            } else if (c == quote) quote = null
        }
        return -1
    }

    private fun attribute(tag: String, name: String): String? {
        val prefix = Regex("""\b${Regex.escape(name)}\s*=\s*([\'"])""", RegexOption.IGNORE_CASE)
            .find(tag) ?: return null
        val quote = prefix.groupValues[1][0]
        val start = prefix.range.last + 1
        val end = tag.indexOf(quote, start)
        return if (end > start) tag.substring(start, end) else null
    }

    private fun unescapeHtml(text: String): String =
        text.replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&#x22;", "\"", ignoreCase = true)
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&#x27;", "'", ignoreCase = true)
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")

    private fun decode(value: Any?): Any? = when (value) {
        is JSONArray -> {
            if (value.length() == 2 && value.opt(0) is Number) {
                when (value.optInt(0)) {
                    0 -> decode(value.opt(1))
                    1 -> (value.opt(1) as? JSONArray)?.let { a ->
                        (0 until a.length()).map { decode(a.opt(it)) }
                    }
                    else -> null
                }
            } else {
                (0 until value.length()).map { decode(value.opt(it)) }
            }
        }
        is JSONObject -> value.keys().asSequence().associateWith { decode(value.opt(it)) }
        else -> value
    }

    /**
     * KAA's known CatStream CDN origin. Never send the video's privileged
     * Referer and Origin headers to an arbitrary hostname from HTML.
     */
    private fun https(value: String?, video: Boolean): String? {
        if (value.isNullOrBlank()) return null
        val normalized = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("https:////") -> "https://" + value.removePrefix("https:////")
            else -> value
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.host.isNullOrBlank()) return null
        val host = uri.host.lowercase()
        if (host != "krussdomi.com" && !host.endsWith(".krussdomi.com")) return null
        if (video && !uri.path.orEmpty().endsWith(".m3u8") &&
            !uri.path.orEmpty().endsWith(".mpd")) return null
        return normalized
    }
}
