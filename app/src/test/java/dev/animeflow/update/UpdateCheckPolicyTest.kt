package dev.animeflow.update

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class UpdateCheckPolicyTest {
    @Test fun pollingChecksImmediatelyThenEveryFifteenMinutesAndStopsOnCancellation() = runTest {
        var checks = 0
        val job = backgroundScope.launch { runForegroundUpdateChecks { checks++ } }
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(UPDATE_CHECK_INTERVAL_MS - 1)
        runCurrent()
        assertEquals(1, checks)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(2, checks)
        job.cancel()
        advanceTimeBy(UPDATE_CHECK_INTERVAL_MS)
        runCurrent()
        assertEquals(2, checks)
        val resumed = backgroundScope.launch { runForegroundUpdateChecks { checks++ } }
        runCurrent()
        assertEquals(3, checks)
        resumed.cancel()
    }

    @Test fun deferredVersionIsNotOfferedAutomaticallyButManualAndNewerVersionsAreAllowed() {
        assertTrue(shouldOfferUpdate(25, -1, false))
        assertFalse(shouldOfferUpdate(25, 25, false))
        assertFalse(shouldOfferUpdate(24, 25, false))
        assertTrue(shouldOfferUpdate(25, 25, true))
        assertTrue(shouldOfferUpdate(26, 25, false))
    }

    @Test fun manifestRequestsUseUniqueUrlsAndDisableCaching() {
        val first = freshManifestRequest("first")
        val second = freshManifestRequest("second")
        assertEquals("raw.githubusercontent.com", first.url.host)
        assertEquals("/Chronaux/AnimeFlow-Updates/main/latest.json", first.url.encodedPath)
        assertEquals("first", first.url.queryParameter("check"))
        assertNotEquals(first.url, second.url)
        assertTrue(first.cacheControl.noCache)
        assertTrue(first.cacheControl.noStore)
        assertNotEquals(freshManifestRequest().url, freshManifestRequest().url)
    }
}
