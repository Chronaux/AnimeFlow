package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Rank by real HLS manifest time-to-first-response, not ICMP or API latency.
 * Prefer verified Full HD or higher; within a quality tier prefer English soft-subs.
 * Unknown latency does not masquerade as a fast server.
 */
internal object StreamRanking {
    fun hasEnglish(stream: StreamInfo): Boolean = stream.subtitles.any {
        it.language.equals("en", true) || it.language.equals("eng", true) ||
            it.language.startsWith("en-", true) || it.label.contains("english", true)
    }

    fun rank(streams: List<StreamInfo>, score: (StreamInfo) -> Double = { 0.0 }): List<StreamInfo> =
        streams.groupBy { it.key }.values.map { variants ->
            val preferred = variants.sortedWith(compareByDescending<StreamInfo>(::hasEnglish)
                .thenBy { it.hardSub }.thenByDescending { it.latencyMs != null }
                .thenByDescending { it.subtitles.size }).first()
            val measured = variants.filter { it.latencyMs != null }.ifEmpty { variants }
            preferred.copy(subtitles = variants.flatMap { it.subtitles }.distinctBy { it.url },
                latencyMs = measured.mapNotNull { it.latencyMs }.minOrNull(),
                maxVideoHeight = measured.mapNotNull { it.maxVideoHeight }.maxOrNull(),
                hardSub = variants.all { it.hardSub })
        }.sortedWith(
            // A responsive manifest always outranks a subtitle-rich but unreachable link.
            compareByDescending<StreamInfo> { it.latencyMs != null }
                .thenByDescending { VideoQuality.tier(it.maxVideoHeight) }
                .thenByDescending(::hasEnglish)
                .thenBy { it.hardSub }
                .thenByDescending(score)
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
        )

    fun verified(streams: List<StreamInfo>): List<StreamInfo> =
        rank(streams.filter { it.latencyMs != null })

    private data class Probe(val result: StreamProbe?, val expiresAt: Long)
    private val cache = BoundedCache<String, Probe>(256)

    private val permits = Semaphore(6)
    private val locks = KeyedMutex<String>()
    private fun key(candidate: StreamInfo) = "${candidate.format}|${candidate.url}|${candidate.referer}|${candidate.origin}"
    fun invalidate() { cache.clear() }
    fun invalidate(stream: StreamInfo) { cache.remove(key(stream)) }

    suspend fun probeAndRank(
        streams: List<StreamInfo>,
        measure: (suspend (StreamInfo) -> Long?)? = null,
        onVerified: (StreamInfo) -> Unit = {}
    ): List<StreamInfo> = supervisorScope {
        val measured = rank(streams).filter { it.validUntil(System.currentTimeMillis()) > System.currentTimeMillis() }.take(16).map { candidate -> async {
            val key = key(candidate)
            // Waiting for an identical in-flight probe does not occupy a network permit.
            val probe = locks.withLock(key) {
                val now = System.currentTimeMillis()
                val cached = cache[key]?.takeIf { it.expiresAt > now }
                dev.animeflow.diagnostics.DebugStats.cache(cached != null || candidate.latencyMs != null)
                when {
                    candidate.latencyMs != null -> StreamProbe(candidate.latencyMs, candidate.maxVideoHeight)
                    cached != null -> cached.result
                    else -> permits.withPermit {
                        val response = try { withTimeoutOrNull(4000) {
                            if (measure == null) Http.probeStream(candidate)
                            else measure(candidate)?.let { StreamProbe(it, candidate.maxVideoHeight) }
                        } }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { null }
                        cache[key] = Probe(response,
                            if (response != null) candidate.validUntil(now) else now + 15_000)
                        response
                    }
                }
            }
            candidate.copy(latencyMs = probe?.latencyMs, maxVideoHeight = probe?.maxVideoHeight ?: candidate.maxVideoHeight)
                .also { if (probe != null) onVerified(it) }
        } }.awaitAll()
        verified(measured)
    }
}
