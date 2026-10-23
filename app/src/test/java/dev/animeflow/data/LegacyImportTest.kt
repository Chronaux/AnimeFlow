package dev.animeflow.data

import dev.animeflow.data.local.*
import org.junit.Assert.*
import org.junit.Test

class LegacyImportTest {
    private val anime = Anime(7, "Title", "Title", "Title", "Description", "cover", "banner", 2025, 90, 12, listOf("Action"))
    @Test fun metadataRoundTripKeepsDetailedFieldsAndReadsOldRecords() {
        assertEquals(anime, AnimeJson.decode(AnimeJson.encode(anime)))
        val old = """{"id":7,"title":"Title","english":"Title","romaji":"Title","genres":[],"year":null}"""
        val restored = requireNotNull(AnimeJson.decode(old))
        assertNull(restored.year)
        assertEquals("", restored.synopsis)
    }
    @Test fun legacyImportPreservesOrderingProgressFavoritesAndCompletion() {
        val result = LegacyImport.read(mapOf("fav_7" to true, "fav_8" to false, "episode_7" to 3,
            "position_7_3" to 123456L, "completed_7_2" to true,
            "recent_titles" to "[8,7,8]", "meta_7" to AnimeJson.encode(anime)))
        assertTrue(result.library.first { it.animeId == 7 }.favorite)
        assertEquals(3, result.library.first { it.animeId == 7 }.lastEpisode)
        assertEquals(listOf(8, 7), result.library.filter { it.watchedAt > 0 }.sortedByDescending { it.watchedAt }.map { it.animeId })
        assertEquals(123456L, result.progress.first { it.episode == 3 }.positionMs)
        assertTrue(result.progress.first { it.episode == 2 }.completed)
        assertEquals(anime, AnimeJson.decode(result.anime.single().payload))
    }
    @Test fun damagedMetadataDoesNotDiscardUnrelatedProgress() {
        val result = LegacyImport.read(mapOf("meta_7" to "broken", "recent_titles" to "broken",
            "position_7_1" to -5L, "completed_7_1" to true, "episode_7" to 1,
            "position_999999999999_1" to 100, "fav_bad" to true))
        assertTrue(result.anime.isEmpty())
        assertEquals(0L, result.progress.single().positionMs)
        assertTrue(result.progress.single().completed)
        assertEquals(1, result.library.single().lastEpisode)
    }
}
