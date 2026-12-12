package dev.animeflow.data

import java.io.File
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.json.JSONObject

/** Device-local, exponentially weighted samples. No titles, URLs or user identifiers. */
internal class ProviderHealth(private val clock: () -> Long, directory: File?, ids: Set<String>,
    dispatcher: CoroutineDispatcher) {
    private data class Stats(val quality: Double = 0.0, val ready: Double = 0.0,
        val penalty: Double = 0.0, val at: Long = 0)
    private val samples = HashMap<String, Stats>()
    private val writes = Channel<Unit>(Channel.CONFLATED)
    private val file = directory?.resolve("health-v1.json")
    init {
        if (file != null) CoroutineScope(SupervisorJob() + dispatcher).launch {
            runCatching {
                val json = JSONObject(file.readText())
                for (id in ids) {
                    val v = json.optJSONObject(id) ?: continue
                    synchronized(samples) {
                        samples.putIfAbsent(id, Stats(v.getDouble("q"), v.getDouble("r"),
                            v.getDouble("p"), v.getLong("t")))
                    }
                }
            }
            for (event in writes) {
                delay(1500)
                runCatching {
                    val json = JSONObject()
                    synchronized(samples) { samples.toMap() }.forEach { (id, v) ->
                        json.put(id, JSONObject().put("q", v.quality).put("r", v.ready)
                            .put("p", v.penalty).put("t", v.at))
                    }
                    file.parentFile?.mkdirs()
                    File(file.path + ".tmp").apply { writeText(json.toString()); renameTo(file) }
                }
            }
        }
    }

    private fun Stats.penaltyNow() = penalty * (1.0 - (clock() - at) / 900_000.0).coerceIn(0.0, 1.0)
    private fun sample(id: String, change: (Stats) -> Stats) {
        synchronized(samples) {
            val old = samples[id] ?: Stats()
            samples[id] = change(old.copy(penalty = old.penaltyNow(), at = clock()))
        }
        if (file != null) writes.trySend(Unit)
    }
    fun verified(id: String, stream: StreamInfo) = sample(id) {
        val value = VideoQuality.tier(stream.maxVideoHeight) * 2.0 +
            (if (StreamRanking.hasEnglish(stream)) 2.0 else 0.0) - (stream.latencyMs ?: 0).coerceIn(0, 4000) / 2000.0
        it.copy(quality = .75 * it.quality + .25 * value)
    }
    fun played(id: String, ms: Long) = sample(id) {
        it.copy(ready = it.ready * .6 + .4 * (3 - ms.coerceIn(0, 10000) / 2000.0), penalty = it.penalty * .25)
    }
    fun failed(id: String, stall: Boolean = false) = sample(id) {
        it.copy(penalty = (it.penalty + if (stall) 2 else 6).coerceAtMost(18.0))
    }
    fun score(id: String): Double = synchronized(samples) {
        samples[id]?.let { it.quality + it.ready - it.penaltyNow() } ?: 0.0
    }
    fun timeout(id: String, preview: Boolean = false): Long {
        val base = if (id.startsWith("anipm")) 22_000L else 14_000L
        val budget = when {
            score(id) < -3 -> base * 2 / 3
            score(id) > 4 -> base * 5 / 4
            else -> base
        }
        return if (preview) budget * 2 / 3 else budget
    }
}

internal val titleOrder = compareByDescending<ProviderTitle> { VideoQuality.tier(it.maxVideoHeight) }
    .thenByDescending { it.hasEnglishSubs }.thenByDescending { it.reliability }
    .thenBy { it.latencyMs ?: Long.MAX_VALUE }
