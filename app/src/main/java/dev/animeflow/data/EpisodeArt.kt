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

internal object EpisodeArt {
    private data class Entry(val until: Long, val images: Map<Int, String>)
    private val cache = LinkedHashMap<Int, Entry>()

    suspend fun load(id: Int): Map<Int, String> = withContext(Dispatchers.IO) {
        synchronized(cache) { cache[id] }?.takeIf { it.until > System.currentTimeMillis() }
            ?.let { return@withContext it.images }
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
        val result = images.orEmpty()
        synchronized(cache) {
            cache[id] = Entry(System.currentTimeMillis() + (if (images == null) 60_000L else 1_800_000L), result)
            if (cache.size > 24) cache.remove(cache.keys.first())
        }
        result
    }
}
