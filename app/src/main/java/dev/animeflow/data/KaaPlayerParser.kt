package dev.animeflow.data

import org.json.JSONObject
import org.json.JSONArray
import java.net.URI

/** Lightweight reader of the ordinary JSON embedded in KAA's Astro player HTML. */
object KaaPlayerParser {
    data class Parsed(val url: String, val subtitles: List<SubtitleTrack>)

    fun parse(html: String): Parsed? {
        var cursor = 0
        while (true) {
            val island = html.indexOf("<astro-island", cursor, ignoreCase = true)
            if (island < 0) return null
            val next = html.indexOf("<astro-island", island + 13, ignoreCase = true)
                .let { if (it < 0) html.length else it }
            val open = html.indexOf("props=\"", island, ignoreCase = true)
            if (open < 0 || open >= next) { cursor = island + 13; continue }
            val begin = open + 7
            val close = html.indexOf('"', begin)
            if (close < 0 || close >= next) { cursor = island + 13; continue }
            val encoded = html.substring(begin, close)
            cursor = close + 1
            if (!encoded.contains("manifest")) continue
            val text = encoded.replace("&quot;", "\"").replace("&#34;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&")
            val root = runCatching { JSONObject(text) }.getOrNull() ?: continue
            val url = https(decode(root.opt("manifest")) as? String) ?: continue
            val subsArray = decode(root.opt("subtitles")) as? List<*> ?: emptyList<Any>()
            val subtitles = subsArray.mapNotNull { raw ->
                val track = raw as? Map<*, *> ?: return@mapNotNull null
                val language = track["language"] as? String ?: return@mapNotNull null
                val src = https(track["src"] as? String) ?: return@mapNotNull null
                SubtitleTrack(language, (track["name"] as? String) ?: language, src)
            }
            return Parsed(url, subtitles)
        }
    }

    private fun decode(value: Any?): Any? = when (value) {
        is JSONArray -> {
            if (value.length() == 2 && (value.opt(0) as? Number) != null) {
                when (value.optInt(0)) {
                    0 -> decode(value.opt(1))
                    1 -> (value.opt(1) as? JSONArray)?.let { a ->
                        (0 until a.length()).map { decode(a.opt(it)) }
                    }
                    else -> null
                }
            } else (0 until value.length()).map { decode(value.opt(it)) }
        }
        is JSONObject -> value.keys().asSequence().associateWith { decode(value.opt(it)) }
        else -> value
    }

    private fun https(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val normalized = when {
            value.startsWith("//") -> "https:$value"
            value.startsWith("https:////") -> "https://" + value.removePrefix("https:////")
            else -> value
        }
        val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
        if (uri.scheme != "https" || uri.userInfo != null || uri.host.isNullOrBlank()) return null
        val host = uri.host.lowercase()
        return normalized.takeIf { host == "krussdomi.com" || host.endsWith(".krussdomi.com") }
    }
}
