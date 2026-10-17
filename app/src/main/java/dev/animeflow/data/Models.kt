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
    val genres: List<String>
)

data class KaaShow(val slug: String, val title: String, val originalTitle: String, val year: Int?, val score: Int, val provider: String = "kaa", val latencyMs: Long? = null)

data class Episode(val number: Int, val slug: String, val title: String, val durationMinutes: Int? = null)

data class SubtitleTrack(val language: String, val label: String, val url: String)

data class StreamInfo(val url: String, val referer: String, val origin: String,
    val server: String, val subtitles: List<SubtitleTrack> = emptyList(),
    val extractionNote: String = "", val latencyMs: Long? = null,
    val format: String = "hls")
