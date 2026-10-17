package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

private val ANILIST_MEDIA_FIELDS = """
    id title { english romaji } description(asHtml: false)
    coverImage { extraLarge large } bannerImage
    seasonYear averageScore episodes genres
""".trimIndent()

/**
 * GraphQL rejects unused variable declarations with HTTP 400.
 * Homepage queries must NOT declare $search; only search queries declare and send it.
 */
internal fun buildAniListDiscoverPayload(search: String, popular: Boolean): JSONObject {
    val term = search.trim()
    val searching = term.isNotEmpty()
    val operation = if (searching) "query (\$search: String)" else "query"
    val sorting = if (searching) "SEARCH_MATCH" else if (popular) "POPULARITY_DESC" else "TRENDING_DESC"
    val searchArgument = if (searching) "search: \$search, " else ""
    val query = """
        $operation {
          Page(page: 1, perPage: 24) {
            media(type: ANIME, isAdult: false, ${searchArgument}sort: $sorting) {
              $ANILIST_MEDIA_FIELDS
            }
          }
        }
    """.trimIndent()
    return JSONObject().put("query", query).apply {
        if (searching) put("variables", JSONObject().put("search", term))
    }
}

class AniListRepository {
    private data class Cache(val until: Long, val items: List<Anime>)
    private val discoverCache = ConcurrentHashMap<String, Cache>()

    suspend fun discover(search: String = "", popular: Boolean = false): List<Anime> {
        val key = "${search.trim().lowercase()}:${popular}"
        discoverCache[key]?.takeIf { it.until > System.currentTimeMillis() }?.let { return it.items }
        val response = Http.jsonPost(
            "https://graphql.anilist.co",
            buildAniListDiscoverPayload(search, popular)
        )
        failOnGraphqlErrors(response)
        val media = response.getJSONObject("data").getJSONObject("Page").getJSONArray("media")
        val items = (0 until media.length()).mapNotNull { media.optJSONObject(it)?.asAnime() }
        discoverCache[key] = Cache(
            System.currentTimeMillis() + if (search.isBlank()) 90_000 else 45_000, items
        )
        return items
    }

    suspend fun byId(id: Int): Anime? {
        val fields = ANILIST_MEDIA_FIELDS
        val query = "query (\$id: Int) { Media(id: \$id, type: ANIME) { $fields } }"
        val response = Http.jsonPost("https://graphql.anilist.co",
            JSONObject().put("query", query).put("variables", JSONObject().put("id", id)))
        failOnGraphqlErrors(response)
        return response.optJSONObject("data")?.optJSONObject("Media")?.asAnime()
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
            id = getInt("id"), title = english.ifBlank { romaji }, englishTitle = english,
            romajiTitle = romaji, synopsis = optString("description").replace(Regex("<[^>]+>"), "").replace("&quot;", "\"").replace("&#039;", "'"),
            cover = images.optString("extraLarge").takeIf { it.startsWith("https://") } ?: images.optString("large"),
            banner = optString("bannerImage").takeIf { it.startsWith("https://") }.orEmpty(),
            year = optInt("seasonYear").takeIf { it > 1900 },
            rating = optInt("averageScore").takeIf { it > 0 },
            episodes = optInt("episodes").takeIf { it > 0 },
            genres = (0 until genresJson.length()).mapNotNull { genresJson.optString(it).takeIf(String::isNotBlank) }
        )
    }
}
