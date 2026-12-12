package dev.animeflow.player

import android.content.Context
import android.net.Uri
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.*
import androidx.media3.datasource.cache.*
import androidx.media3.datasource.okhttp.OkHttpDataSource
import dev.animeflow.data.*
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.*
import okio.ByteString.Companion.toByteString

/** One process-owned cache. Bypass manifests, encryption keys, captions and unknown formats. */
internal object SegmentCache {
    @Volatile private var cache: SimpleCache? = null
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    fun initialize(context: Context) {
        io.launch {
            runCatching {
                val dir = context.cacheDir.resolve("vod-segments-v1")
                cache = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(192L * 1024 * 1024),
                    StandaloneDatabaseProvider(context.applicationContext))
            }
        }
    }
    suspend fun clear() = withContext(Dispatchers.IO) {
        val current = cache ?: return@withContext
        current.keys.toList().forEach { current.removeResource(it) }
    }
    fun factory(stream: StreamInfo): DataSource.Factory {
        val raw = OkHttpDataSource.Factory(Http.playbackClient)
            .setUserAgent("Mozilla/5.0 (Android; AnimeFlow)")
            .setDefaultRequestProperties(mapOf("Referer" to stream.referer, "Origin" to stream.origin))
        val disk = cache ?: return raw
        // CacheDataSource normally persists a redirected URI. Segment URLs are opaque and
        // never used to resolve children, so retain the original URI at this boundary.
        val segments = CacheDataSource.Factory().setCache(disk)
            .setUpstreamDataSourceFactory {
                val input = raw.createDataSource()
                object : DataSource by input {
                    private var original: Uri? = null
                    override fun open(dataSpec: DataSpec): Long {
                        original = dataSpec.uri
                        return input.open(dataSpec)
                    }
                    override fun getUri(): Uri? = original
                }
            }.setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .setCacheKeyFactory { spec ->
                val key = listOf(stream.referer, stream.origin, spec.uri.toString()).joinToString("\n")
                MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).toByteString().hex()
            }
        return DataSource.Factory {
            object : DataSource {
                private val listeners = mutableListOf<TransferListener>()
                private var active: DataSource? = null
                override fun addTransferListener(listener: TransferListener) {
                    listeners.add(listener)
                    active?.addTransferListener(listener)
                }
                override fun open(dataSpec: DataSpec): Long {
                    val path = dataSpec.uri.lastPathSegment.orEmpty().lowercase()
                    val useDisk = path.endsWith(".ts") || path.endsWith(".m4s") || path.endsWith(".mp4")
                    val input = if (useDisk) segments.createDataSource() else raw.createDataSource()
                    active = input
                    listeners.forEach(input::addTransferListener)
                    return input.open(dataSpec)
                }
                override fun getUri() = active?.uri
                override fun getResponseHeaders() = active?.responseHeaders.orEmpty()
                override fun read(buffer: ByteArray, offset: Int, length: Int) = checkNotNull(active).read(buffer, offset, length)
                override fun close() { try { active?.close() } finally { active = null } }
            }
        }
    }

    /** At most 768 KiB. No guessing paths, no live, byte-range, encrypted or DRM playlists. */
    suspend fun warm(stream: StreamInfo) = withContext(Dispatchers.IO) {
        if (cache == null || stream.format !in setOf("mp4", "hls")) return@withContext
        var url = stream.url
        if (stream.format == "hls") {
            var (base, playlist) = Http.playlist(url, stream)
            val variant = firstVariant(playlist)
            if (variant != null) {
                val child = Http.playlist(URI(base).resolve(variant).toString(), stream)
                base = child.first
                playlist = child.second
            }
            if (!playlist.startsWith("#EXTM3U") || "#EXT-X-ENDLIST" !in playlist ||
                "#EXT-X-KEY" in playlist || "#EXT-X-BYTERANGE" in playlist) return@withContext
            val segment = playlist.lineSequence().map { it.trim() }
                .firstOrNull { it.isNotEmpty() && !it.startsWith('#') } ?: return@withContext
            url = URI(base).resolve(segment).toString()
        }
        if (!AnivexaSource.safeHttps(url) || URI(url).path.substringAfterLast('.').lowercase() !in setOf("mp4", "ts", "m4s"))
            return@withContext
        val input = factory(stream).createDataSource()
        val buffer = ByteArray(32 * 1024)
        try {
            ensureActive()
            input.open(DataSpec.Builder().setUri(url).setLength(768L * 1024).build())
            var remaining = 768 * 1024
            while (remaining > 0) {
                ensureActive()
                val count = input.read(buffer, 0, minOf(remaining, buffer.size))
                if (count < 1) break
                remaining -= count
            }
        } finally { input.close() }
    }

    internal fun firstVariant(playlist: String): String? {
        val lines = playlist.lines().map { it.trim() }
        return lines.zipWithNext().filter { (line, uri) ->
            line.startsWith("#EXT-X-STREAM-INF:") && uri.isNotEmpty() && !uri.startsWith('#')
        }.maxByOrNull { (line, _) ->
            Regex("""RESOLUTION=\d+x(\d+)""").find(line)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        }?.second
    }
}
