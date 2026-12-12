package dev.animeflow.data

import dev.animeflow.player.filterPlayerEpisodes
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class EpisodeMetadataTest {
    @Test fun hidesNumberOnlyLabelsWithoutLosingNames() {
        for (text in listOf("Episode 1", "EP. #01", "Серия №1", "1 серия", "Эпизод 01", "#1", "1", "null", "S01E01"))
            assertEquals(text, "", cleanEpisodeTitle(text, 1))
        assertEquals("Operation Strix", cleanEpisodeTitle("Episode 1 – Operation Strix", 1))
        assertEquals("86 Eighty-Six", cleanEpisodeTitle("86 Eighty-Six", 1))
        assertEquals("1984", cleanEpisodeTitle("1984", 1))
        assertEquals("", cleanEpisodeTitle("Episode 10 - Wrong", 1))
    }

    @Test fun joinsExplicitNumbersAndCombinesPartialResponses() {
        val frames = streamingMetadata(JSONArray("""[
            {"title":"Episode 3 - Prepare for the Interview","thumbnail":"http://bad.example/x"},
            {"title":"Episode 1","thumbnail":"https://cdn.example/1"},
            {"title":"Episode 1 - Operation Strix"},
            {"title":"Episode 1.5 - Special"},
            {"title":"Episode 2"}
        ]"""))
        assertEquals(setOf(1, 3), frames.keys)
        assertEquals(EpisodeMetadata("Operation Strix", "https://cdn.example/1"), frames[1])
        assertEquals("", frames[3]?.thumbnail)
        val data = JSONObject("""{"mappings":{"anilist_id":"140960"},"episodes":{
            "S1":{"title":{"en":"Special"}},
            "1.5":{"title":{"en":"Interlude"}},
            "1":{"title":{"ru":"Операция «Стрикс»","en":"Operation Strix"}},
            "2":{"title":{"ru":null,"en":"Secure a Wife"}},
            "3":{"title":{"en":"Episode 3"},"image":"https://cdn.example/3"}
        }}""")
        assertTrue(mappedMetadata(42, data).isEmpty())
        val result = mergeMetadata(mappedMetadata(140960, data), frames)
        assertEquals(setOf(1, 2, 3), result.keys)
        assertEquals(EpisodeMetadata("Операция «Стрикс»", "https://cdn.example/1"), result[1])
        assertEquals("Secure a Wife", result[2]?.title)
        assertEquals(EpisodeMetadata("Prepare for the Interview", "https://cdn.example/3"), result[3])
    }

    @Test fun lookupUsesDisplayedNamesAndKeepsTheOriginalPlaybackObject() {
        val original = Episode(1, "provider-slug", "Episode 1")
        val eps = listOf(original, Episode(11, "other", "Ep. 11 - Next"))
        val metadata = mapOf(1 to EpisodeMetadata("Operation Strix"))
        assertSame(original, filterPlayerEpisodes(eps, "strIX", metadata).single())
        assertSame(original, filterPlayerEpisodes(eps, "1", metadata).single())
        assertTrue(filterPlayerEpisodes(eps, "Episode", metadata).isEmpty())
        assertEquals("Next", eps.last().displayTitle(null))
    }
}
