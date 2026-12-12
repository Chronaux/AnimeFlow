package dev.animeflow.data.local

import dev.animeflow.data.Anime
import org.json.JSONArray
import org.json.JSONObject

/** Shared persistent representation; legacy field names remain readable. */
object AnimeJson {
    fun encode(anime: Anime): String = JSONObject().apply {
        put("id", anime.id); put("title", anime.title); put("english", anime.englishTitle)
        put("romaji", anime.romajiTitle); put("synopsis", anime.synopsis)
        put("cover", anime.cover); put("banner", anime.banner)
        put("year", anime.year); put("rating", anime.rating); put("episodes", anime.episodes)
        put("genres", JSONArray(anime.genres)); put("mal", anime.malId)
        put("status", anime.status); put("format", anime.format)
        put("airing", anime.airingEpisode); put("at", anime.airingAt); put("votes", anime.ratingsCount)
        put("duration", anime.durationMinutes); put("studios", JSONArray(anime.studios))
    }.toString()

    fun decode(value: String): Anime? = runCatching {
        val row = JSONObject(value)
        val id = row.getInt("id")
        require(id > 0)
        fun strings(key: String): List<String> = (row.optJSONArray(key) ?: JSONArray()).let { a ->
            (0 until a.length()).mapNotNull { a.optString(it).takeIf(String::isNotBlank) }
        }
        fun positive(key: String) = row.optInt(key).takeIf { it > 0 }
        Anime(id, row.getString("title"), row.optString("english"), row.optString("romaji"),
            row.optString("synopsis"), row.optString("cover"), row.optString("banner"),
            positive("year"), positive("rating"), positive("episodes"), strings("genres"),
            positive("mal"), row.optString("status"), row.optString("format"),
            positive("duration"), strings("studios"), positive("airing"), row.optLong("at").takeIf { it > 0 }, positive("votes"))
    }.getOrNull()
}
