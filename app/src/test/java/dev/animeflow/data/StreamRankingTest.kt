package dev.animeflow.data

import org.junit.Assert.*
import org.junit.Test

class StreamRankingTest {
    private fun stream(server: String, ms: Long?, hasEnglish: Boolean = false): StreamInfo =
        StreamInfo(
            "https://cdn.example.com/$server/master.m3u8", "https://cdn.example.com/",
            "https://cdn.example.com", server,
            if (hasEnglish) listOf(SubtitleTrack("en", "English", "https://cdn.example.com/sub.vtt"))
            else emptyList(), latencyMs = ms
        )

    @Test
    fun duplicateVideoUrlsKeepLaterSubtitleMetadata() {
        val bare = stream("same", 20)
        val complete = stream("same", 80, true)
        val merged = StreamRanking.rank(listOf(bare, complete))
        assertEquals(1, merged.size)
        assertTrue(StreamRanking.hasEnglish(merged.single()))
        assertEquals("en", merged.single().subtitles.single().language)
    }

    @Test
    fun choosesReachableEnglishBeforeFasterWithoutSoftSubs() {
        val ranked = StreamRanking.rank(listOf(
            stream("fast-no-subs", 20), stream("english-slow", 180, true),
            stream("english-fast", 65, true)
        ))
        assertEquals(listOf("english-fast", "english-slow", "fast-no-subs"), ranked.map { it.server })
    }

    @Test
    fun doesNotMistakeUnverifiedServerForFastOne() {
        val ranked = StreamRanking.rank(listOf(
            stream("not-verified", null, true), stream("verified", 180, false)
        ))
        assertEquals("verified", ranked.first().server)
        assertEquals("not-verified", ranked.last().server)
    }

    @Test
    fun sameUrlWithDifferentHeadersMustRemainDistinct() {
        val first = stream("same", 20).copy(referer = "https://a.example/")
        val second = stream("same", 40, true).copy(referer = "https://b.example/")
        val result = StreamRanking.rank(listOf(first, second))
        assertEquals(2, result.size)
        assertEquals(setOf(first.referer, second.referer), result.map { it.referer }.toSet())
        assertEquals("same", result.first().server)
    }

    @Test
    fun parsesProviderWatchPathsSafely() {
        assertTrue(AnivexaSource.validWatchPath("watch/anibd/16498/sub/anibd-1", "anibd", 16498))
        assertFalse(AnivexaSource.validWatchPath("watch/kaa/16498/sub/kaa-1", "anibd", 16498))
        assertFalse(AnivexaSource.validWatchPath("../watch/anibd/16498/sub/anibd-1", "anibd", 16498))
    }

    @Test
    fun rejectsNonHttpsAndLocalMediaUrls() {
        assertTrue(AnivexaSource.safeHttps("https://media.example.com/master.m3u8"))
        assertFalse(AnivexaSource.safeHttps("http://media.example.com/master.m3u8"))
        assertFalse(AnivexaSource.safeHttps("https://localhost/master.m3u8"))
    }

    @Test
    fun onlyResponsiveHlsSourcesCanAppearInSourcePicker() {
        val displayed = StreamRanking.verified(listOf(
            stream("embed-or-timeout", null, true),
            stream("working-cdn", 94, true),
            stream("server-error", null)
        ))
        assertEquals(listOf("working-cdn"), displayed.map { it.server })
    }
}

