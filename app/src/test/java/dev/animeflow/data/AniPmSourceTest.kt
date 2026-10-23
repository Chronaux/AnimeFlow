package dev.animeflow.data

import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AniPmSourceTest {
    private val bootstrap = JSONObject("""{
      "effectiveLanguage":"sub", "settlarSelection":"selection",
      "core":{"anilistId":"154587","malId":52991,"episodes":[
        {"number":2,"title":"Two","runtimeSeconds":1440},{"number":1,"title":"One","runtimeSeconds":1560},
        {"number":3,"title":"Dub only"}]},
      "anipmPackages":{"episodes":{"1":{"sub":true,"subhard":true},"2":{"sub":true},"3":{"dub":true}}}
    }""")

    @Test fun requiresExactIdentityAndRejectsConflictingSeasonIds() {
        assertTrue(AniPmSource.identityMatches(JSONObject("""{"anilistId":"154587","malId":52991}"""),154587,52991))
        assertFalse(AniPmSource.identityMatches(JSONObject("""{"anilistId":"182255","malId":52991}"""),154587,52991))
        assertFalse(AniPmSource.identityMatches(JSONObject("""{"anilistId":"154587","malId":59978}"""),154587,52991))
        assertFalse(AniPmSource.identityMatches(JSONObject("""{"title":"Same title"}"""),154587,52991))
    }

    @Test fun publicSessionMustBelongToTheExpectedEmbedHost() {
        assertEquals("a+b",AniPmSource.embedToken("https://embed.settlar.io/?t=a%2Bb"))
        assertNull(AniPmSource.embedToken("https://evil.example/?t=token"))
        assertNull(AniPmSource.embedToken("https://user@embed.settlar.io/?t=token"))
        assertNull(AniPmSource.embedToken("http://embed.settlar.io/?t=token"))
        assertNull(AniPmSource.embedToken("https://embed.settlar.io/?t="))
    }

    @Test fun episodeListContainsOnlyAvailableSubEpisodesInOrder() {
        val episodes = AniPmSource().parseEpisodes(bootstrap)
        assertEquals(listOf(1,2),episodes.map { it.number })
        assertEquals(26,episodes.first().durationMinutes)
    }

    @Test fun exposesJapaneseHlsAndEnglishSoftSubtitlesAndRejectsDub() {
        val source = JSONObject("""{"source":"https://media.settlar.io/v1/object/signed","kind":"hls","audioLang":"ja",
          "subtitles":[{"url":"https://media.settlar.io/v1/object/sub","label":"English","srclang":"en"}]}""")
        val adapter = AniPmSource()
        val stream = adapter.parseSource(source)!!
        assertTrue(StreamRanking.hasEnglish(stream))
        assertEquals("text/vtt",stream.subtitles.single().mimeType)
        assertEquals("https://embed.settlar.io/",stream.referer)
        assertNull(adapter.parseSource(source.put("audioLang","en")))
        assertNull(adapter.parseSource(source.put("audioLang","ja").put("source","http://media.example/video")))
    }

    @Test fun fastSoftSubtitleChannelIsDeliveredBeforeTheBackupFinishes() = runTest {
        val adapter = AniPmSource(request = { url, headers ->
            assertTrue(headers.getValue("Referer").startsWith("https://"))
            when {
                url.contains("playback-bootstrap") -> bootstrap
                url.contains("/settlar/session") -> JSONObject().put("embedUrl", "https://embed.settlar.io/?t=" + if (url.contains("channel=subhard")) "hard" else "soft")
                else -> JSONObject().put("source","https://media.example/${if (url.contains("t=hard")) "hard" else "soft"}.m3u8")
                    .put("kind","hls").put("audioLang","ja")
            }
        })
        val found = mutableListOf<StreamInfo>()
        val task = async { adapter.streams(ProviderTitle("154587:settlar:6351","Frieren","",2023,100,"anipm"),Episode(1,"1","")) { found += it } }
        advanceTimeBy(100); runCurrent()
        assertEquals(1,found.size)
        assertFalse(found.single().hardSub)
        assertFalse(task.isCompleted)
        advanceUntilIdle()
        assertEquals(2,task.await().size)
        assertTrue(found.last().hardSub)
    }

    @Test fun hardSubtitleBackupNeverRanksAboveAnEnglishSoftSubtitleStream() {
        val soft = StreamInfo("https://cdn.example/soft.m3u8","https://example/","https://example","soft",
            listOf(SubtitleTrack("en","English","https://cdn.example/en.vtt")),latencyMs=180)
        val hard = soft.copy(url="https://cdn.example/hard.m3u8",server="hard",subtitles=emptyList(),latencyMs=10,hardSub=true)
        assertEquals("soft",StreamRanking.rank(listOf(hard,soft)).first().server)
    }
}
