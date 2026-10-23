package dev.animeflow.data

import org.junit.Assert.*
import org.junit.Test

class AniListRepositoryTest {
    @Test
    fun trendingQueryDoesNotDeclareUnusedSearchVariable() {
        val payload = buildAniListDiscoverPayload("", popular = false)
        val query = payload.getString("query")
        assertFalse(query.contains("\$search"))
        assertFalse(payload.has("variables"))
        assertTrue(query.contains("TRENDING_DESC"))
        assertTrue(query.contains("Page(page: 1, perPage: 24)"))
    }

    @Test
    fun catalogRequestsExtraLargeAndFallbackCoverImages() {
        val payload = buildAniListDiscoverPayload("", popular = false)
        val query = payload.getString("query")
        assertTrue(query.contains("coverImage { extraLarge large }"))
    }

    @Test
    fun popularQueryDoesNotDeclareUnusedSearchVariable() {
        val payload = buildAniListDiscoverPayload(" ", popular = true)
        val query = payload.getString("query")
        assertFalse(query.contains("\$search"))
        assertFalse(payload.has("variables"))
        assertTrue(query.contains("POPULARITY_DESC"))
    }

    @Test
    fun searchQueryDeclaresAndUsesVariable() {
        val payload = buildAniListDiscoverPayload("  Sousou no Frieren  ", popular = false)
        val query = payload.getString("query")
        assertTrue(query.contains("query (\$search: String)"))
        assertTrue(query.contains("search: \$search"))
        assertTrue(query.contains("SEARCH_MATCH"))
        assertEquals("Sousou no Frieren", payload.getJSONObject("variables").getString("search"))
    }

    @Test
    fun searchModeOverridesPopularSort() {
        val payload = buildAniListDiscoverPayload("Cowboy Bebop", popular = true)
        assertTrue(payload.getString("query").contains("SEARCH_MATCH"))
        assertFalse(payload.getString("query").contains("POPULARITY_DESC"))
    }
}
