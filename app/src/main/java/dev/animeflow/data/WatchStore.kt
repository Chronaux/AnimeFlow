package dev.animeflow.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class WatchStore(context: Context) {
    private val prefs = context.getSharedPreferences("animeflow_preferences", Context.MODE_PRIVATE)

    fun isFavorite(id: Int): Boolean = prefs.getBoolean("fav_$id", false)
    fun toggleFavorite(id: Int): Boolean {
        val newValue = !isFavorite(id)
        prefs.edit().putBoolean("fav_$id", newValue).apply()
        return newValue
    }
    fun favorites(): Set<Int> = prefs.all.keys.filter { it.startsWith("fav_") && prefs.getBoolean(it, false) }
        .mapNotNull { it.removePrefix("fav_").toIntOrNull() }.toSet()

    fun position(animeId: Int, episode: Int): Long = prefs.getLong("position_${animeId}_$episode", 0L)
    fun episode(animeId: Int): Int = prefs.getInt("episode_$animeId", 0)
    fun isCompleted(animeId: Int, episode: Int): Boolean =
        prefs.getBoolean("completed_${animeId}_$episode", false)
    fun markCompleted(animeId: Int, episode: Int) {
        prefs.edit().putInt("episode_$animeId", episode)
            .putLong("position_${animeId}_$episode", 0L)
            .putBoolean("completed_${animeId}_$episode", true).apply()
    }
    fun playbackSpeed(): Float = prefs.getFloat("player_speed", 1f).coerceIn(.5f, 2f)
    fun setPlaybackSpeed(speed: Float) { prefs.edit().putFloat("player_speed", speed.coerceIn(.5f, 2f)).apply() }
    fun subtitleLanguage(): String = prefs.getString("player_subtitles", "en") ?: "en"
    fun setSubtitleLanguage(language: String) { prefs.edit().putString("player_subtitles", language).apply() }
    fun audioLanguage(): String = prefs.getString("player_audio", "ja") ?: "ja"
    fun setAudioLanguage(language: String) { prefs.edit().putString("player_audio", language).apply() }
    fun qualityHeight(): Int = prefs.getInt("player_quality_height", 0).coerceAtLeast(0)
    fun setQualityHeight(height: Int) { prefs.edit().putInt("player_quality_height", height.coerceAtLeast(0)).apply() }
    fun subtitleSize(): Int = prefs.getInt("player_subtitle_size", 100).coerceIn(75, 150)
    fun setSubtitleSize(size: Int) { prefs.edit().putInt("player_subtitle_size", size.coerceIn(75, 150)).apply() }
    fun autoNext(): Boolean = prefs.getBoolean("player_autonext", true)
    fun setAutoNext(enabled: Boolean) { prefs.edit().putBoolean("player_autonext", enabled).apply() }
    fun save(animeId: Int, episode: Int, positionMs: Long) {
        prefs.edit().putInt("episode_$animeId", episode)
            .putLong("position_${animeId}_$episode", positionMs.coerceAtLeast(0L))
            .apply()
    }

    fun cacheAnime(anime: Anime) {
        val row = JSONObject().put("id", anime.id).put("title", anime.title).put("english", anime.englishTitle)
            .put("romaji", anime.romajiTitle).put("cover", anime.cover).put("banner", anime.banner)
            .put("year", anime.year).put("rating", anime.rating).put("episodes", anime.episodes)
            .put("genres", JSONArray(anime.genres)).put("mal", anime.malId)
            .put("status", anime.status).put("format", anime.format)
            .put("duration", anime.durationMinutes).put("studios", JSONArray(anime.studios))
        prefs.edit().putString("meta_${anime.id}", row.toString()).apply()
    }

    fun cachedAnime(id: Int): Anime? = runCatching {
        val row = JSONObject(prefs.getString("meta_$id", null) ?: return null)
        val genres = row.optJSONArray("genres") ?: JSONArray()
        Anime(id, row.getString("title"), row.optString("english"), row.optString("romaji"), "",
            row.optString("cover"), row.optString("banner"), row.optInt("year").takeIf { it > 0 },
            row.optInt("rating").takeIf { it > 0 }, row.optInt("episodes").takeIf { it > 0 },
            (0 until genres.length()).map { genres.getString(it) }, row.optInt("mal").takeIf { it > 0 },
            row.optString("status"), row.optString("format"), row.optInt("duration").takeIf { it > 0 },
            (row.optJSONArray("studios") ?: JSONArray()).let { a -> (0 until a.length()).map { a.optString(it) } })
    }.getOrNull()

    fun recentIds(): List<Int> = runCatching {
        val rows = JSONArray(prefs.getString("recent_titles", "[]"))
        (0 until rows.length()).mapNotNull { rows.optInt(it).takeIf { id -> id > 0 } }
    }.getOrDefault(emptyList())

    fun recordWatch(anime: Anime) {
        cacheAnime(anime)
        val ids = (listOf(anime.id) + recentIds()).distinct().take(40)
        prefs.edit().putString("recent_titles", JSONArray(ids).toString()).apply()
    }
}
