package dev.animeflow.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.data.*
import dev.animeflow.diagnostics.LoadingMetrics
import kotlinx.coroutines.launch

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
        override fun firstFrame() { firstFrameTiming?.invoke(); firstFrameTiming = null }
    })
    init {
        viewModelScope.launch {
            state.collect { value ->
                val request = value.request
                val stream = value.stream
                if (request != null && stream != null && value.phase in listOf(PlaybackPhase.CONNECTING, PlaybackPhase.PLAYING))
                    engine.play(request.anime.id, request.episode.number, stream, value.revision)
            }
        }
    }
    fun open(request: PlaybackRequest) {
        if (state.value.request != request) {
            engine.clear()
            firstFrameTiming = metrics.start("play_to_first_frame")
        }
        controller.open(request)
    }
    fun retry() { engine.save(); controller.retry() }
    fun autoNext(enabled: Boolean) { store.setAutoNext(enabled); controller.setAutoNext(enabled) }
    fun onStop() { engine.onStop(); controller.onStop() }
    fun onStart() { engine.onStart(); controller.onStart() }
    fun leave() { engine.clear(); controller.close(); firstFrameTiming = null }
    override fun onCleared() { controller.close(); engine.close() }
}
