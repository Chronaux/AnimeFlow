package dev.animeflow.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class AnivexaSourceTest {
    private val source = AnivexaSource()

    @Test fun secondaryServerIsStillEligibleForManifestVerification() {
        val response = JSONObject("""{"streams":[
            {"url":"https://cdn.example.com/backup.m3u8","type":"hls","isActive":false}
        ]}""")
        assertEquals(1, source.parseStreamResponse("senshi", response).size)
    }

    @Test fun embedOnlySourceExplainsWhyPlaybackIsUnavailable() {
        val response = JSONObject("""{"streams":[
            {"url":"https://example.com/embed?id=1","type":"embed","server":"SR"},
            {"url":"https://example.com/embed?id=2","type":"embed","server":"SB"}
        ]}""")
        val failure = assertThrows(IllegalStateException::class.java) {
            source.parseStreamResponse("anibd", response)
        }
        assertTrue(failure.message.orEmpty().contains("веб-плееры"))
    }

    @Test fun directHlsIsAvailableEvenWithEmbedLinks() {
        val response = JSONObject("""{"streams":[
            {"url":"https://example.com/embed","type":"embed"},
            {"url":"https://cdn.example.com/master.m3u8","type":"hls",
             "server":"CDN","referer":"https://example.com/"}
        ]}""")
        val streams = source.parseStreamResponse("anibd", response)
        assertEquals(1, streams.size)
        assertEquals("AniBD · CDN", streams.single().server)
    }

    @Test fun dashStreamsAreAcceptedAsPlayable() {
        val response = JSONObject("""{"streams":[
            {"url":"https://cdn.example.com/manifest.mpd",
             "type":"dash","server":"BirdStream"}
        ]}""")
        val stream = source.parseStreamResponse("kaa", response).single()
        assertEquals("dash", stream.format)
    }

    @Test fun emptyListHasUsefulErrorAndAniDbAppIsRecognized() {
        val failure = assertThrows(IllegalStateException::class.java) {
            source.parseStreamResponse("anidbapp", JSONObject("""{"streams":[]}"""))
        }
        assertTrue(failure.message.orEmpty().contains("видеопоток"))
        assertTrue(AnivexaSource.validWatchPath(
            "watch/anidbapp/16498/sub/anidbapp-1", "anidbapp", 16498))
        assertTrue(AnivexaSource.validWatchPath(
            "watch/2dhive/16498/sub/2dhive-2", "2dhive", 16498))
        assertEquals("AnimeDunya", AnivexaSource.name("animedunya"))
        assertEquals("Senshi", AnivexaSource.name("senshi"))
    }
}

