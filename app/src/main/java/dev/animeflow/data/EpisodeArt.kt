package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private val numberedTitle = Regex(
    """^\s*(?:Episode|Ep\.?|Серия|Эпизод)\s*[#№]?(\d+)(?=\s|$|[:–—-])\s*[:–—-]?\s*""",
    RegexOption.IGNORE_CASE
)
private val placeholder = Regex("""(?:[#№]?\s*\d+|\d+\s*серия|S\d+E\d+|null|untitled|tba|[-–—]+)""", RegexOption.IGNORE_CASE)

internal fun cleanEpisodeTitle(raw: String, number: Int): String {
    val text = raw.trim()
    val prefix = numberedTitle.find(text)
    if (prefix != null && prefix.groupValues[1].toIntOrNull() != number) return ""
    val name = text.drop(prefix?.value?.length ?: 0).trim()
    return name.takeUnless { placeholder.matches(it) && (it.toIntOrNull() ?: number) == number }.orEmpty()
}

internal data class EpisodeMetadata(val title: String = "", val thumbnail: String = "") {
    fun withFallback(other: EpisodeMetadata?) = if (other == null) this else EpisodeMetadata(
        title.ifBlank { other.title }, thumbnail.ifBlank { other.thumbnail }
    )
}

internal fun Episode.displayTitle(metadata: EpisodeMetadata?) =
    metadata?.title.orEmpty().ifBlank { cleanEpisodeTitle(title, number) }

private typealias Episodes = Map<Int, EpisodeMetadata>

private fun MutableMap<Int, EpisodeMetadata>.addRow(number: Int, title: String, image: String) {
    if (number <= 0) return
    val thumb = image.takeIf { it.isNotBlank() && AnivexaSource.safeHttps(it) }.orEmpty()
    if (title.isNotBlank() || thumb.isNotBlank()) {
        val row = EpisodeMetadata(title, thumb)
        this[number] = this[number]?.withFallback(row) ?: row
    }
}

// AniList sometimes returns the newest entry first, omits episodes or includes specials.
internal fun streamingMetadata(rows: JSONArray): Map<Int, EpisodeMetadata> = buildMap {
    for (index in 0 until rows.length()) {
        val row = rows.optJSONObject(index) ?: continue
        val raw = row.optString("title")
        val n = numberedTitle.find(raw)?.groupValues?.get(1)?.toIntOrNull() ?: continue
        addRow(n, cleanEpisodeTitle(raw, n), row.optString("thumbnail"))
    }
}

internal fun mappedMetadata(id: Int, json: JSONObject): Map<Int, EpisodeMetadata> = buildMap {
    if (json.optJSONObject("mappings")?.optInt("anilist_id") != id) return@buildMap
    val episodes = json.optJSONObject("episodes") ?: return@buildMap
    for (key in episodes.keys()) {
        val n = key.toIntOrNull() ?: continue
        val row = episodes.optJSONObject(key) ?: continue
        val names = row.optJSONObject("title")
        val title = listOf("ru", "en").firstNotNullOfOrNull { lang ->
            cleanEpisodeTitle(names?.optString(lang).orEmpty(), n).takeIf { it.isNotEmpty() }
        }.orEmpty()
        addRow(n, title, row.optString("image"))
    }
}

internal fun mergeMetadata(primary: Map<Int, EpisodeMetadata>, fallback: Map<Int, EpisodeMetadata>) =
    fallback.toMutableMap().apply {
        primary.forEach { (number, row) -> put(number, row.withFallback(get(number))) }
    }

/** A title-wide image repeated on multiple episodes must not hide an episode-specific frame. */
internal fun distinctThumbnails(rows: List<Episode>): List<Episode> {
    val duplicates = rows.asSequence().map { it.thumbnail }.filter { it.isNotBlank() }
        .groupingBy { it }.eachCount().filterValues { it > 1 }.keys
    return if (duplicates.isEmpty()) rows else rows.map {
        if (it.thumbnail in duplicates) it.copy(thumbnail = "") else it
    }
}

internal object EpisodeArt {
    private data class Entry(val until: Long, val rows: Episodes)
    @Volatile var directory: java.io.File? = null
    private val locks = KeyedMutex<Int>()
    private val cache = BoundedCache<Int, Entry>(24)
    fun clear() {
        cache.clear()
        directory?.listFiles()?.forEach { it.delete() }
    }

    private fun read(id: Int): Episodes = runCatching {
        val file = directory?.resolve("$id.json") ?: return emptyMap()
        if (!file.exists() || file.length() > 2_000_000L ||
            System.currentTimeMillis() - file.lastModified() > 7 * 86_400_000L) return emptyMap()
        // Previous cache entries contain only "Episode N" and a frame.
        streamingMetadata(JSONArray(file.readText()))
    }.getOrDefault(emptyMap())

    private fun save(id: Int, data: Episodes) = runCatching {
        val dir = directory ?: return@runCatching
        dir.mkdirs()
        val rows = JSONArray()
        data.forEach { (number, meta) ->
            val image = meta.thumbnail.takeUnless { '?' in it || '#' in it }.orEmpty()
            rows.put(JSONObject().put("title", "Episode $number - ${meta.title}").put("thumbnail", image))
        }
        dir.resolve("$id.json").writeText(rows.toString())
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(48)?.forEach { it.delete() }
    }

    private suspend fun fetch(block: suspend () -> Episodes): Episodes = try {
        withTimeoutOrNull(6000L) { block() }.orEmpty()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) { emptyMap() }

    suspend fun load(id: Int, malId: Int?, count: Int?, cached: (Episodes) -> Unit = {}): Episodes =
        withContext(Dispatchers.IO) {
            locks.withLock(id) {
                val now = System.currentTimeMillis()
                cache[id]?.takeIf { it.until > now }?.let { return@withLock it.rows }
                val disk = read(id)
                if (disk.isNotEmpty()) {
                    cached(disk)
                    val modified = directory?.resolve("$id.json")?.lastModified() ?: 0L
                    if (disk.values.any { it.title.isNotBlank() } && now - modified < 1_800_000L) {
                        cache[id] = Entry(modified + 1_800_000L, disk)
                        return@withLock disk
                    }
                }
                var fresh: Episodes = emptyMap()
                // Publish each result as soon as it arrives, with stable priority regardless of latency.
                merge(
                    flow { emit(false to fetch {
                        val query = "query { Media(id: $id, type: ANIME) { streamingEpisodes { title thumbnail } } }"
                        val rows = Http.jsonPost("https://graphql.anilist.co", JSONObject().put("query", query))
                            .getJSONObject("data").getJSONObject("Media").getJSONArray("streamingEpisodes")
                        streamingMetadata(rows)
                    }) },
                    flow { emit(true to fetch {
                        mappedMetadata(id, Http.jsonGet("https://api.ani.zip/mappings?anilist_id=$id"))
                    }) }
                ).collect { (prefer, rows) ->
                    if (rows.isNotEmpty()) {
                        fresh = if (prefer) mergeMetadata(rows, fresh) else mergeMetadata(fresh, rows)
                        cached(mergeMetadata(fresh, disk))
                    }
                }
                // A single MAL episode page covers a short season. Never fan out across a long series.
                if (malId != null && malId > 0 && count != null && count in 1..100 &&
                    (1..count).any { fresh[it]?.title.isNullOrBlank() && disk[it]?.title.isNullOrBlank() }) {
                    val fallback = fetch {
                        val rows = Http.jsonGet("https://api.jikan.moe/v4/anime/$malId/episodes").getJSONArray("data")
                        buildMap {
                            for (i in 0 until rows.length()) {
                                val row = rows.optJSONObject(i) ?: continue
                                val n = row.optInt("mal_id")
                                if (n in 1..count) addRow(n, cleanEpisodeTitle(row.optString("title"), n), "")
                            }
                        }
                    }
                    fresh = mergeMetadata(fresh, fallback)
                }
                val result = mergeMetadata(fresh, disk)
                val hasTitles = fresh.values.any { it.title.isNotBlank() }
                if (fresh.isNotEmpty()) save(id, result)
                cache[id] = Entry(System.currentTimeMillis() + (if (hasTitles) 1_800_000L else 60_000L), result)
                result
            }
        }
}
