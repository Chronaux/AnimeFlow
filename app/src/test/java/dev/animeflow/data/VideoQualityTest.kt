package dev.animeflow.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class VideoQualityTest {
    @Test fun hlsUsesHighestAdvertisedVideoVariantNotIFrameOrSegmentNames() {
        val manifest = """#EXTM3U
#EXT-X-STREAM-INF:BANDWIDTH=400000,RESOLUTION=854x480
low.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=3000000,RESOLUTION=1920x1080
high.m3u8
#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=200000,RESOLUTION=3840x2160,URI="iframes.m3u8"
"""
        assertEquals(1080, VideoQuality.manifestHeight(manifest, "hls"))
        assertNull(VideoQuality.manifestHeight("#EXTM3U\n#EXTINF:4,\n1080p.ts", "hls"))
        assertNull(VideoQuality.manifestHeight("#EXTM3U\n#EXT-X-STREAM-INF:RESOLUTION=854x480", "hls", false))
    }

    @Test fun dashReadsRepresentationHeightNotAdaptationMaximum() {
        val manifest = """<MPD><Period><AdaptationSet maxHeight="2160">
<Representation id="a" height="720"/><Representation id="b" height='1080'/>
</AdaptationSet></Period></MPD>"""
        assertEquals(1080, VideoQuality.manifestHeight(manifest, "dash"))
        assertNull(VideoQuality.manifestHeight("<MPD><AdaptationSet maxHeight='2160'/></MPD>", "dash"))
    }

    @Test fun providerMetadataRequiresExplicitResolution() {
        assertEquals(1080, VideoQuality.providerHeight(JSONObject("""{"quality":"1080p"}""")))
        assertEquals(720, VideoQuality.providerHeight(JSONObject("""{"resolution":"1280x720"}""")))
        assertNull(VideoQuality.providerHeight(JSONObject("""{"quality":"HD"}""")))
    }

    @Test fun mp4VideoTrackHeightAndMissingMoov() {
        fun box(type: String, content: ByteArray): ByteArray =
            ByteBuffer.allocate(content.size + 8).putInt(content.size + 8).put(type.toByteArray()).put(content).array()
        val tkhd = ByteArray(84)
        ByteBuffer.wrap(tkhd).putInt(80, 480 shl 16)
        val hdlr = ByteArray(12)
        "vide".toByteArray().copyInto(hdlr, 8)
        val moov = box("moov", box("trak", box("tkhd", tkhd) + box("mdia", box("hdlr", hdlr))))
        val prefix = box("ftyp", "isom0000".toByteArray())
        assertEquals(480, VideoQuality.mp4Height(prefix + moov))
        assertNull(VideoQuality.mp4Height(prefix))
        assertNull(VideoQuality.mp4Height((prefix + moov).copyOf(prefix.size + 20)))
    }
}
