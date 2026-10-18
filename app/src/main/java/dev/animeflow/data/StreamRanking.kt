package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Rank by real HLS manifest time-to-first-response, not ICMP or API latency.
 * A usable English soft-sub stream is preferred over a subtitle-less one.
 * Unknown latency does not masquerade as a fast server.
 */
internal object StreamRanking {
    fun hasEnglish(stream: StreamInfo): Boolean = stream.subtitles.any {
        it.language.equals("en", true) || it.language.equals("eng", true) ||
            it.language.startsWith("en-", true) || it.label.contains("english", true)
    }

    fun rank(streams: List<StreamInfo>): List<StreamInfo> =
        streams.groupBy { "${it.format}|${it.url}|${it.referer}|${it.origin}" }.values.map { variants ->
            val preferred = variants.sortedWith(compareByDescending<StreamInfo>(::hasEnglish)
                .thenBy { it.hardSub }.thenByDescending { it.latencyMs != null }
                .thenByDescending { it.subtitles.size }).first()
            preferred.copy(subtitles = variants.flatMap { it.subtitles }.distinctBy { it.url },
                hardSub = variants.all { it.hardSub })
        }.sortedWith(
            // A responsive manifest always outranks a subtitle-rich but unreachable link.
            compareByDescending<StreamInfo> { it.latencyMs != null }
                .thenByDescending(::hasEnglish)
                .thenBy { it.hardSub }
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
        )

    fun verified(streams: List<StreamInfo>): List<StreamInfo> =
        rank(streams.filter { it.latencyMs != null })

    private data class Probe(val latency: Long?, val expiresAt: Long)
    private val cache = ConcurrentHashMap<String, Probe>()

    private val permits = Semaphore(6)
    private val locks = Array(64) { Mutex() }
    private fun key(candidate: StreamInfo) = "${candidate.format}|${candidate.url}|${candidate.referer}|${candidate.origin}"
    fun invalidate() { cache.clear() }
    fun invalidate(stream: StreamInfo) { cache.remove(key(stream)) }

    suspend fun probeAndRank(
        streams: List<StreamInfo>,
        measure: suspend (StreamInfo) -> Long? = { Http.hlsManifestLatency(it) },
        onVerified: (StreamInfo) -> Unit = {}
    ): List<StreamInfo> = supervisorScope {
        val measured = rank(streams).take(16).map { candidate -> async {
            val key = key(candidate)
            // Waiting for an identical in-flight probe does not occupy a network permit.
            val latency = locks[(key.hashCode() and Int.MAX_VALUE) % locks.size].withLock {
                val now = System.currentTimeMillis()
                val cached = cache[key]?.takeIf { it.expiresAt > now }
                when {
                    candidate.latencyMs != null -> candidate.latencyMs
                    cached != null -> cached.latency
                    else -> permits.withPermit {
                        val responseTime = try { withTimeoutOrNull(4000) { measure(candidate) } }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { null }
                        if (cache.size > 256) {
                            cache.entries.removeAll { it.value.expiresAt < now }
                            if (cache.size > 256) cache.clear()
                        }
                        cache[key] = Probe(responseTime,
                            System.currentTimeMillis() + if (responseTime != null) 90_000 else 15_000)
                        responseTime
                    }
                }
            }
            candidate.copy(latencyMs = latency).also { if (latency != null) onVerified(it) }
        } }.awaitAll()
        verified(measured)
    }
}
