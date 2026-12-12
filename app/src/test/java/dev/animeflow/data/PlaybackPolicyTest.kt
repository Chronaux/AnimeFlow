package dev.animeflow.data

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlaybackPolicyTest {
    @Test fun noJumpAndNoUnexpectedRestart() {
        val rows = listOf(Episode(1,"a",""), Episode(3,"c",""))
        assertNull(rows.consecutive(1))
        assertNull(rows.resumeTarget(3, true, 0))
        assertNull(rows.resumeTarget(1, true, 0))
        assertEquals(1, rows.resumeTarget(1, false, 0)?.number)
        assertEquals(3, rows.resumeTarget(3, true, 5000)?.number)
    }

    @Test fun pageOfInterestFirstAndNoPartialCache() = runTest {
        val calls = mutableListOf<Int>()
        var offline = true
        val source = KaaSource { url ->
            val n = url.substringAfter("ep=").substringBefore('&').toInt()
            calls.add(n)
            if (n == 2 && offline) error("offline")
            JSONObject("""{"pages":[{"eps":[1]},{"eps":[2]},{"eps":[3]}],"result":[{"episode_number":$n,"slug":"e$n"}]}""")
        }
        val show = ProviderTitle("long", "Long", "", 1999, 100)
        val snapshots = mutableListOf<List<Episode>>()
        val first = source.episodePages(show, 3, snapshots::add)
        assertEquals(3, calls.first())
        assertEquals(3, snapshots.first().single().number)
        assertFalse(first.complete)
        assertEquals(listOf(1,3), first.rows.map { it.number })
        assertEquals(2, calls.count { it == 2 })
        offline = false
        assertTrue(source.episodePages(show, 3) {}.complete)
        assertEquals(3, calls.count { it == 2 })
        assertEquals(1, calls.count { it == 1 })
    }
    @Test fun signedLinksAndSubtitleExpiryLimitLifetime() {
        val stream = StreamInfo("https://cdn.example/a?exp=1800000030", "", "", "id",
            subtitles = listOf(SubtitleTrack("en","", "https://cdn.example/b?expires=1800000020")))
        assertEquals(1800000012000L, stream.validUntil(1800000000000L))
        assertEquals(1800000090000L, stream.copy(url="https://cdn.example/a", subtitles=emptyList()).validUntil(1800000000000L))
        assertTrue(episodeTtl("RELEASING") < episodeTtl("FINISHED"))
    }
    @Test fun onlyLeastRecentlyUsedValueEvicted() {
        val cache = BoundedCache<Int, String>(2)
        cache[1] = "one"; cache[2] = "two"
        assertNotNull(cache[1])
        cache[3] = "three"
        assertNull(cache[2])
        assertNotNull(cache[1])
    }
    @Test fun penaltiesDecayAndTimeoutRecovers() = runTest {
        var clock = 0L
        val health = ProviderHealth({ clock }, null, setOf("p"), StandardTestDispatcher(testScheduler))
        val normal = health.timeout("p")
        health.failed("p")
        assertTrue(health.timeout("p") < normal)
        clock += 900001
        assertEquals(normal, health.timeout("p"))
        health.played("p", 650)
        assertTrue(health.score("p") > 0)
    }

    @Test fun repeatedArtworkCannotMaskIndividualFrames() {
        val episodes = listOf(Episode(1,"a","", thumbnail="same"), Episode(2,"b","",thumbnail="same"),
            Episode(3,"c","",thumbnail="unique"))
        assertEquals(listOf("","","unique"), distinctThumbnails(episodes).map { it.thumbnail })
    }
}
