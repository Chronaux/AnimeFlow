package dev.animeflow.data

import org.junit.Assert.*
import org.junit.Test

class KaaPlayerParserTest {
    private fun page(manifest: String = "https://hls.krussdomi.com/manifest/abc/master.m3u8"): String {
        val escaped = """{"manifest":[0,"$manifest"],"subtitles":[1,[[0,{"language":[0,"en"],"name":[0,"English"],"src":[0,"https://subst.krussdomi.com/en.vtt"]}]]]}"""
            .replace("\"", "&quot;")
        return "<html><astro-island component-url=\"Player\" props=\"$escaped\"></astro-island></html>"
    }

    @Test fun readsEnglishWebVttTrack() {
        val parsed = KaaPlayerParser.parse(page())
        assertNotNull(parsed)
        assertEquals("https://hls.krussdomi.com/manifest/abc/master.m3u8", parsed?.url)
        assertEquals(1, parsed?.subtitles?.size)
        assertEquals("en", parsed?.subtitles?.first()?.language)
    }

    @Test fun repairsProtocolRelativeMaster() {
        assertEquals("https://bl.krussdomi.com/x/master.m3u8",
            KaaPlayerParser.parse(page("//bl.krussdomi.com/x/master.m3u8"))?.url)
    }

    @Test fun refusesInsecureOrMissingPlayers() {
        assertNull(KaaPlayerParser.parse(page("http://evil.example/x/master.m3u8")))
        assertNull(KaaPlayerParser.parse("<html>Unavailable</html>"))
    }
}
