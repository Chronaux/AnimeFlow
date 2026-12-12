package dev.animeflow.data

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Unknown is deliberately distinct from a confirmed sub-1080p stream. */
internal object VideoQuality {
    fun tier(height: Int?): Int = when {
        height == null || height <= 0 -> 1
        height >= 1080 -> 2
        else -> 0
    }

    private fun valid(height: Int?) = height?.takeIf { it in 1..8640 }

    fun providerHeight(item: JSONObject): Int? =
        valid(item.optInt("height")) ?: listOf("quality", "resolution").firstNotNullOfOrNull { key ->
            val label = item.optString(key).trim()
            valid(label.toIntOrNull() ?: Regex("""(?i)^(\d{3,4})p$""").matchEntire(label)?.groupValues?.get(1)?.toIntOrNull()
                ?: Regex("""(?i)^\d{3,5}x(\d{3,4})$""").matchEntire(label)?.groupValues?.get(1)?.toIntOrNull())
        }

    fun manifestHeight(text: String, format: String, complete: Boolean = true): Int? {
        val heights = if (format == "dash") {
            Regex("""<(?:\w+:)?Representation\b[^>]*>""").findAll(text).mapNotNull { tag ->
                Regex("""\sheight\s*=\s*["'](\d+)["']""").find(tag.value)?.groupValues?.get(1)?.toIntOrNull()
            }
        } else {
            text.lineSequence().filter { it.startsWith("#EXT-X-STREAM-INF:") }.mapNotNull { line ->
                Regex("""(?:[:,])\s*RESOLUTION=\d+x(\d+)(?:,|$)""", RegexOption.IGNORE_CASE)
                    .find(line.trim())?.groupValues?.get(1)?.toIntOrNull()
            }
        }
        val highest = heights.mapNotNull(::valid).maxOrNull()
        // A truncated master can prove HD exists, but cannot prove it lacks HD.
        return highest?.takeIf { complete || it >= 1080 }
    }

    /** Inspect only complete ISO BMFF boxes in a bounded prefix. No video decoding. */
    fun mp4Height(bytes: ByteArray): Int? {
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        data class Box(val type: String, val body: Int, val end: Int)
        fun boxes(start: Int, end: Int): List<Box> {
            val result = mutableListOf<Box>()
            var pos = start
            while (pos <= end - 8) {
                val size32 = data.getInt(pos).toLong() and 0xffffffffL
                val type = String(bytes, pos + 4, 4, Charsets.US_ASCII)
                val header = if (size32 == 1L) 16 else 8
                if (pos > end - header) break
                val size = when (size32) {
                    0L -> (end - pos).toLong()
                    1L -> data.getLong(pos + 8)
                    else -> size32
                }
                if (size < header || size > (end - pos).toLong()) break
                val next = pos + size.toInt()
                result.add(Box(type, pos + header, next))
                pos = next
            }
            return result
        }
        val moov = boxes(0, bytes.size).firstOrNull { it.type == "moov" } ?: return null
        return boxes(moov.body, moov.end).filter { it.type == "trak" }.mapNotNull { track ->
            val children = boxes(track.body, track.end)
            val mdia = children.firstOrNull { it.type == "mdia" } ?: return@mapNotNull null
            val hdlr = boxes(mdia.body, mdia.end).firstOrNull { it.type == "hdlr" } ?: return@mapNotNull null
            if (hdlr.end - hdlr.body < 12 || String(bytes, hdlr.body + 8, 4, Charsets.US_ASCII) != "vide") return@mapNotNull null
            val tkhd = children.firstOrNull { it.type == "tkhd" } ?: return@mapNotNull null
            if (tkhd.end - tkhd.body < 84) return@mapNotNull null
            valid(data.getInt(tkhd.end - 4).ushr(16))
        }.maxOrNull()
    }
}
