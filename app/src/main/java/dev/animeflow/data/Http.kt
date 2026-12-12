package dev.animeflow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException

/** Coroutine cancellation closes both pending requests and an in-flight response body. */
internal suspend fun <T> Call.readCancellable(read: (Response) -> T): T =
    suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWithException(e)
            }
            override fun onResponse(call: Call, response: Response) {
                try {
                    val value = response.use(read)
                    continuation.resumeWith(Result.success(value))
                } catch (e: Exception) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }
            }
        })
    }

internal data class StreamProbe(val latencyMs: Long, val maxVideoHeight: Int?)

internal object Http {
    private val client = OkHttpClient.Builder()
        .apply { if (dev.animeflow.BuildConfig.DEBUG) eventListener(dev.animeflow.diagnostics.DebugStats) }
        .dispatcher(Dispatcher().apply { maxRequests = 32; maxRequestsPerHost = 8 })
        .followSslRedirects(false)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .build()
    val playbackClient: OkHttpClient = client.newBuilder()
        .callTimeout(0, TimeUnit.SECONDS)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).build()
    private val probeClient = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    suspend fun playlist(url: String, stream: StreamInfo): Pair<String, String> {
        require(AnivexaSource.safeHttps(url))
        val request = Request.Builder().url(url).header("Referer", stream.referer).header("Origin", stream.origin)
            .header("User-Agent", "Mozilla/5.0 (Android; AnimeFlow)").build()
        return probeClient.newCall(request).readCancellable { response ->
            val source = response.body?.source() ?: throw IOException()
            if (!response.isSuccessful || source.request(262_145L)) throw IOException()
            response.request.url.toString() to source.readUtf8()
        }
    }

    suspend fun probeLatency(stream: StreamInfo): Long? = probeStream(stream)?.latencyMs

    suspend fun probeStream(stream: StreamInfo): StreamProbe? {
        val request = Request.Builder().url(stream.url)
            .header("User-Agent", "Mozilla/5.0 (Android; AnimeFlow)")
            .header("Referer", stream.referer).header("Origin", stream.origin)
            .apply { if (stream.format == "mp4") header("Range", "bytes=0-65535") }.build()
        val started = System.nanoTime()
        return probeClient.newCall(request).readCancellable { response ->
            if (!response.isSuccessful) return@readCancellable null
            val source = response.body?.source() ?: return@readCancellable null
            if (stream.format == "mp4") {
                if (!source.request(12) || !isMp4Header(source.buffer.clone().readByteArray(12)))
                    return@readCancellable null
            }
            // Inspect up to 64 KiB of a manifest or MP4 prefix, never download video segments.
            val buffer = okio.Buffer()
            val limit = 65_536L
            var complete = false
            while (buffer.size < limit) {
                val read = source.read(buffer, limit - buffer.size)
                if (read == -1L) { complete = true; break }
            }
            val height = if (stream.format == "mp4") VideoQuality.mp4Height(buffer.readByteArray())
                else {
                    val manifest = buffer.readUtf8()
                    if (!ManifestFormat.matches(manifest, stream.format)) return@readCancellable null
                    VideoQuality.manifestHeight(manifest, stream.format, complete)
                }
            StreamProbe((System.nanoTime() - started) / 1_000_000, height ?: stream.maxVideoHeight)
        }
    }

    suspend fun jsonGet(url: String, headers: Map<String, String> = emptyMap()): JSONObject = readJson(
        Request.Builder().url(url).apply { headers.forEach { (name, value) -> header(name, value) } }.build())

    suspend fun textGet(url: String, referer: String = "https://kaa.lt/"): String = client.newCall(Request.Builder().url(url)
        .header("User-Agent", "Mozilla/5.0 (Android; AnimeFlow)")
        .header("Referer", referer).build()).readCancellable { response ->
        if (!response.isSuccessful) throw IOException("Плеер HTTP ${response.code}")
        val source = response.body?.source() ?: throw IOException("Пустая страница плеера")
        source.request(2_000_001)
        if (source.buffer.size > 2_000_000) throw IOException("Страница плеера слишком большая")
        source.readUtf8()
    }

    suspend fun jsonPost(url: String, body: JSONObject): JSONObject = readJson(
        Request.Builder().url(url)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
    )

    private suspend fun readJson(request: Request): JSONObject = withContext(Dispatchers.IO) {
        client.newCall(request.newBuilder().header("Accept", "application/json")
            .header("User-Agent", "AnimeFlow (Android)").build()).readCancellable { response ->
            val source = response.body?.source() ?: throw IOException("Пустой ответ")
            if (source.request(6_291_457L)) throw IOException("Ответ слишком большой")
            val value = source.readUtf8()
            if (!response.isSuccessful) {
                if (response.code == 429) throw IOException("Лимит запросов. Повторите через ${response.header("Retry-After") ?: "60"} с.")
                throw IOException("HTTP ${response.code}")
            }
            JSONObject(value.ifBlank { "{}" })
        }
    }
}

internal fun isMp4Header(bytes: ByteArray): Boolean {
    if (bytes.size < 12 || String(bytes, 4, 4, Charsets.US_ASCII) != "ftyp") return false
    val size = java.nio.ByteBuffer.wrap(bytes).int
    return size >= 16 && String(bytes, 8, 4, Charsets.US_ASCII).trim() in
        setOf("isom", "iso2", "iso4", "iso5", "iso6", "mp41", "mp42", "avc1", "dash", "M4V", "MSNV", "cmfc")
}

internal object ManifestFormat {
    fun matches(prefix: String, format: String): Boolean {
        val text = prefix.trimStart('\uFEFF', ' ', '\r', '\n', '\t')
        return if (format == "dash") Regex("<MPD(?:\\s|>)").containsMatchIn(text)
        else text.startsWith("#EXTM3U")
    }
}
