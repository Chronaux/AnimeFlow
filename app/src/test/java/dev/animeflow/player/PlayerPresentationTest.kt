package dev.animeflow.player

import dev.animeflow.data.Episode
import org.junit.Assert.*
import org.junit.Test

class PlayerPresentationTest {
    @Test fun formatsUnknownTimeAndMultiHourVideos() {
        assertEquals("00:00", playbackTime(Long.MIN_VALUE))
        assertEquals("00:00", playbackTime(0))
        assertEquals("25:12", playbackTime(1_512_000))
        assertEquals("3:07:04", playbackTime(11_224_000))
    }
    @Test fun scrubClampsToPlayableTimeline() {
        assertEquals(0L, seekPosition(-1f, 100_000))
        assertEquals(100_000L, seekPosition(2f, 100_000))
        assertEquals(25_000L, seekPosition(.25f, 100_000))
        assertEquals(0L, seekPosition(Float.NaN, 100_000))
        assertEquals(0L, seekPosition(.5f, Long.MIN_VALUE))
    }
    @Test fun findsEpisodeByNumberOrTitleAndKeepsOrder() {
        val episodes = listOf(Episode(3,"ep3","The Desert"), Episode(17,"ep17","Across the River"),
            Episode(18,"ep18","River Crossing"))
        assertEquals(listOf(17), filterPlayerEpisodes(episodes," 17 ").map { it.number })
        assertEquals(listOf(17,18), filterPlayerEpisodes(episodes,"RIVER").map { it.number })
        assertEquals(episodes, filterPlayerEpisodes(episodes," "))
        assertTrue(filterPlayerEpisodes(episodes,"missing").isEmpty())
    }
    @Test fun timelineTouchCoordinatesMatchTheDrawnTrackEndpoints() {
        assertEquals(0f,seekFraction(6f,300f,6f),0f)
        assertEquals(.5f,seekFraction(150f,300f,6f),.0001f)
        assertEquals(1f,seekFraction(294f,300f,6f),0f)
        assertEquals(0f,seekFraction(-50f,300f,6f),0f)
        assertEquals(1f,seekFraction(500f,300f,6f),0f)
    }

}
