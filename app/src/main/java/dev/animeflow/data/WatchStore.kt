package dev.animeflow.data

import android.content.Context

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
    fun save(animeId: Int, episode: Int, positionMs: Long) {
        prefs.edit().putInt("episode_$animeId", episode)
            .putLong("position_${animeId}_$episode", positionMs.coerceAtLeast(0L)).apply()
    }
}
