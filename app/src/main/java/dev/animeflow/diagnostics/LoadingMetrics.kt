package dev.animeflow.diagnostics

import android.os.SystemClock
import android.util.Log
import dev.animeflow.BuildConfig

/** Local debug timings only: no URLs, title names, tokens or remote telemetry. */
class LoadingMetrics(
    private val now: () -> Long = { SystemClock.elapsedRealtime() },
    private val record: (String, Long) -> Unit = { stage, elapsed ->
        if (BuildConfig.DEBUG) Log.d("AnimeFlowTiming", "$stage=${elapsed}ms")
    }
) {
    fun sample(stage: String, elapsed: Long) = record(stage, elapsed)
    fun start(stage: String): () -> Unit {
        val started = now()
        var reported = false
        return {
            if (!reported) {
                reported = true
                record(stage, now() - started)
            }
        }
    }
}
