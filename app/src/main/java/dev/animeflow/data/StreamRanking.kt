package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope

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
        streams.distinctBy { it.url }.sortedWith(
            compareByDescending<StreamInfo> { it.latencyMs != null }
                .thenByDescending(::hasEnglish)
                .thenBy { it.latencyMs ?: Long.MAX_VALUE }
        )

    fun verified(streams: List<StreamInfo>): List<StreamInfo> =
        rank(streams.filter { it.latencyMs != null })

    suspend fun probeAndRank(streams: List<StreamInfo>): List<StreamInfo> = supervisorScope {
        val measured = streams.distinctBy { it.url }.take(12).map { candidate ->
            async {
                try {
                    candidate.copy(latencyMs = Http.hlsManifestLatency(candidate))
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    candidate
                }
            }
        }.awaitAll()
        // A failed probe is not evidence that the video can be played.
        verified(measured)
    }
}
