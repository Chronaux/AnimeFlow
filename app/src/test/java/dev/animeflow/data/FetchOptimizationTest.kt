package dev.animeflow.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FetchOptimizationTest {
    private fun page(vararg ids: Int) = JSONObject("""{"data":{"Page":{"media":[${ids.joinToString { "{\"id\":$it}" }}]}}}""")

    @Test fun concurrentCatalogRequestsShareOneNetworkResponse() = runTest {
        var calls = 0
        val repo = AniListRepository(request = { calls++; delay(100); page(1) })
        val first = async { repo.discover("Frieren") }
        val second = async { repo.discover("  FRIEREN  ") }
        advanceUntilIdle()
        assertEquals(first.await(), second.await())
        assertEquals(1, calls)
    }

    @Test fun unrelatedTitleDetailsDoNotWaitForOneAnother() = runTest {
        val repo = AniListRepository(request = {
            val id = it.getJSONObject("variables").getInt("id")
            delay(if (id == 1) 2000 else 10)
            JSONObject("""{"data":{"Media":{"id":$id}}}""")
        })
        val slow = async { repo.byId(1) }
        val fast = async { repo.byId(2) }
        advanceTimeBy(50); runCurrent()
        assertTrue(fast.isCompleted)
        assertFalse(slow.isCompleted)
        advanceUntilIdle()
        assertEquals(2, fast.await()?.id)
    }

    @Test fun freshDiskCatalogDoesNotImmediatelyFetchTheSameDataAgain() = runTest {
        val dir = Files.createTempDirectory("anilist-fresh").toFile()
        try {
            File(dir, "anilist-trending.json").writeText("""[{"id":7}]""")
            val repo = AniListRepository(dir, request = { error("Fresh cache must be reused") })
            repo.cachedDiscover("", false)
            assertEquals(7, repo.discover().single().id)
        } finally { dir.deleteRecursively() }
    }

    @Test fun libraryRequestsOnlyMissingCardsAndPreservesOrder() = runTest {
        var calls = 0
        val repo = AniListRepository(request = { payload ->
            calls++
            if (payload.has("variables")) {
                val ids = payload.getJSONObject("variables").getJSONArray("ids")
                assertEquals(1, ids.length()); assertEquals(2, ids.getInt(0))
                page(2)
            } else page(1)
        })
        repo.discover()
        assertEquals(listOf(2, 1), repo.byIds(listOf(2, 1)).map { it.id })
        repo.byIds(listOf(1, 2))
        assertEquals(2, calls)
    }

    @Test fun catalogPaginationUsesCorrectPageAndServerHasNextPage() = runTest {
        val calls = mutableListOf<Int>()
        val repo = AniListRepository(request = { payload ->
            val page = Regex("Page\\(page: (\\d+)").find(payload.getString("query"))?.groupValues?.get(1)?.toInt() ?: 1
            calls += page
            JSONObject("""{"data":{"Page":{"pageInfo":{"hasNextPage":${page == 1}},"media":[{"id":${100 + page}}]}}}""")
        })
        assertEquals(101, repo.discover().single().id)
        assertTrue(repo.hasNextPage("", false, 1))
        assertEquals(102, repo.discover(page = 2).single().id)
        assertFalse(repo.hasNextPage("", false, 2))
        assertEquals(listOf(1, 2), calls)
    }

    @Test fun duplicateInFlightManifestChecksUseOneHttpProbe() = runTest {
        StreamRanking.invalidate()
        val stream = StreamInfo("https://cdn.example.com/dedup.m3u8", "https://example.com/", "https://example.com", "test")
        var calls = 0
        val measure: suspend (StreamInfo) -> Long? = { calls++; delay(200); 37L }
        val first = async { StreamRanking.probeAndRank(listOf(stream), measure) }
        val second = async { StreamRanking.probeAndRank(listOf(stream), measure) }
        advanceUntilIdle()
        assertEquals(37L, first.await().single().latencyMs)
        assertEquals(first.await(), second.await())
        assertEquals(1, calls)
        StreamRanking.invalidate()
    }
}
