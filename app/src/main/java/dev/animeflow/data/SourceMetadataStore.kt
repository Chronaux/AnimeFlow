package dev.animeflow.data

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class SourceMetadataStore(private val persistentDir: File?, private val providerIds: Set<String>,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
    private val invalid = BoundedCache<String, Boolean>(512)
    // Persistent metadata only. Never write expiring HLS URLs, cookies or tokens to disk.
    private fun fileFor(prefix: String, key: String): File? {
        val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return persistentDir?.resolve("$prefix-$digest.json")
    }

    suspend fun storedShows(anime: Anime): List<ProviderTitle> = withContext(ioDispatcher) {
        runCatching {
            if (invalid["match:${anime.id}"] == true) return@withContext emptyList()
            val file = fileFor("matches", anime.id.toString()) ?: return@withContext emptyList()
            if (!file.exists()) return@withContext emptyList()
            val json = JSONObject(file.readText())
            if (json.optInt("animeId") != anime.id || System.currentTimeMillis() - json.optLong("savedAt") > 3 * 86_400_000L)
                return@withContext emptyList()
            val rows = json.optJSONArray("shows") ?: JSONArray()
            (0 until minOf(rows.length(), 8)).mapNotNull { i ->
                val row = rows.optJSONObject(i) ?: return@mapNotNull null
                val provider = row.optString("provider")
                val slug = row.optString("slug")
                if (provider !in providerIds)
                    return@mapNotNull null
                if (slug.isBlank() || slug.length > 220) return@mapNotNull null
                val year = row.optInt("year").takeIf { it > 1900 }
                if (year != null && anime.year != null && year != anime.year) return@mapNotNull null
                ProviderTitle(slug, row.optString("title"), row.optString("originalTitle"),
                    year, row.optInt("score").coerceIn(0, 100), provider)
            }
        }.getOrDefault(emptyList())
    }

    suspend fun storeShows(anime: Anime, shows: List<ProviderTitle>) = withContext(ioDispatcher) {
        if (shows.isEmpty()) return@withContext
        runCatching {
            val file = fileFor("matches", anime.id.toString()) ?: return@runCatching
            file.parentFile?.mkdirs()
            val rows = JSONArray()
            shows.distinctBy { it.provider to it.slug }.take(8).forEach { show ->
                rows.put(JSONObject().put("provider", show.provider).put("slug", show.slug)
                    .put("title", show.title).put("originalTitle", show.originalTitle)
                    .put("year", show.year).put("score", show.score))
            }
            val json = JSONObject().put("animeId", anime.id)
                .put("savedAt", System.currentTimeMillis()).put("shows", rows)
            val temp = File(file.path + ".tmp")
            temp.writeText(json.toString())
            if (!temp.renameTo(file)) { file.writeText(json.toString()); temp.delete() }
            invalid.remove("match:${anime.id}")
            trim(file)
        }
    }

    suspend fun storedEpisodes(show: ProviderTitle, status: String, onStale: (List<Episode>) -> Unit): List<Episode> = withContext(ioDispatcher) {
        runCatching {
            if (invalid["${show.provider}:${show.slug}"] == true) return@withContext emptyList()
            val file = fileFor("episodes", "${show.provider}:${show.slug}")
                ?: return@withContext emptyList()
            if (!file.exists()) return@withContext emptyList()
            val json = JSONObject(file.readText())
            val now = System.currentTimeMillis()
            val age = now - json.optLong("savedAt")
            if (age !in 0..7 * 86_400_000L || !json.optBoolean("complete")) return@withContext emptyList()
            val rows = json.optJSONArray("episodes") ?: JSONArray()
            (0 until minOf(rows.length(), 10_000)).mapNotNull { i ->
                val ep = rows.optJSONObject(i) ?: return@mapNotNull null
                val num = ep.optInt("number")
                val slug = ep.optString("slug")
                if (num !in 1..10000 || slug.isBlank() || slug.length > 300) return@mapNotNull null
                Episode(num, slug, ep.optString("title"),
                    ep.optInt("minutes").takeIf { it > 0 },
                    ep.optString("thumbnail").takeIf { it.startsWith("https://") }.orEmpty(),
                    ep.optInt("seconds").takeIf { it > 0 })
            }.let { saved ->
                if (age <= episodeTtl(status)) saved else {
                    if (saved.isNotEmpty()) onStale(saved)
                    emptyList()
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun storeEpisodes(show: ProviderTitle, episodes: List<Episode>) = withContext(ioDispatcher) {
        if (episodes.isEmpty()) return@withContext
        runCatching {
            val file = fileFor("episodes", "${show.provider}:${show.slug}") ?: return@runCatching
            file.parentFile?.mkdirs()
            val rows = JSONArray()
            episodes.forEach { ep -> rows.put(JSONObject().put("number", ep.number)
                .put("slug", ep.slug).put("title", ep.title).put("minutes", ep.durationMinutes)
                .put("thumbnail", ep.thumbnail.takeIf { '?' !in it && '#' !in it }).put("seconds", ep.durationSeconds)) }
            val json = JSONObject().put("savedAt", System.currentTimeMillis()).put("complete", true).put("episodes", rows)
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.toString())
            if (!tmp.renameTo(file)) { file.writeText(json.toString()); tmp.delete() }
            invalid.remove("${show.provider}:${show.slug}")
            trim(file)
        }
    }

    private fun trim(file: File) {
        file.parentFile?.listFiles { entry -> entry.extension == "json" && entry.name != "health-v1.json" }
            ?.sortedByDescending { it.lastModified() }?.drop(192)?.forEach { it.delete() }
    }

    fun invalidate(animeId: Int, shows: List<ProviderTitle>) {
        invalid["match:$animeId"] = true
        shows.forEach { invalid["${it.provider}:${it.slug}"] = true }
    }
}
