package dev.animeflow.data

data class Anime(
    val id: Int,
    val title: String,
    val englishTitle: String,
    val romajiTitle: String,
    val synopsis: String,
    val cover: String,
    val banner: String,
    val year: Int?,
    val rating: Int?,
    val episodes: Int?,
    val genres: List<String>,
    val malId: Int? = null,
    val status: String = "",
    val format: String = "",
    val durationMinutes: Int? = null,
    val studios: List<String> = emptyList(),
    val airingEpisode: Int? = null, val airingAt: Long? = null, val ratingsCount: Int? = null
)

data class ProviderTitle(val slug: String, val title: String, val originalTitle: String, val year: Int?, val score: Int, val provider: String = "kaa", val latencyMs: Long? = null, val hasEnglishSubs: Boolean = false,
    val maxVideoHeight: Int? = null, val reliability: Double = 0.0)

data class Episode(val number: Int, val slug: String, val title: String, val durationMinutes: Int? = null, val thumbnail: String = "", val durationSeconds: Int? = null)

data class SubtitleTrack(val language: String, val label: String, val url: String, val mimeType: String = "text/vtt")

data class StreamInfo(val url: String, val referer: String, val origin: String,
    val server: String, val subtitles: List<SubtitleTrack> = emptyList(),
    val extractionNote: String = "", val latencyMs: Long? = null,
    val format: String = "hls", val hardSub: Boolean = false,
    val owner: StreamOwner? = null, val maxVideoHeight: Int? = null) {
    val key: StreamKey get() = StreamKey(url, referer, origin, format)
}

data class StreamKey(val url: String, val referer: String, val origin: String, val format: String)
data class StreamOwner(val title: ProviderTitle, val episode: Episode)


internal fun normalizeSubtitleLanguage(language: String, label: String): String = when {
    language.equals("english", true) || language.equals("eng", true) ||
        language.equals("en", true) || language.startsWith("en-", true) ||
        label.contains("english", true) -> "en"
    language.equals("japanese", true) || language.equals("jpn", true) -> "ja"
    language.isBlank() || language == "null" -> "und"
    else -> language.lowercase(java.util.Locale.ROOT)
}

internal fun subtitleMimeType(url: String, hint: String = ""): String {
    val extension = url.substringBefore('?').substringBefore('#').substringAfterLast('.').lowercase(java.util.Locale.ROOT)
    return when {
        extension == "srt" || hint.contains("subrip", true) || hint.equals("srt", true) -> "application/x-subrip"
        extension in listOf("ass", "ssa") || hint.contains("ssa", true) || hint.equals("ass", true) -> "text/x-ssa"
        extension in listOf("ttml", "dfxp", "xml") || hint.contains("ttml", true) -> "application/ttml+xml"
        else -> "text/vtt"
    }
}

internal fun originalAudio(value: String): Boolean =
    value.trim().lowercase() in setOf("", "null", "ja", "ja-jp", "jp", "jpn", "japanese", "und", "sub")
