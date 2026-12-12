package dev.animeflow.data

import kotlinx.coroutines.*
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ExpandedSourcesTest {
    private val anime = Anime(7, "Title", "Title", "Title", "", "", "", 2026, 90, 12, emptyList())

    @Test fun batchIsFetchedOnceAndWrongEpisodeIsRejected() = runTest {
        var requests = 0
        val api = AnivexaSource { url ->
            if (url.contains("/episodes/")) {
                requests++
                delay(50)
                JSONObject("""{"animeonsen":{"episodes":{"sub":[{"number":1,"id":"watch/animeonsen/7/sub/animeonsen-1"}]}},
                    "anipm":{"episodes":{"sub":[{"number":1,"id":"watch/anipm/7/sub/anipm-1"}]}}}""")
            } else JSONObject("""{"anilistId":7,"episode":2,"streams":[{"type":"hls","url":"https://cdn.example/v"}]}""")
        }
        val matches = listOf("animeonsen", "anipm", "anihq").map { async { api.find(anime, it) } }.awaitAll()
        assertEquals(2, matches.filterNotNull().size)
        val title = requireNotNull(matches.first())
        assertTrue(api.streams(title, api.episodes(title).single()).isEmpty())
        assertEquals(1, requests)
    }

    @Test fun multipleSettlarServersKeepTheirOwnTracksAndIgnoreDubAndEmbeds() {
        val sources = AniPmSource().parseSources(JSONObject("""{
          "source":"https://cdn.example/main", "audioLang":"ja",
          "sources":[{"file":"https://cdn.example/main"},{"url":"https://cdn.example/dub","audioLang":"en"}],
          "servers":{"B":{"src":"https://cdn.example/backup","tracks":[{"file":"https://cdn.example/en.srt","label":"English"}]},
                     "C":{"type":"embed","url":"https://cdn.example/web"}}
        }"""), false)
        assertEquals(2, sources.size)
        assertEquals("https://cdn.example/backup", sources.first().url)
        assertEquals("application/x-subrip", sources.first().subtitles.single().mimeType)
        assertTrue(sources.last().subtitles.isEmpty())
    }

    @Test fun mp4ChecksFileSignatureAndRejectsImageOrHtml() {
        val result = AnivexaSource().parseStreamResponse("animeheaven", JSONObject("""{"streams":[
            {"url":"https://cdn.example/movie","type":"mp4","subtitleType":"hardsub"},
            {"url":"https://cdn.example/dub","type":"mp4","audioLang":"en"}]}""")).single()
        assertEquals("mp4", result.format)
        assertTrue(result.hardSub)
        assertTrue(isMp4Header(byteArrayOf(0,0,0,24) + "ftypisom".toByteArray()))
        assertFalse(isMp4Header(byteArrayOf(0,0,0,24) + "ftypavif".toByteArray()))
        assertFalse(isMp4Header("<html>error</html>".toByteArray()))
    }

    @Test fun hashCollisionsCannotSerializeUnrelatedRequests() = runTest {
        val locks = KeyedMutex<String>()
        assertEquals("Aa".hashCode(), "BB".hashCode())
        val slow = launch { locks.withLock("Aa") { delay(3000) } }
        val duplicate = async { locks.withLock("Aa") { true } }
        val fast = async { locks.withLock("BB") { true } }
        runCurrent()
        assertTrue(fast.isCompleted)
        assertFalse(duplicate.isCompleted)
        slow.cancelAndJoin()
        assertTrue(duplicate.await())
    }
    @Test fun longSeriesNeedsOnlyTheRequestedKaaPageForAnAlternative() = runTest {
        val requests = mutableListOf<String>()
        val source = KaaSource { url ->
            requests += url
            JSONObject("""{"result":[{"episode_number":1100,"slug":"next"}]}""")
        }
        val show = ProviderTitle("long", "Long", "", 1999, 100)
        repeat(2) {
            val ep = source.episodeForPlayback(show, 1100) { error("Full list must not be loaded") }
            assertEquals("ep-1100-next", ep?.slug)
        }
        assertTrue(requests.single().contains("ep=1100&lang=ja-JP"))
    }

    @Test fun failedBatchIsSharedButExplicitRetryIsImmediate() = runTest {
        var requests = 0
        val api = AnivexaSource { requests++; throw java.io.IOException("unavailable") }
        for (provider in listOf("anipm", "animeonsen", "anihq"))
            assertTrue(runCatching { api.find(anime, provider) }.isFailure)
        assertEquals(1, requests)
        api.invalidate(anime.id)
        assertTrue(runCatching { api.find(anime, "anipm") }.isFailure)
        assertEquals(2, requests)
    }
}
