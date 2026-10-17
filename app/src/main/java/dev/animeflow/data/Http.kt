package dev.animeflow.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** No WebView, cookies, Cloudflare solvers, or DRM circumvention. */
internal object Http {
    private val client = OkHttpClient.Builder()
        .followRedirects(true)
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .callTimeout(18, TimeUnit.SECONDS)
        .build()

    private val probeClient = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .callTimeout(5, TimeUnit.SECONDS)
        .build()

    /**
     * Measure a small HLS manifest request from the phone's own network, and
     * verify that the endpoint responds with an HLS playlist. No segments are downloaded.
     */
    suspend fun hlsManifestLatency(stream: StreamInfo): Long? = withContext(Dispatchers.IO) {
        // Some CDNs reject byte-range requests for manifests. Read the first
        // playlist line of a regular GET, then close immediately (no segments).
        val request = Request.Builder().url(stream.url)
            .header("User-Agent", "Mozilla/5.0 (Android; AnimeFlow)")
            .header("Accept", "application/vnd.apple.mpegurl,application/x-mpegURL,*/*")
            .header("Referer", stream.referer)
            .header("Origin", stream.origin)
            .build()
        val started = System.nanoTime()
        probeClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@withContext null
            val source = response.body?.source() ?: return@withContext null
            if (!source.request(7)) return@withContext null
            val header = source.buffer.clone().readUtf8(
                minOf(source.buffer.size, 16L)
            ).trimStart('\uFEFF')
            val compatible = if (stream.format == "dash")
                header.startsWith("<?xml") || header.startsWith("<MPD")
            else header.startsWith("#EXTM3U")
            if (!compatible) return@withContext null
            (System.nanoTime() - started) / 1_000_000
        }
    }

    suspend fun jsonGet(url: String): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).header("User-Agent", "AnimeFlow/0.1 (Android)")
            .header("Accept", "application/json").build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}: $url")
            JSONObject(response.body?.string() ?: "{}")
        }
    }

    suspend fun textGet(url: String): String = withContext(Dispatchers.IO) {
        // This is an iframe page: the source site is the legitimate HTTP referer.
        // The old request omitted it, which can make the player page unreadable
        // even though the guessed HLS fallback continues to play.
        val req = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36")
            .header("Referer", "https://kaa.lt/")
            .header("Accept", "text/html,application/xhtml+xml")
            .build()
        client.newCall(req).execute().use { response ->
            if (!response.isSuccessful) throw IOException("KAA player HTTP ${response.code}")
            val body = response.body ?: throw IOException("Плеер вернул пустую страницу")
            if (body.contentLength() > 2_000_000L) throw IOException("Страница плеера слишком большая")
            body.string().take(2_000_000)
        }
    }

    suspend fun jsonPost(url: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url).post(body.toString().toRequestBody("application/json".toMediaType()))
            .header("Accept", "application/json").header("User-Agent", "Mozilla/5.0 (Android; AnimeFlow/0.1)")
            .build()
        client.newCall(req).execute().use { response ->
            val responseText = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                // AniList returns useful GraphQL validation errors in the HTTP 400 JSON body.
                val detail = runCatching {
                    val errors = JSONObject(responseText).optJSONArray("errors")
                    if (errors != null && errors.length() > 0) {
                        errors.optJSONObject(0)?.optString("message").orEmpty().take(240)
                    } else ""
                }.getOrDefault("")
                throw IOException("HTTP ${response.code}: $url" +
                    if (detail.isBlank()) "" else " — $detail")
            }
            JSONObject(responseText.ifBlank { "{}" })
        }
    }
}
