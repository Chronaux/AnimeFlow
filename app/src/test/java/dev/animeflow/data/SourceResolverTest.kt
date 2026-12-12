package dev.animeflow.data

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SourceResolverTest {
    private val anime = Anime(7, "Title", "Title", "Title", "", "", "", 2026, 90, 12, emptyList())
    private class Adapter(override val id: String, private val waitMs: Long = 0,
        val referer: String = "https://$id.example/") : AnimeProvider {
        var searches = 0; var extractions = 0; var invalidations = 0
        var error: Exception? = null
        var year = 2026
        override suspend fun search(anime: Anime, onResults: suspend (List<ProviderTitle>) -> Unit): List<ProviderTitle> {
            searches++; delay(waitMs); error?.let { throw it }
            return listOf(ProviderTitle("slug", anime.title, "", year, 100, id)).also { onResults(it) }
        }
        override suspend fun episodes(show: ProviderTitle) = listOf(Episode(1, "ep1", "One"))
        override suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit): List<StreamInfo> {
            extractions++
            return listOf(StreamInfo("https://cdn.example/shared.m3u8", referer, referer.trimEnd('/'), id,
                listOf(SubtitleTrack("en", "English", "https://cdn.example/en.vtt")))).also { onCandidates(it) }
        }
        override fun invalidate(animeId: Int) { invalidations++ }
    }
    private fun resolver(dispatcher: TestDispatcher, vararg providers: AnimeProvider) = SourceResolver(
        providers = providers.toList(), ioDispatcher = dispatcher,
        verify = { rows, publish -> rows.map { it.copy(latencyMs = 5).also(publish) } })

    @Test fun firstProviderIsPublishedWhileSlowSearchStillRuns() = runTest {
        val fast = Adapter("fast", 10); val slow = Adapter("slow", 1000)
        val resolver = resolver(StandardTestDispatcher(testScheduler), fast, slow)
        val found = mutableListOf<ProviderTitle>()
        val task = async { resolver.discoverAvailable(anime, found::add) }
        advanceTimeBy(100); runCurrent()
        assertEquals(listOf("fast"), found.map { it.provider })
        assertFalse(task.isCompleted)
        advanceUntilIdle(); task.await()
        assertEquals(setOf("fast", "slow"), found.map { it.provider }.toSet())
        assertEquals(1, fast.extractions)
    }

    @Test fun directResumeTakesAnExactEpisodeWithoutWaitingForTheWholeScan() = runTest {
        val resolver = resolver(StandardTestDispatcher(testScheduler), Adapter("a"))
        val title = ProviderTitle("slug", "Title", "", 2026, 100, "a")
        val discovery = MutableStateFlow(SourceDiscoveryState(loading = true))
        val lookup = async { resolver.resumeEpisode(anime, 1, discovery) }
        runCurrent()
        assertFalse(lookup.isCompleted)
        discovery.value = SourceDiscoveryState(listOf(title), loading = true)
        runCurrent()
        assertTrue(lookup.isCompleted)
        assertEquals(StreamOwner(title, Episode(1, "ep1", "One")), lookup.await())
        discovery.value = SourceDiscoveryState(listOf(title))
        assertNull(resolver.resumeEpisode(anime, 2, discovery))
        discovery.value = SourceDiscoveryState(listOf(title.copy(year = 2025)))
        assertNull(resolver.resumeEpisode(anime, 1, discovery))
    }
    @Test fun failedProviderDoesNotHideWorkingIndependentProvider() = runTest {
        val broken = Adapter("broken").apply { error = IOException("offline") }
        val healthy = Adapter("healthy")
        val resolver = resolver(StandardTestDispatcher(testScheduler), broken, healthy)
        val found = mutableListOf<ProviderTitle>()
        resolver.discoverAvailable(anime, found::add)
        assertEquals("healthy", found.single().provider)
        assertEquals(SourceFailureKind.NETWORK, resolver.failures.value.single().kind)
    }
    @Test fun wrongSeasonCannotBecomeAnAutomaticCandidate() = runTest {
        val resolver = resolver(StandardTestDispatcher(testScheduler), Adapter("wrong").apply { year = 2025 })
        val found = mutableListOf<ProviderTitle>()
        resolver.discoverAvailable(anime, found::add)
        assertTrue(found.isEmpty())
    }
    @Test fun cancellationIsNotRecordedAsProviderOutage() = runTest {
        val resolver = resolver(StandardTestDispatcher(testScheduler), Adapter("slow", 30_000))
        val task = launch { resolver.discoverAvailable(anime) {} }
        advanceTimeBy(100); task.cancelAndJoin()
        assertTrue(resolver.failures.value.isEmpty())
    }
    @Test fun timeoutIsDifferentFromNoMatches() = runTest {
        val resolver = resolver(StandardTestDispatcher(testScheduler), Adapter("slow", 30_000))
        val error = runCatching { resolver.discoverAvailable(anime) {} }.exceptionOrNull()
        assertTrue(error is SourceException)
        assertEquals(SourceFailureKind.TIMEOUT, (error as SourceException).failure.kind)
    }
    @Test fun refreshUsesActualOwnerAndDoesNotEvictDifferentHeadersAtSameUrl() = runTest {
        val primary = Adapter("primary"); val backup = Adapter("backup")
        val resolver = resolver(StandardTestDispatcher(testScheduler), primary, backup)
        val a = ProviderTitle("slug", "Title", "", 2026, 100, "primary")
        val b = a.copy(provider = "backup")
        val episode = Episode(1, "ep1", "One")
        val first = resolver.streams(a, episode) { resolver.verifyStreams(it) {} }.single()
        val reserve = resolver.streams(b, episode) { resolver.verifyStreams(it) {} }.single()
        assertNotEquals(first.key, reserve.key)
        assertEquals(b, reserve.owner?.title)
        resolver.refresh(anime, reserve)
        resolver.streams(a, episode)
        assertEquals(1, primary.extractions)
        assertEquals(2, backup.extractions)
        assertEquals(0, primary.invalidations)
        assertEquals(1, backup.invalidations)
    }
    @Test fun refreshDoesNotReturnAnOldReserveWithCachedLatencyOrAnExpiredTrack() = runTest {
        val adapter = Adapter("a")
        val resolver = resolver(StandardTestDispatcher(testScheduler), adapter)
        val title = ProviderTitle("slug","Title","",2026,100,"a")
        val first = resolver.streams(title, Episode(1,"ep1","One")).single()
        val reserve = first.copy(url = "https://old.example/reserve.m3u8")
        val stale = first.copy(subtitles = listOf(SubtitleTrack("en","English","https://old.example/sub.vtt")))
        resolver.verifyStreams(listOf(stale, reserve)) {}
        val renewed = resolver.refresh(anime, stale)
        assertEquals(listOf(first), renewed)
        assertNull(renewed.single().latencyMs)
        assertEquals(2, adapter.extractions)
    }
    @Test fun retryInvalidatesPartiallyDiscoveredTitleBeforeSlowProvidersFinish() = runTest {
        val fast = Adapter("fast"); val slow = Adapter("slow", 10_000)
        val resolver = resolver(StandardTestDispatcher(testScheduler), fast, slow)
        val task = launch { resolver.discoverAvailable(anime) {} }
        runCurrent()
        assertEquals(1, fast.extractions)
        val show = ProviderTitle("slug", "Title", "", 2026, 100, "fast")
        task.cancelAndJoin()
        resolver.invalidate(anime.id)
        resolver.streams(show, Episode(1, "ep1", "One"))
        assertEquals(2, fast.extractions)
    }

    @Test fun diskHitDoesNotSuppressNewProviderAndFinalListIsNotDeliveredTwice() = runTest {
        val dir = java.nio.file.Files.createTempDirectory("discovery").toFile()
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val old = Adapter("old")
            fun create(vararg adapters: AnimeProvider) = SourceResolver(dir, adapters.toList(), dispatcher,
                verify = { rows, publish -> rows.map { it.copy(latencyMs = 5).also(publish) } })
            create(old).discoverAvailable(anime) {}
            val second = create(old, Adapter("new"))
            val found = mutableListOf<String>()
            second.discoverAvailable(anime) { found.add(it.provider) }
            assertEquals(setOf("old", "new"), found.toSet())
            assertEquals(1, old.searches)
            var callbacks = 0
            second.streams(ProviderTitle("slug","Title","",2026,100,"old"), Episode(2,"ep2","")) { callbacks++ }
            assertEquals(1, callbacks)
        } finally { dir.deleteRecursively() }
    }
}
