package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

private val numberedTitle = Regex("""^\s*(?:Episode|Ep\.?)\s*#?(\d+)(?=\s|$|[:–—-])""", RegexOption.IGNORE_CASE)

internal fun episodeImages(rows: JSONArray): Map<Int, String> = buildMap {
    for (index in 0 until rows.length()) {
        val row = rows.optJSONObject(index) ?: continue
        val number = numberedTitle.find(row.optString("title"))?.groupValues?.get(1)?.toIntOrNull() ?: continue
        val url = row.optString("thumbnail")
        if (number > 0 && AnivexaSource.safeHttps(url)) putIfAbsent(number, url)
    }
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
    private data class Entry(val until: Long, val images: Map<Int, String>)
    @Volatile var directory: java.io.File? = null
    private val locks = KeyedMutex<Int>()
    private val cache = BoundedCache<Int, Entry>(24)
    fun clear() {
        cache.clear()
        directory?.listFiles()?.forEach { it.delete() }
    }

    private fun read(id: Int): Map<Int, String> = runCatching {
        val file = directory?.resolve("$id.json") ?: return emptyMap()
        if (!file.exists() || file.length() > 2_000_000L ||
            System.currentTimeMillis() - file.lastModified() > 7 * 86_400_000L) return emptyMap()
        episodeImages(JSONArray(file.readText()))
    }.getOrDefault(emptyMap())

    private fun save(id: Int, images: Map<Int, String>) = runCatching {
        val dir = directory ?: return@runCatching
        dir.mkdirs()
        val rows = JSONArray()
        images.forEach { (number, url) ->
            if ('?' !in url && '#' !in url) rows.put(JSONObject().put("title", "Episode $number").put("thumbnail", url))
        }
        dir.resolve("$id.json").writeText(rows.toString())
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(48)?.forEach { it.delete() }
    }

    suspend fun load(id: Int, cached: (Map<Int, String>) -> Unit = {}): Map<Int, String> = withContext(Dispatchers.IO) {
        locks.withLock(id) {
        cache[id]?.takeIf { it.until > System.currentTimeMillis() }
            ?.let { return@withLock it.images }
        val disk = read(id)
        if (disk.isNotEmpty()) {
            cached(disk)
            if (System.currentTimeMillis() - (directory?.resolve("$id.json")?.lastModified() ?: 0) < 1_800_000L)
                return@withLock disk
        }
        val images = try {
            withTimeoutOrNull(8000L) {
                val query = "query { Media(id: $id, type: ANIME) { streamingEpisodes { title thumbnail } } }"
                val rows = Http.jsonPost("https://graphql.anilist.co", JSONObject().put("query", query))
                    .getJSONObject("data").getJSONObject("Media").getJSONArray("streamingEpisodes")
                episodeImages(rows)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { null }
        val result = images.orEmpty().ifEmpty { disk }
        if (!images.isNullOrEmpty()) save(id, images)
        cache[id] = Entry(System.currentTimeMillis() + (if (images == null) 60_000L else 1_800_000L), result)
        result
        }
    }
}
