package dev.animeflow.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.data.*
import dev.animeflow.diagnostics.LoadingMetrics
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

class PlayerViewModel(context: Context, sources: PlaybackSources, private val store: WatchStore,
    private val metrics: LoadingMetrics) : ViewModel() {
    val controller = PlaybackController(viewModelScope, sources, store.autoNext())
    val state = controller.state
    private var firstFrameTiming: (() -> Unit)? = null
    val engine = Media3PlaybackEngine(context, store, viewModelScope, object : PlaybackEvents {
        override fun ready() {
            if (state.value.phase == PlaybackPhase.CONNECTING) {
                controller.ready()
                state.value.request?.anime?.let(store::recordWatch)
            }
        }
        override fun ended() = controller.ended()
        override fun failed(stream: StreamInfo, kind: PlaybackFailureKind) = controller.failure(stream, kind)
        override fun firstFrame() {
            controller.firstFrame()
            firstFrameTiming?.invoke()
            firstFrameTiming = null
        }
        override fun rebuffer(stream: StreamInfo, elapsed: Long) {
            dev.animeflow.diagnostics.DebugStats.rebuffer(elapsed)
            metrics.sample("rebuffer", elapsed)
            if (elapsed >= 1000) sources.report(stream, stall = true)
        }
        override fun progress(position: Long, duration: Long, buffered: Long, speed: Float, playing: Boolean, unmetered: Boolean) =
            controller.progress(position, duration, buffered, speed, playing, unmetered)
    })
    init {
        viewModelScope.launch {
            state.collect { value ->
                val request = value.request
                val stream = value.stream
                if (value.phase == PlaybackPhase.FAILED) { engine.stopFailed() }
                if (request != null && stream != null && value.phase in listOf(PlaybackPhase.CONNECTING, PlaybackPhase.PLAYING))
                    engine.play(request.anime.id, request.episode.number, stream, value.revision)
            }
        }
    }
    private val network = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private var listening = false
    private var current: Network? = null
    private var reconnect: Job? = null
    private val monitor = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                onLost(network)
                return
            }
            viewModelScope.launch {
                if (!listening || current == network) return@launch
                current = network
                reconnect?.cancel()
                reconnect = viewModelScope.launch {
                    kotlinx.coroutines.delay(750)
                    if (listening && network == current) controller.networkRestored()
                }
            }
        }
        override fun onLost(network: Network) {
            viewModelScope.launch { if (network == current) { current = null; reconnect?.cancel() } }
        }
    }
    private fun listen() {
        if (listening || network == null) return
        runCatching {
            current = network.activeNetwork
            network.registerDefaultNetworkCallback(monitor)
            listening = true
        }
    }
    private fun stopListening() {
        if (listening) runCatching { network?.unregisterNetworkCallback(monitor) }
        reconnect?.cancel()
        listening = false
        current = null
    }
    fun open(request: PlaybackRequest) {
        listen()
        if (state.value.request != request) {
            engine.clear()
            firstFrameTiming = metrics.start(if (state.value.request?.anime?.id == request.anime.id)
                "episode_to_first_frame" else "play_to_first_frame")
        }
        controller.open(request)
    }
    fun retry() {
        engine.save()
        firstFrameTiming = metrics.start("retry_to_first_frame")
        controller.retry()
    }
    fun autoNext(enabled: Boolean) { store.setAutoNext(enabled); controller.setAutoNext(enabled) }
    fun onStop() { engine.onStop(); controller.onStop() }
    fun onStart() { engine.onStart(); controller.onStart() }
    fun leave() { stopListening(); engine.clear(); controller.close(); firstFrameTiming = null }
    override fun onCleared() { stopListening(); controller.close(); engine.close() }
}
