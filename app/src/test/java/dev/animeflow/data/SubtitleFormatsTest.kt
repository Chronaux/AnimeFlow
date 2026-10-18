package dev.animeflow.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SubtitleFormatsTest {
    @Test fun preservesExternalSubtitleFormatsAndIgnoresThumbnailTracks() {
        val response = JSONObject("""{"streams":[{"type":"hls","url":"https://cdn.example/video.m3u8",
          "tracks":[
            {"file":"https://cdn.example/en.srt?token=a","label":"English","kind":"captions"},
            {"file":"https://cdn.example/thumb.vtt","kind":"thumbnails"}]}],
          "subtitles":[{"url":"https://cdn.example/sub.ass","language":"eng","label":"EN"}]}""")
        val subs = AnivexaSource().parseStreamResponse("anizone", response).single().subtitles
        assertEquals(2, subs.size)
        assertEquals(listOf("application/x-subrip", "text/x-ssa"), subs.map { it.mimeType })
        assertTrue(subs.all { it.language == "en" })
    }

    @Test fun readsNextJsPlayerWithoutBreakingEscapedBracesOrSignedUrls() {
        val html = """<script>self.__next_f.push([1,"1:[\"$\",null,{\"stream\":{\"source\":\"https://cdn.example/master.m3u8?a=1\\u0026b=2\",\"subtitles\":[{\"src\":\"https://cdn.example/en.vtt\",\"label\":\"English } CC\",\"srclang\":\"en-US\"}]}}]\n"])</script>"""
        val result = AnimeDunyaSource().parseStreams(html).single()
        assertTrue(result.url.contains("a=1&b=2"))
        assertEquals("en", result.subtitles.single().language)
        assertEquals("English } CC", result.subtitles.single().label)
    }

    @Test fun absentOrPrivateStreamsNeverBecomePlayableSources() {
        assertTrue(AnimeDunyaSource().parseStreams("""{"stream":null}""").isEmpty())
        assertTrue(AnimeDunyaSource().parseStreams("""{"stream":{"source":"https://localhost/video.m3u8"}}""").isEmpty())
    }
}
