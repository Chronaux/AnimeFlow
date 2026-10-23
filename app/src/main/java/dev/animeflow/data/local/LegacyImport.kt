package dev.animeflow.data.local

import org.json.JSONArray

data class LegacyImport(
    val anime: List<AnimeEntity>,
    val library: List<LibraryEntity>,
    val progress: List<ProgressEntity>
) {
    companion object {
        /** Malformed records are isolated; a damaged poster never erases progress. */
        fun read(values: Map<String, *>): LegacyImport {
            val library = LinkedHashMap<Int, LibraryEntity>()
            fun entry(id: Int) = library[id] ?: LibraryEntity(id)
            val anime = values.entries.mapNotNull { (key, value) ->
                if (!key.startsWith("meta_") || value !is String) return@mapNotNull null
                AnimeJson.decode(value)?.let { AnimeEntity(it.id, AnimeJson.encode(it)) }
            }
            val recent = runCatching {
                val a = JSONArray(values["recent_titles"] as? String ?: "[]")
                (0 until a.length()).mapNotNull { a.optInt(it).takeIf { id -> id > 0 } }.distinct()
            }.getOrDefault(emptyList())
            recent.forEachIndexed { index, id ->
                library[id] = entry(id).copy(watchedAt = (recent.size - index).toLong())
            }
            val progress = LinkedHashMap<Pair<Int, Int>, ProgressEntity>()
            values.forEach { (key, value) ->
                Regex("^fav_([0-9]+)$").matchEntire(key)?.let { match ->
                    match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { id ->
                        library[id] = entry(id).copy(favorite = value == true)
                    }
                }
                Regex("^episode_([0-9]+)$").matchEntire(key)?.let { match ->
                    match.groupValues[1].toIntOrNull()?.takeIf { it > 0 }?.let { id ->
                        library[id] = entry(id).copy(lastEpisode = (value as? Number)?.toInt()?.coerceAtLeast(0) ?: 0)
                    }
                }
                Regex("^(position|completed)_([0-9]+)_([0-9]+)$").matchEntire(key)?.let { match ->
                    val id = match.groupValues[2].toIntOrNull() ?: return@let
                    val episode = match.groupValues[3].toIntOrNull() ?: return@let
                    if (id <= 0 || episode <= 0) return@let
                    val pair = id to episode
                    val old = progress[pair] ?: ProgressEntity(id, episode)
                    progress[pair] = if (match.groupValues[1] == "position")
                        old.copy(positionMs = (value as? Number)?.toLong()?.coerceAtLeast(0) ?: 0)
                    else old.copy(completed = value == true)
                }
            }
            return LegacyImport(anime, library.values.toList(), progress.values.toList())
        }
    }
}
