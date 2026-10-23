package dev.animeflow.data

import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoadingRegressionTest {
    @Test fun cancellationActuallyClosesTheHttpCall() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
            val call = OkHttpClient().newCall(Request.Builder().url(server.url("/slow")).build())
            val job = launch(Dispatchers.Default) { call.readCancellable { it.body!!.string() } }
            assertNotNull(server.takeRequest(2, TimeUnit.SECONDS))
            withTimeout(1000) { job.cancelAndJoin() }
            assertTrue(call.isCanceled())
        }
    }

    @Test fun firstVerifiedServerArrivesBeforeSlowestProbe() = runTest {
        StreamRanking.invalidate()
        fun stream(name: String) = StreamInfo("https://example.com/$name.m3u8", "https://example.com/", "https://example.com", name)
        val found = mutableListOf<String>()
        val task = async {
            StreamRanking.probeAndRank(listOf(stream("fast"), stream("slow")), measure = {
                delay(if (it.server == "fast") 10 else 3000)
                25L
            }) { found += it.server }
        }
        advanceTimeBy(50); runCurrent()
        assertEquals(listOf("fast"), found)
        assertFalse(task.isCompleted)
        advanceUntilIdle()
        assertEquals(2, task.await().size)
    }

    @Test fun catalogOmitsDescriptionsAndRequestsHighQualityCovers() {
        val query = buildAniListDiscoverPayload("", false).getString("query")
        assertFalse(query.contains("description"))
        assertTrue(query.contains("coverImage { extraLarge large }"))
        assertTrue(query.contains("idMal"))
    }

    @Test fun favoritesUseOneBatchAndKeepRequestedOrder() = runTest {
        var requests = 0
        val repo = AniListRepository(request = { payload ->
            requests++
            assertEquals(listOf(2, 1), (payload.getJSONObject("variables").getJSONArray("ids")).let { a ->
                (0 until a.length()).map { a.getInt(it) }
            })
            JSONObject("""{"data":{"Page":{"media":[{"id":1},{"id":2}]}}}""")
        })
        assertEquals(listOf(2, 1), repo.byIds(listOf(2, 1)).map { it.id })
        assertEquals(1, requests)
    }

    @Test fun previousCatalogIsAvailableWithoutNetworkOnColdStart() = runTest {
        val dir = Files.createTempDirectory("anilist-test").toFile()
        try {
            File(dir, "anilist-trending.json").writeText("""[{"id":5,"title":{"english":"Saved title"}}]""")
            val repo = AniListRepository(dir, request = { error("Network must not run") })
            assertEquals("Saved title", repo.cachedDiscover("", false).single().title)
        } finally { dir.deleteRecursively() }
    }

    @Test fun dashProbeRejectsXmlErrorPages() {
        assertFalse(ManifestFormat.matches("<?xml version=\"1.0\"?><Error>Denied</Error>", "dash"))
        assertTrue(ManifestFormat.matches("\uFEFF <?xml version=\"1.0\"?>\n<MPD xmlns=\"urn:mpeg:dash:schema:mpd:2011\">", "dash"))
        assertTrue(ManifestFormat.matches("\uFEFF#EXTM3U\n#EXT-X-VERSION:3", "hls"))
        assertFalse(ManifestFormat.matches("<html>Not a playlist</html>", "hls"))
    }
}
