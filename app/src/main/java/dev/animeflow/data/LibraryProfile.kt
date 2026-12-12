package dev.animeflow.data

import dev.animeflow.data.local.*
import kotlinx.collections.immutable.toPersistentMap
import org.json.JSONArray
import org.json.JSONObject

enum class Shelf(val label: String) {
    WATCHING("Смотрю"), PLANNED("Планирую"), DONE("Просмотрено"), PAUSED("Приостановлено"), DROPPED("Брошено")
}

enum class HomeSection(val label: String) {
    CONTINUE("Продолжить просмотр"), NEW("Новые серии"), PICKS("По вашей истории")
}

data class LibraryProfile(
    val shelves: Map<Int, Shelf> = emptyMap(), val ratings: Map<Int, Int> = emptyMap(),
    val searches: List<String> = emptyList(), val blur: Boolean = false,
    val sections: List<HomeSection> = HomeSection.entries.toList(),
    val hidden: Set<HomeSection> = emptySet(), val grid: Boolean = false, val skipHints: Boolean = true,
    val skipOpenings: Boolean = false, val skipEndings: Boolean = false
) {
    val useAniSkip get() = skipHints || skipOpenings || skipEndings
    fun json() = JSONObject().apply {
        put("shelves", JSONObject().also { obj -> shelves.forEach { (id, value) -> obj.put("$id", value.name) } })
        put("ratings", JSONObject().also { obj -> ratings.forEach { (id, value) -> obj.put("$id", value) } })
        put("searches", JSONArray(searches))
        put("blur", blur); put("grid", grid); put("skipHints", skipHints)
        put("skipOpenings", skipOpenings); put("skipEndings", skipEndings)
        put("sections", JSONArray(sections.map { it.name }))
        put("hidden", JSONArray(hidden.map { it.name }))
    }
    companion object {
        fun read(data: JSONObject): LibraryProfile {
            fun <T> values(key: String, read: (JSONObject, String) -> T): Map<Int, T> {
                val rows = data.optJSONObject(key) ?: return emptyMap()
                require(rows.length() <= 50000)
                return rows.keys().asSequence().associate { it.toInt().also { id -> require(id > 0) } to read(rows, it) }
            }
            fun strings(key: String) = data.optJSONArray(key)?.let { arr ->
                List(minOf(12, arr.length())) { arr.getString(it).take(100) }.distinct()
            }.orEmpty()
            return LibraryProfile(values("shelves") { o, k -> Shelf.valueOf(o.getString(k)) },
                values("ratings") { o, k -> o.getInt(k).also { require(it in 1..10) } },
                strings("searches"), data.optBoolean("blur"),
                (strings("sections").map(HomeSection::valueOf) + HomeSection.entries).distinct(),
                strings("hidden").map(HomeSection::valueOf).toSet(), data.optBoolean("grid"), data.optBoolean("skipHints", true),
                data.optBoolean("skipOpenings"), data.optBoolean("skipEndings"))
        }
    }
}

internal fun WatchSnapshot.shelf(id: Int): Shelf? {
    profile.shelves[id]?.let { return it }
    val last = library[id]?.lastEpisode ?: return null
    if (last == 0) return null
    return if (anime[id]?.episodes == last && anime[id]?.status != "RELEASING" &&
        progress[id to last]?.completed == true) Shelf.DONE else Shelf.WATCHING
}

internal data class LibraryArchive(val snapshot: WatchSnapshot, val settings: PlayerSettings) {
    fun encode(): String {
        val ids = snapshot.library.keys + snapshot.profile.shelves.keys + snapshot.profile.ratings.keys +
            snapshot.progress.keys.map { it.first }
        return JSONObject().apply {
            put("schema", 1); put("package", "dev.animeflow")
            put("profile", snapshot.profile.json())
            put("anime", JSONArray(snapshot.anime.filterKeys { it in ids }.values.map { JSONObject(AnimeJson.encode(it)) }))
            put("library", JSONArray(snapshot.library.values.map {
                JSONObject().put("id", it.animeId).put("favorite", it.favorite)
                    .put("last", it.lastEpisode).put("watchedAt", it.watchedAt)
            }))
            put("progress", JSONArray(snapshot.progress.values.map {
                JSONObject().put("id", it.animeId).put("episode", it.episode)
                    .put("position", it.positionMs).put("completed", it.completed)
            }))
            put("settings", JSONObject().put("speed", settings.speed.toDouble())
                .put("subtitles", settings.subtitles).put("audio", settings.audio)
                .put("quality", settings.quality).put("size", settings.subtitleSize).put("next", settings.autoNext))
        }.toString()
    }
    companion object {
        const val LIMIT = 16 * 1024 * 1024
        fun decode(json: String): LibraryArchive {
            require(json.length <= LIMIT)
            val root = JSONObject(json)
            require(root.getInt("schema") == 1 && root.getString("package") == "dev.animeflow")
            fun <T> rows(key: String, parse: (JSONObject) -> T): List<T> {
                val array = root.getJSONArray(key)
                require(array.length() <= 100000)
                return List(array.length()) { parse(array.getJSONObject(it)) }
            }
            fun JSONObject.id() = getInt("id").also { require(it > 0) }
            val cards = rows("anime") {
                val anime = requireNotNull(AnimeJson.decode(it.toString()))
                require(listOf(anime.cover, anime.banner).all { url -> url.isEmpty() || AnivexaSource.safeHttps(url) })
                require(anime.title.length <= 2048 && anime.synopsis.length <= 100000)
                anime
            }
            val library = rows("library") {
                LibraryEntity(it.id(), it.getBoolean("favorite"), it.getInt("last").also { n -> require(n in 0..10000) },
                    it.getLong("watchedAt").also { time -> require(time >= 0L) })
            }
            val progress = rows("progress") {
                ProgressEntity(it.id(), it.getInt("episode").also { n -> require(n in 1..10000) },
                    it.getLong("position").also { pos -> require(pos in 0..604_800_000L) }, it.getBoolean("completed"))
            }
            val snapshot = WatchSnapshot(cards.associateBy { it.id }, library.associateBy { it.animeId },
                progress.associateBy { it.animeId to it.episode }.toPersistentMap(),
                LibraryProfile.read(root.getJSONObject("profile")))
            require(snapshot.progress.size == progress.size && snapshot.library.size == library.size && snapshot.anime.size == cards.size)
            val prefs = root.getJSONObject("settings")
            val settings = PlayerSettings(prefs.getDouble("speed").toFloat(), prefs.getString("subtitles"),
                prefs.getString("audio"), prefs.getInt("quality"), prefs.getInt("size"), prefs.getBoolean("next"))
            require(settings.speed in .5f..2f && settings.quality in 0..16384 && settings.subtitleSize in 75..150 &&
                settings.audio.length <= 64 && settings.subtitles.length <= 64)
            return LibraryArchive(snapshot, settings)
        }
    }
}
