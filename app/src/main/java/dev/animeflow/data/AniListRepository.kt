package dev.animeflow.data

import org.json.JSONArray
import org.json.JSONObject

class AniListRepository {
    private val fields = """
        id title { english romaji } description(asHtml: false)
        coverImage { extraLarge large } bannerImage
        seasonYear averageScore episodes genres
    """.trimIndent()

    suspend fun discover(search: String = "", popular: Boolean = false): List<Anime> {
        val isSearch = search.isNotBlank()
        val args = if (isSearch) "search: \$search, sort: SEARCH_MATCH" else
            "sort: ${if (popular) "POPULARITY_DESC" else "TRENDING_DESC"}"
        val query = """
            query (${'$'}search: String) {
              Page(page: 1, perPage: 24) {
                media(type: ANIME, isAdult: false, $args) { $fields }
              }
            }
        """.trimIndent()
        val payload = JSONObject().put("query", query).put("variables", JSONObject().put("search", if (isSearch) search else JSONObject.NULL))
        val response = Http.jsonPost("https://graphql.anilist.co", payload)
        failOnGraphqlErrors(response)
        val media = response.getJSONObject("data").getJSONObject("Page").getJSONArray("media")
        return (0 until media.length()).mapNotNull { media.optJSONObject(it)?.asAnime() }
    }

    suspend fun byId(id: Int): Anime? {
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
