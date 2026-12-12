package dev.animeflow.player

import dev.animeflow.data.LibraryProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EpisodeSkipsTest {
    private val duration = 1_440_000L
    private val rows = listOf(SkipInterval(0, 15_000, SkipKind.RECAP),
        SkipInterval(20_000, 110_000, SkipKind.OPENING),
        SkipInterval(1_300_000, 1_390_000, SkipKind.ENDING))

    @Test fun oldProfilesStayManualAndFlagsRoundTripIndependently() {
        val old = LibraryProfile.read(JSONObject("""{"skipHints":false}"""))
        assertFalse(old.useAniSkip)
        val next = old.copy(skipEndings = true)
        assertTrue(next.useAniSkip)
        assertEquals(next, LibraryProfile.read(next.json()))
        assertEquals(LibraryProfile(), LibraryProfile.read(JSONObject()))
    }

    @Test fun automaticSkipsAreIndependentLeaveRecapsAndPostCreditsAndAllowRewind() = runTest {
        val skips = EpisodeSkips(this) { _, _, _ -> rows }
        skips.update(1, 2, duration, true); runCurrent()
        val op = LibraryProfile(skipOpenings = true, skipHints = false)
        assertEquals(1_300_000L, skips.endingStart)
        assertNull(skips.autoTarget(5000, duration, op))
        assertNull(skips.autoTarget(20_000, duration, LibraryProfile()))
        assertEquals(110_000L, skips.autoTarget(20_000, duration, op))
        assertNull(skips.autoTarget(22_000, duration, op))
        assertNull(skips.autoTarget(1_300_000, duration, op))
        assertEquals(1_390_000L, skips.autoTarget(1_301_000, duration, LibraryProfile(skipEndings = true)))
        skips.replay()
        assertEquals(110_000L, skips.autoTarget(22_000, duration, op))
    }

    @Test fun disabledAndAmbiguousIntervalsCannotCauseAutomaticSeek() = runTest {
        var calls = 0
        val skips = EpisodeSkips(this) { _, _, _ ->
            calls++
            rows + SkipInterval(23_000, 115_000, SkipKind.OPENING)
        }
        skips.update(1, 2, duration, false); runCurrent()
        assertEquals(0, calls)
        skips.update(1, 2, duration, true); runCurrent()
        assertNull(skips.autoTarget(21_000, duration, LibraryProfile(skipOpenings = true)))
        skips.update(1, 2, duration, false)
        assertTrue(skips.intervals.value.isEmpty())
    }

    @Test fun switchingEpisodesCancelsOldRequestsAndSurfacesReuseOneResult() = runTest {
        var calls = 0
        val skips = EpisodeSkips(this) { _, number, _ ->
            calls++
            if (number == 1) { delay(1000); rows } else rows.take(1)
        }
        skips.update(10, 1, duration, true); runCurrent()
        skips.clear()
        repeat(3) { skips.update(10, 2, duration, true) }
        advanceUntilIdle()
        assertEquals(2, calls)
        assertEquals(rows.take(1), skips.intervals.value)
        assertNull(skips.endingStart)
    }
}
