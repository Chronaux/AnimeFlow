package dev.animeflow.data

import java.io.File
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private val ANILIST_CARD_FIELDS = """
    id idMal title { english romaji } coverImage { extraLarge large } bannerImage
    seasonYear averageScore episodes genres
""".trimIndent()

private val ANILIST_MEDIA_FIELDS = """
    id idMal title { english romaji } description(asHtml: false)
    coverImage { extraLarge large } bannerImage
    seasonYear averageScore episodes genres status format duration studios(isMain: true) { nodes { name } }
""".trimIndent()

/**
 * GraphQL rejects unused variable declarations with HTTP 400.
 * Homepage queries must NOT declare $search; only search queries declare and send it.
 */
internal fun buildAniListDiscoverPayload(search: String, popular: Boolean, page: Int = 1,
    genre: String? = null, year: Int? = null, status: String? = null): JSONObject {
    require(page in 1..500) { "Invalid page" }
    val term = search.trim()
    val declarations = mutableListOf<String>()
    val args = mutableListOf<String>()
    val variables = JSONObject()
    if (term.isNotEmpty()) {
        declarations += "\$search: String"
        args += "search: \$search"
        variables.put("search", term)
    }
    if (!genre.isNullOrBlank()) {
        declarations += "\$genre: String"
        args += "genre: \$genre"
        variables.put("genre", genre)
    }
    if (year != null) {
        declarations += "\$year: Int"
        args += "seasonYear: \$year"
        variables.put("year", year)
    }
    if (!status.isNullOrBlank()) {
        declarations += "\$status: MediaStatus"
        args += "status: \$status"
        variables.put("status", status)
    }
    val operation = if (declarations.isEmpty()) "query" else "query (${declarations.joinToString(", ")})"
    val sorting = if (term.isNotEmpty()) "SEARCH_MATCH" else if (popular) "POPULARITY_DESC" else "TRENDING_DESC"
    args += "type: ANIME"
    args += "isAdult: false"
    args += "sort: $sorting"
    val query = """
        $operation {
          Page(page: $page, perPage: 24) {
            pageInfo { hasNextPage }
            media(${args.joinToString(", ")}) {
              $ANILIST_CARD_FIELDS
            }
          }
        }
    """.trimIndent()
    return JSONObject().put("query", query).apply {
        if (variables.length() > 0) put("variables", variables)
    }
}

class AniListRepository(
    private val cacheDir: File? = null,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val request: suspend (JSONObject) -> JSONObject = {
        Http.jsonPost("https://graphql.anilist.co", it)
    }
) {
    private data class Cache(val until: Long, val items: List<Anime>)
    private val discoverCache = ConcurrentHashMap<String, Cache>()
    private val detailCache = ConcurrentHashMap<Int, Pair<Long, Anime>>()
    private val discoverLocks = Array(32) { Mutex() }
    private val detailLocks = Array(32) { Mutex() }
    private val cardCache = ConcurrentHashMap<Int, Pair<Long, Anime>>()
    private val morePages = ConcurrentHashMap<String, Boolean>()
    private fun key(search: String, popular: Boolean, page: Int = 1,
        genre: String? = null, year: Int? = null, status: String? = null) =
        "${search.trim().lowercase(Locale.ROOT)}:${search.isBlank() && popular}:$page:${genre.orEmpty()}:$year:${status.orEmpty()}"
    fun hasNextPage(search: String, popular: Boolean, page: Int,
        genre: String? = null, year: Int? = null, status: String? = null): Boolean =
        morePages[key(search, popular, page, genre, year, status)] == true
    private fun diskFile(popular: Boolean) = cacheDir?.resolve("anilist-${if (popular) "popular" else "trending"}.json")

    fun memoryDiscover(search: String, popular: Boolean, page: Int = 1,
        genre: String? = null, year: Int? = null, status: String? = null): List<Anime> =
        discoverCache[key(search, popular, page, genre, year, status)]?.items.orEmpty()

    /** A previous catalog appears before the network request, including offline starts. */
    suspend fun cachedDiscover(search: String, popular: Boolean,
        genre: String? = null, year: Int? = null, status: String? = null): List<Anime> {
        discoverCache[key(search, popular, 1, genre, year, status)]?.let { return it.items }
        if (search.isNotBlank() || genre != null || year != null || status != null) return emptyList()
        return withContext(ioDispatcher) {
            runCatching {
                val file = diskFile(popular) ?: return@withContext emptyList()
                if (!file.exists() || System.currentTimeMillis() - file.lastModified() > 7 * 24 * 60 * 60_000L)
                    return@withContext emptyList()
                val rows = JSONArray(file.readText())
                val items = (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.asAnime() }
                discoverCache[key(search, popular)] = Cache(file.lastModified() + 90_000, items)
                rememberCards(items)
                items
            }.getOrDefault(emptyList())
        }
    }

    suspend fun discover(search: String = "", popular: Boolean = false, forceRefresh: Boolean = false,
        page: Int = 1, genre: String? = null, year: Int? = null, status: String? = null): List<Anime> {
        val key = key(search, popular, page, genre, year, status)
        return discoverLocks[(key.hashCode() and Int.MAX_VALUE) % discoverLocks.size].withLock {
        if (!forceRefresh) discoverCache[key]?.takeIf { it.until > System.currentTimeMillis() }?.let { return@withLock it.items }
        val response = request(buildAniListDiscoverPayload(search, popular, page, genre, year, status))
        failOnGraphqlErrors(response)
        val pageData = response.getJSONObject("data").getJSONObject("Page")
        val media = pageData.getJSONArray("media")
        val items = (0 until media.length()).mapNotNull { media.optJSONObject(it)?.asAnime() }
        if (discoverCache.size >= 48) discoverCache.clear()
        discoverCache[key] = Cache(System.currentTimeMillis() + 90_000, items)
        morePages[key] = pageData.optJSONObject("pageInfo")?.optBoolean("hasNextPage") ?: (items.size == 24)
        if (page == 1 && search.isBlank() && genre == null && year == null && status == null) withContext(ioDispatcher) {
            runCatching {
                diskFile(popular)?.let { file ->
                    file.parentFile?.mkdirs()
                    val temp = File(file.path + ".tmp")
                    temp.writeText(media.toString())
                    temp.renameTo(file)
                }
            }
        }
        rememberCards(items)
        items
        }
    }

    private fun rememberCards(items: List<Anime>) {
        if (cardCache.size > 512) cardCache.entries.removeAll { it.value.first < System.currentTimeMillis() }
        if (cardCache.size > 512) cardCache.clear()
        val until = System.currentTimeMillis() + 10 * 60_000
        items.forEach { cardCache[it.id] = until to it }
    }

    suspend fun byId(id: Int): Anime? = detailLocks[(id and Int.MAX_VALUE) % detailLocks.size].withLock {
        detailCache[id]?.takeIf { it.first > System.currentTimeMillis() }?.let { return@withLock it.second }
        val query = "query (\$id: Int) { Media(id: \$id, type: ANIME) { $ANILIST_MEDIA_FIELDS } }"
        val response = request(
            JSONObject().put("query", query).put("variables", JSONObject().put("id", id)))
        failOnGraphqlErrors(response)
        response.optJSONObject("data")?.optJSONObject("Media")?.asAnime()?.also {
            if (detailCache.size >= 128) detailCache.clear()
            detailCache[id] = (System.currentTimeMillis() + 10 * 60_000) to it
            rememberCards(listOf(it))
        }
    }

    /** Favorites use batches instead of a serial request for every title. */
    suspend fun byIds(ids: List<Int>): List<Anime> {
        val now = System.currentTimeMillis()
        val wanted = ids.distinct().filter { it > 0 }
        val found = wanted.mapNotNull { cardCache[it]?.takeIf { row -> row.first > now }?.second }.toMutableList()
        val ready = found.mapTo(HashSet()) { it.id }
        for (batch in wanted.filterNot { it in ready }.chunked(50)) {
            val query = "query (\$ids: [Int]) { Page(perPage: 50) { media(id_in: \$ids, type: ANIME) { $ANILIST_CARD_FIELDS } } }"
            val response = request(JSONObject().put("query", query)
                .put("variables", JSONObject().put("ids", JSONArray(batch))))
            failOnGraphqlErrors(response)
            val rows = response.getJSONObject("data").getJSONObject("Page").getJSONArray("media")
            found += (0 until rows.length()).mapNotNull { rows.optJSONObject(it)?.asAnime() }
        }
        rememberCards(found)
        val byId = found.associateBy { it.id }
        return ids.mapNotNull(byId::get)
    }

    private fun failOnGraphqlErrors(response: JSONObject) {
        val errors = response.optJSONArray("errors") ?: return
        if (errors.length() > 0) error(errors.optJSONObject(0)?.optString("message") ?: "AniList error")
    }

    private fun JSONObject.asAnime(): Anime {
        val titles = optJSONObject("title") ?: JSONObject()
        val images = optJSONObject("coverImage") ?: JSONObject()
        val english = titles.optString("english").takeUnless { it == "null" }.orEmpty()
        val romaji = titles.optString("romaji").takeUnless { it == "null" }.orEmpty()
        val genresJson = optJSONArray("genres") ?: JSONArray()
        return Anime(
            id = getInt("id"), malId = optInt("idMal").takeIf { it > 0 }, title = english.ifBlank { romaji }, englishTitle = english,
            romajiTitle = romaji, synopsis = optString("description").takeUnless { it == "null" }.orEmpty().replace(Regex("<[^>]+>"), "").replace("&quot;", "\"").replace("&#039;", "'"),
            cover = images.optString("extraLarge").takeIf { it.startsWith("https://") }
                ?: images.optString("large").takeIf { it.startsWith("https://") }.orEmpty(),
            banner = optString("bannerImage").takeIf { it.startsWith("https://") }.orEmpty(),
            year = optInt("seasonYear").takeIf { it > 1900 },
            rating = optInt("averageScore").takeIf { it > 0 },
            episodes = optInt("episodes").takeIf { it > 0 },
            genres = (0 until genresJson.length()).mapNotNull { genresJson.optString(it).takeIf(String::isNotBlank) },
            status = optString("status").takeUnless { it == "null" }.orEmpty(),
            format = optString("format").takeUnless { it == "null" }.orEmpty(),
            durationMinutes = optInt("duration").takeIf { it > 0 },
            studios = optJSONObject("studios")?.optJSONArray("nodes")?.let { nodes ->
                (0 until nodes.length()).mapNotNull { nodes.optJSONObject(it)?.optString("name")?.takeIf(String::isNotBlank) }
            }.orEmpty()
        )
    }
}

