package dev.animeflow.diagnostics

import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import dev.animeflow.BuildConfig
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.EventListener

/** Debug builds only. Aggregate process counters contain no HTTP parameters or content. */
internal object DebugStats : EventListener() {
    private val requests = AtomicLong()
    private val received = AtomicLong()
    private val hits = AtomicLong()
    private val misses = AtomicLong()
    private val buffers = AtomicLong()
    private val waitingMs = AtomicLong()
    override fun callStart(call: Call) { requests.incrementAndGet() }
    override fun responseBodyEnd(call: Call, byteCount: Long) { received.addAndGet(byteCount.coerceAtLeast(0)) }
    fun cache(hit: Boolean) { if (BuildConfig.DEBUG) (if (hit) hits else misses).incrementAndGet() }
    fun rebuffer(ms: Long) {
        if (BuildConfig.DEBUG) { buffers.incrementAndGet(); waitingMs.addAndGet(ms.coerceAtLeast(0)) }
    }
    fun summary(): String {
        val runtime = Runtime.getRuntime()
        return "requests=$requests bytes=$received hits=$hits misses=$misses buffers=$buffers buffering_ms=$waitingMs " +
            "used_java_bytes=${runtime.totalMemory() - runtime.freeMemory()}"
    }

    fun attach(window: Window): () -> Unit {
        if (!BuildConfig.DEBUG) return {}
        val worker = HandlerThread("AnimeFlowFrames").apply { start() }
        val frames = AtomicLong()
        val late = AtomicLong()
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
            val duration = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
            val deadline = if (android.os.Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE)
                else 16_666_667L
            frames.incrementAndGet()
            if (deadline > 0 && duration > deadline) late.incrementAndGet()
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
        return {
            window.removeOnFrameMetricsAvailableListener(listener)
            worker.quitSafely()
            Log.d("AnimeFlowTiming", "frames=$frames late_frames=$late " + summary())
        }
    }
}
