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
        val parsed = KaaPlayerParser.parse(page("http://evil.example/x/master.m3u8"))
        assertNull(parsed?.url)
        assertEquals(1, parsed?.subtitles?.size)
        assertNull(KaaPlayerParser.parse("<html>Unavailable</html>"))
    }

    @Test fun readsMultipleSoftSubtitleTracksFromRealWorldAstroShape() {
        val props = """{"manifest":[0,"//bl.krussdomi.com/x/master.m3u8"],"subtitles":[1,[[0,{"language":[0,"en"],"name":[0,"English"],"src":[0,"https://subst.krussdomi.com/xyz/en.vtt"]}],[0,{"language":[0,"es"],"name":[0,"Spanish"],"src":[0,"https://subst.krussdomi.com/xyz/es.vtt"]}]]]}"""
            .replace("\"", "&quot;")
        val html = "<astro-island title=\"A > B\" component-url=\"Other\"></astro-island>" +
            "<astro-island props='$props' component-url=\"VidstackPlayer\"></astro-island>"
        val parsed = KaaPlayerParser.inspect(html)
        assertNotNull(parsed.parsed)
        assertEquals("https://bl.krussdomi.com/x/master.m3u8", parsed.parsed?.url)
        assertEquals(listOf("en", "es"), parsed.parsed?.subtitles?.map { it.language })
    }

    @Test fun extractsFromAstroWithWhitespaceAndReorderedAttributes() {
        val props = """{"manifest":[0,"https://hls.krussdomi.com/x/master.m3u8"],"subtitles":[1,[[0,{"language":[0,"en"],"name":[0,"English"],"src":[0,"https://subst.krussdomi.com/sub/1.vtt"]}]]]}"""
            .replace("\"", "&#34;")
        val html = "<astro-island\n ssr props = \"$props\" uid=\"Z1\"></astro-island>"
        assertEquals(1, KaaPlayerParser.parse(html)?.subtitles?.size)
    }

    @Test fun diagnosesMissingPropsInsteadOfMisreportingMissingSubtitles() {
        val inspection = KaaPlayerParser.inspect("<astro-island props=\"{}\"></astro-island>")
        assertNull(inspection.parsed)
        assertTrue(inspection.reason.contains("manifest"))
    }

    @Test fun rejectsArbitraryExternalSubtitleHosts() {
        val props = """{"manifest":[0,"https://hls.krussdomi.com/x/master.m3u8"],"subtitles":[1,[[0,{"language":[0,"en"],"name":[0,"English"],"src":[0,"https://other.example/steal.vtt"]}]]]}"""
            .replace("\"", "&quot;")
        val inspection = KaaPlayerParser.parse("<astro-island props=\"$props\"></astro-island>")
        assertNotNull(inspection)
        assertEquals(0, inspection?.subtitles?.size)
    }

    @Test fun keepsEnglishSubtitleWhenManifestIsDashNotHls() {
        val html = page("https://bl.krussdomi.com/manifest/x/manifest.mpd")
        val inspection = KaaPlayerParser.inspect(html)
        assertNotNull(inspection.parsed)
        assertEquals("https://bl.krussdomi.com/manifest/x/manifest.mpd",
            inspection.parsed?.url)
        assertEquals("dash", inspection.parsed?.format)
        assertEquals("en", inspection.parsed?.subtitles?.single()?.language)
    }

    @Test fun keepsSubtitleIfManifestPointsToUnrecognizedVideoHost() {
        val html = page("https://cdn.otherhost.example/video/master.m3u8")
        val parsed = KaaPlayerParser.parse(html)
        assertNull(parsed?.url)
        assertEquals("https://subst.krussdomi.com/en.vtt", parsed?.subtitles?.single()?.url)
    }

    @Test fun doesNotReturnPlayerWhenBothManifestAndSubtitlesAreUnsafe() {
        val escaped = """{"manifest":[0,"http://unknown.example/master.m3u8"],"subtitles":[1,[[0,{"language":[0,"en"],"name":[0,"English"],"src":[0,"http://unknown.example/en.vtt"]}]]]}"""
            .replace("\"", "&quot;")
        assertNull(KaaPlayerParser.parse("<astro-island props=\"$escaped\"></astro-island>"))
    }
}
