package dev.animeflow.player

import dev.animeflow.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {
    private val anime = Anime(7, "Title", "Title", "Title", "", "", "", 2026, 90, 12, emptyList())
    private val title = ProviderTitle("show", "Title", "", 2026, 100, "primary")
    private val episode = Episode(1, "ep1", "One")
    private fun stream(name: String, english: Boolean = true, referer: String = "https://$name.example/") =
        StreamInfo("https://cdn.example/$name.m3u8", referer, referer.trimEnd('/'), name,
            if (english) listOf(SubtitleTrack("en", "English", "https://cdn.example/en.vtt")) else emptyList(),
            latencyMs = 5, owner = StreamOwner(title, episode), maxVideoHeight = 1080)
    private class Sources(var primary: List<StreamInfo>, var backup: List<StreamInfo> = emptyList()) : PlaybackSources {
        var waitForBackup = 0L; var primaryWait = 0L
        var refreshes = 0; var refreshed: List<StreamInfo> = emptyList()
        var refreshDelay = 0L
        var reachable = true
        var probes = 0
        val rejected = mutableListOf<StreamInfo>()
        var rows = listOf(Episode(1, "ep1", "One"), Episode(2, "ep2", "Two"))
        var episodeDelay = 0L
        var prepared = 0
        override suspend fun episodes(show: ProviderTitle): List<Episode> { delay(episodeDelay); return rows }
        override suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit): List<StreamInfo> {
            delay(primaryWait)
            onCandidates(primary); return primary
        }
        override suspend fun alternatives(anime: Anime, episodeNumber: Int, exclude: String?, onStreams: suspend (List<StreamInfo>) -> Unit) {
            delay(waitForBackup); onStreams(backup)
        }
        override suspend fun verifyStreams(streams: List<StreamInfo>, onVerified: (StreamInfo) -> Unit) = streams.onEach(onVerified)
        override suspend fun reachable(stream: StreamInfo): Boolean { probes++; return reachable }
        override suspend fun refresh(anime: Anime, stream: StreamInfo): List<StreamInfo> {
            refreshes++; delay(refreshDelay); return refreshed
        }
        override suspend fun preload(show: ProviderTitle, episode: Episode) { prepared++ }
        override fun reject(stream: StreamInfo) { rejected += stream }
        override fun invalidate(animeId: Int) {}
    }
    @Test fun failureOfSameUrlWithDifferentHeadersCanUseTheOtherVariant() = runTest {
        val a = stream("one")
        val b = a.copy(referer = "https://different.example/", server = "different")
        val source = Sources(listOf(a), listOf(b))
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.failure(a, PlaybackFailureKind.UNAVAILABLE); runCurrent()
        assertEquals(b.key, controller.state.value.stream?.key)
        assertEquals(listOf(a), source.rejected)
        controller.close()
    }
    @Test fun automaticRecoveryDoesNotDiscardEnglishSoftSubtitlesButManualChoiceIsAllowed() = runTest {
        val primary = stream("primary"); val noSubs = stream("nosubs", false)
        val controller = PlaybackController(backgroundScope, Sources(listOf(primary), listOf(noSubs)))
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.failure(primary, PlaybackFailureKind.UNAVAILABLE); runCurrent()
        assertEquals(PlaybackPhase.FAILED, controller.state.value.phase)
        controller.select(noSubs)
        assertEquals(noSubs, controller.state.value.stream)
        controller.close()
    }
    @Test fun networkRetriesSameStreamOnceThenUsesBackup() = runTest {
        val primary = stream("primary"); val reserve = stream("reserve")
        val controller = PlaybackController(backgroundScope, Sources(listOf(primary), listOf(reserve)))
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        val revision = controller.state.value.revision
        controller.failure(primary, PlaybackFailureKind.NETWORK)
        advanceTimeBy(750); runCurrent()
        assertEquals(primary.key, controller.state.value.stream?.key)
        assertTrue(controller.state.value.revision > revision)
        controller.failure(primary, PlaybackFailureKind.NETWORK); runCurrent()
        assertEquals(reserve.key, controller.state.value.stream?.key)
        controller.close()
    }
    @Test fun expiredSessionIsRefreshedBeforeSwitchingToAnotherProvider() = runTest {
        val old = stream("expired"); val fresh = stream("fresh")
        val source = Sources(listOf(old)).apply { refreshed = listOf(fresh) }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.failure(old, PlaybackFailureKind.EXPIRED); runCurrent()
        assertEquals(1, source.refreshes)
        assertEquals(fresh, controller.state.value.stream)
        controller.close()
    }
    @Test fun openingAnotherEpisodeCancelsStaleExtractionAndRecovery() = runTest {
        val primary = stream("primary")
        val source = Sources(listOf(primary)).apply { primaryWait = 1000 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        source.primary = listOf(stream("second")); source.primaryWait = 0
        controller.open(PlaybackRequest(anime, title, Episode(2, "ep2", "Two"))); runCurrent()
        advanceTimeBy(2000); runCurrent()
        assertEquals(2, controller.state.value.request?.episode?.number)
        assertEquals("second", controller.state.value.stream?.server)
        controller.close()
    }
    @Test fun lateCompatibleBackupCanRecoverWhileDiscoveryIsStillRunning() = runTest {
        val primary = stream("primary"); val backup = stream("backup")
        val source = Sources(listOf(primary), listOf(backup)).apply { waitForBackup = 1000 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.failure(primary, PlaybackFailureKind.UNAVAILABLE); runCurrent()
        assertEquals(PlaybackPhase.RECOVERING, controller.state.value.phase)
        advanceTimeBy(1100); runCurrent()
        assertEquals(backup, controller.state.value.stream)
        controller.close()
    }
    @Test fun recoveryBudgetPreventsEndlessRotatingExpiredUrls() = runTest {
        val source = Sources(listOf(stream("initial")))
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        repeat(4) { i ->
            source.refreshed = listOf(stream("fresh$i"))
            controller.failure(requireNotNull(controller.state.value.stream), PlaybackFailureKind.EXPIRED); runCurrent()
        }
        assertEquals(3, source.refreshes)
        assertEquals(PlaybackPhase.FAILED, controller.state.value.phase)
        controller.close()
    }
    @Test fun countdownCanBeCancelledAndDoesNotAdvanceWhileBackgrounded() = runTest {
        val controller = PlaybackController(backgroundScope, Sources(listOf(stream("primary"))))
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.ready(); controller.ended(); runCurrent()
        advanceTimeBy(2000); controller.onStop()
        // A queued native ENDED event may arrive after the lifecycle STOP event.
        controller.ended(); runCurrent()
        advanceTimeBy(6000); runCurrent()
        assertNull(controller.state.value.pendingEpisode)
        controller.onStart(); runCurrent()
        advanceTimeBy(5000); runCurrent()
        assertEquals(2, controller.consumeNext()?.number)
        assertNull(controller.consumeNext())
        controller.close()
    }

    @Test fun englishTrackWithinTheGraceWindowWinsAndLateResultsDoNotRestartPlayback() = runTest {
        val bare = stream("bare", false)
        val english = stream("english")
        val sources = Sources(listOf(bare), listOf(english)).apply { waitForBackup = 2200 }
        val controller = PlaybackController(backgroundScope, sources)
        val request = PlaybackRequest(anime, title, episode)
        controller.open(request)
        advanceTimeBy(2199); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(1); runCurrent()
        assertEquals(english, controller.state.value.stream)
        sources.waitForBackup = 4000
        controller.open(request, force = true)
        advanceTimeBy(2999); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(1); runCurrent()
        assertEquals(bare, controller.state.value.stream)
        advanceTimeBy(4000); runCurrent()
        assertEquals(bare, controller.state.value.stream)
        assertEquals(2, controller.state.value.servers.size)
        controller.close()
    }

    @Test fun waitsForFullHdInsteadOfStartingFast480p() = runTest {
        val low = stream("low").copy(maxVideoHeight = 480)
        val high = stream("high")
        val source = Sources(listOf(low), listOf(high)).apply { waitForBackup = 2000 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(1999); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(1); runCurrent()
        assertEquals(high, controller.state.value.stream)
        assertEquals(listOf(high, low), controller.state.value.servers)
        controller.close()
    }

    @Test fun englishGraceDoesNotDelayManualChoicesDisabledSubsOrCompletedSearch() = runTest {
        val bare = stream("bare", false)
        val sources = Sources(listOf(bare), listOf(stream("en"))).apply { waitForBackup = 4000 }
        val request = PlaybackRequest(anime, title, episode)
        val manual = PlaybackController(backgroundScope, sources)
        manual.open(request); runCurrent()
        manual.select(bare); advanceTimeBy(4100); runCurrent()
        assertEquals(bare, manual.state.value.stream)
        manual.close()
        val off = PlaybackController(backgroundScope, sources, preferEnglish = { false })
        off.open(request); runCurrent()
        assertEquals(bare, off.state.value.stream)
        off.close()
        sources.waitForBackup = 0; sources.backup = emptyList()
        val completed = PlaybackController(backgroundScope, sources)
        completed.open(request); runCurrent()
        assertEquals(bare, completed.state.value.stream)
        completed.close()
    }

    @Test fun refreshAfterLongPauseRetainsQualityAndEnglishAndIgnoresUnchangedLinks() = runTest {
        val active = stream("active")
        val sources = Sources(listOf(active))
        val controller = PlaybackController(backgroundScope, sources)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent(); controller.ready()
        val revision = controller.state.value.revision
        controller.checkSession(pausedMs = 89_999); runCurrent()
        assertEquals(0, sources.refreshes)
        for (replacement in listOf(listOf(stream("other").copy(latencyMs = 1), active),
            listOf(stream("bare", false)), listOf(stream("low").copy(maxVideoHeight = 480)))) {
            sources.refreshed = replacement
            controller.checkSession(pausedMs = 90_000); runCurrent()
            assertEquals(active, controller.state.value.stream)
            assertEquals(revision, controller.state.value.revision)
        }
        val fresh = stream("fresh")
        sources.refreshed = listOf(fresh)
        controller.checkSession(pausedMs = 90_000); runCurrent()
        assertEquals(fresh, controller.state.value.stream)
        assertEquals(revision + 1, controller.state.value.revision)
        assertEquals(listOf(fresh), controller.state.value.servers)
        controller.close()
    }

    @Test fun expiryOfSubtitleAloneRefreshesEvenAfterAShortPause() = runTest {
        val now = System.currentTimeMillis()
        val active = stream("same")
        val old = active.copy(subtitles = listOf(active.subtitles.single().copy(url = "https://cdn.example/en?exp=${now + 25000}")))
        val sources = Sources(listOf(old)).apply { refreshed = listOf(active) }
        val controller = PlaybackController(backgroundScope, sources)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent(); controller.ready()
        controller.checkSession(5000, now = now); runCurrent()
        assertEquals(1, sources.refreshes)
        assertEquals(active, controller.state.value.stream)
        assertEquals(active.subtitles, controller.state.value.servers.single().subtitles)
        controller.close()
    }

    @Test fun validatedNetworkOnlyRenewsBrokenLinksAndHonorsBackgroundAndManualChoice() = runTest {
        val active = stream("active")
        val backup = stream("manual").copy(owner = StreamOwner(title.copy(provider = "reserve"), episode))
        val stale = stream("stale")
        val sources = Sources(listOf(active, stale), listOf(backup)).apply { refreshed = listOf(stream("fresh")) }
        val controller = PlaybackController(backgroundScope, sources)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent(); controller.ready()
        controller.networkRestored(); runCurrent()
        assertEquals(1, sources.probes); assertEquals(0, sources.refreshes)
        sources.reachable = false
        controller.onStop(); controller.networkRestored(); runCurrent()
        assertEquals(1, sources.probes)
        controller.onStart(); runCurrent()
        assertEquals("fresh", controller.state.value.stream?.server)
        assertEquals(setOf("fresh", "manual"), controller.state.value.servers.map { it.server }.toSet())
        controller.ready()
        sources.refreshDelay = 2000; sources.refreshed = listOf(stream("late"))
        controller.networkRestored(); runCurrent()
        controller.select(backup); advanceTimeBy(3000); runCurrent()
        assertEquals(backup, controller.state.value.stream)
        controller.close()
    }

    @Test fun endingPreparationRespectsNetworkBufferAndPlaybackSpeed() = runTest {
        val sources = Sources(listOf(stream("a")))
        val controller = PlaybackController(backgroundScope, sources)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent(); controller.ready()
        fun tick(speed: Float = 2f, unmetered: Boolean = true, buffer: Long = 1_300_000) {
            controller.progress(1_220_000, 1_410_000, buffer, speed, true, unmetered, endingStart = 1_300_000)
            runCurrent()
        }
        tick(speed = 1f); tick(unmetered = false); tick(buffer = 1_225_000)
        assertEquals(0, sources.prepared)
        tick(); tick()
        assertEquals(1, sources.prepared)
        assertFalse(shouldPrepare(100_000, 1_410_000, 200_000, 1f, 130_000))
        assertTrue(shouldPrepare(1_390_000, 1_410_000, 1_410_000, 1f))
        controller.close()
    }

    @Test fun lowQualityStartsWhenDeadlineExpiresWithoutRestartingForLateHd() = runTest {
        val low = stream("low").copy(maxVideoHeight = 480)
        val high = stream("high")
        val source = Sources(listOf(low), listOf(high)).apply { waitForBackup = 5000 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        advanceTimeBy(3000); runCurrent()
        assertEquals(low, controller.state.value.stream)
        advanceTimeBy(2000); runCurrent()
        assertEquals(low, controller.state.value.stream)
        assertEquals(high, controller.state.value.servers.first())
        controller.close()
    }

    @Test fun completedSearchStartsLowImmediatelyAndManualChoiceBypassesGrace() = runTest {
        val low = stream("low").copy(maxVideoHeight = 720)
        val high = stream("high")
        val source = Sources(listOf(low), listOf(high)).apply { waitForBackup = 5000 }
        val controller = PlaybackController(backgroundScope, source)
        val request = PlaybackRequest(anime, title, episode)
        controller.open(request); runCurrent()
        controller.select(low)
        assertEquals(low, controller.state.value.stream)
        advanceTimeBy(5000); runCurrent()
        assertEquals(low, controller.state.value.stream)
        source.backup = emptyList(); source.waitForBackup = 0
        controller.open(request, force = true); runCurrent()
        assertEquals(low, controller.state.value.stream)
        controller.close()
    }

    @Test fun unknownQualityDoesNotBeatVerifiedFullHd() = runTest {
        val unknown = stream("unknown").copy(maxVideoHeight = null)
        val high = stream("high")
        val source = Sources(listOf(unknown), listOf(high)).apply { waitForBackup = 900 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(900); runCurrent()
        assertEquals(high, controller.state.value.stream)
        controller.close()
    }

    @Test fun recoveryWaitsForLateFullHdBeforeUsingLowQuality() = runTest {
        val high = stream("high")
        val low = stream("low").copy(maxVideoHeight = 480)
        val backup = stream("backup")
        val source = Sources(listOf(high, low), listOf(backup)).apply { waitForBackup = 1500 }
        val controller = PlaybackController(backgroundScope, source)
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.failure(high, PlaybackFailureKind.UNAVAILABLE); runCurrent()
        assertNull(controller.state.value.stream)
        advanceTimeBy(1500); runCurrent()
        assertEquals(backup, controller.state.value.stream)
        controller.close()
    }

    @Test fun replayCancelsTheOldCountdownAndAllowsAnotherAtTheNextEnd() = runTest {
        val controller = PlaybackController(backgroundScope, Sources(listOf(stream("primary"))))
        controller.open(PlaybackRequest(anime, title, episode)); runCurrent()
        controller.ready(); controller.ended(); runCurrent()
        controller.replay()
        advanceTimeBy(6000); runCurrent()
        assertFalse(controller.state.value.ended)
        assertNull(controller.consumeNext())
        controller.ended(); runCurrent()
        advanceTimeBy(5001); runCurrent()
        assertEquals(2, controller.consumeNext()?.number)
        controller.close()
    }

    @Test fun preloadFollowsRealTimeBufferMeteringAndLatePages() = runTest {
        val sources = Sources(listOf(stream("a"))).apply { episodeDelay = 5000 }
        val controller = PlaybackController(this, sources)
        controller.open(PlaybackRequest(anime, title, episode))
        runCurrent()
        controller.ready()
        fun tick(speed: Float = 2f, wifi: Boolean = true, buffered: Long = 80_000L) {
            controller.progress(20_000, 95_000, buffered, speed, true, wifi, 3000)
            runCurrent()
        }
        tick()
        advanceTimeBy(5001)
        tick(speed = 1f); tick(wifi = false); tick(buffered = 21_000)
        assertEquals(0, sources.prepared)
        tick(); tick()
        assertEquals(1, sources.prepared)
        controller.close()
    }
    @Test fun latePagesStartCountdownOnlyForImmediateSuccessor() = runTest {
        val sources = Sources(listOf(stream("a"))).apply { episodeDelay = 2000 }
        val controller = PlaybackController(this, sources)
        controller.open(PlaybackRequest(anime, title, episode))
        runCurrent(); controller.ready(); controller.ended()
        advanceUntilIdle()
        assertEquals(2, controller.consumeNext()?.number)
        sources.rows = listOf(episode, Episode(3, "ep3", "Three"))
        controller.open(PlaybackRequest(anime, title, episode), true)
        runCurrent(); controller.ready(); controller.ended()
        advanceUntilIdle()
        assertNull(controller.consumeNext())
        controller.close()
    }

    @Test fun reconnectOnlyAfterTerminalNetworkFailureAndKeepEnglish() = runTest {
        val a = stream("primary")
        val sources = Sources(listOf(a))
        val controller = PlaybackController(this, sources)
        controller.open(PlaybackRequest(anime, title, episode))
        advanceUntilIdle()
        controller.ready()
        val revision = controller.state.value.revision
        controller.networkRestored()
        assertEquals(revision, controller.state.value.revision)
        repeat(2) { controller.failure(a, PlaybackFailureKind.NETWORK); advanceUntilIdle() }
        assertEquals(PlaybackPhase.FAILED, controller.state.value.phase)
        sources.primary = listOf(stream("other", false), stream("english"))
        controller.networkRestored()
        advanceUntilIdle()
        assertEquals("english", controller.state.value.stream?.server)
        assertTrue(controller.state.value.revision > revision)
        controller.close()
    }
}
