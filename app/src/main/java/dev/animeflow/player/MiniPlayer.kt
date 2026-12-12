package dev.animeflow.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import dev.animeflow.data.Episode
import dev.animeflow.data.consecutive
import dev.animeflow.ui.*
import kotlinx.coroutines.delay

@Composable
internal fun MiniPlayer(modifier: Modifier, model: PlayerViewModel, state: PlaybackState,
    title: String, episode: Int, expand: () -> Unit, close: () -> Unit, next: (Episode) -> Unit) {
    val player by model.engine.player.collectAsStateWithLifecycle()
    val exo = player
    var playing by remember(exo) { mutableStateOf(exo?.playWhenReady == true) }
    var progress by remember(exo) { mutableFloatStateOf(0f) }
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playing = playWhenReady }
        }
        exo?.addListener(listener)
        onDispose { exo?.removeListener(listener) }
    }
    LaunchedEffect(exo, playing) {
        if (exo != null) do {
            progress = if (exo.duration > 0) (exo.currentPosition.toFloat() / exo.duration).coerceIn(0f, 1f) else 0f
            delay(500)
        } while (playing)
    }
    val failed = state.phase == PlaybackPhase.FAILED
    val following = state.episodes.consecutive(episode)
    Surface(modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp).height(70.dp),
        shape = RadiusMedium, color = SurfaceOne, border = BorderStroke(1.dp, Hairline), shadowElevation = 6.dp) {
        Box {
            Row(Modifier.fillMaxSize().clickable(onClickLabel = "Развернуть плеер", onClick = expand)
                .padding(start = 6.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(100.dp).aspectRatio(16f / 9f).clip(RadiusSmall)
                    .background(Color.Black), contentAlignment = Alignment.Center) {
                    if (exo != null && !failed && state.stream != null) {
                        AndroidView(factory = { PlayerView(it).apply {
                            useController = false
                            subtitleView?.applyAnimeSubtitleStyle()
                        } },
                            modifier = Modifier.fillMaxSize(), onRelease = { it.player = null },
                            update = { it.player = exo; it.keepScreenOn = playing })
                    } else if (failed) Icon(Icons.Default.ErrorOutline, null, tint = Warning)
                    else CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                }
                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                    Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(when {
                        failed -> "Ошибка загрузки"
                        state.nextCountdown != null -> "Далее через ${state.nextCountdown} с"
                        else -> "Серия $episode"
                    }, color = if (failed) Warning else Muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                when {
                    failed -> IconButton(onClick = model::retry) { Icon(Icons.Default.Refresh, "Повторить") }
                    state.ended && following != null -> IconButton(onClick = { next(following) }) {
                        Icon(Icons.Default.SkipNext, "Следующая серия", tint = Accent)
                    }
                    else -> IconButton(enabled = exo != null, onClick = {
                        if (state.ended) { model.controller.replay(); exo?.seekTo(0); exo?.play() }
                        else if (playing) exo?.pause() else exo?.play()
                    }) {
                        Icon(if (state.ended) Icons.Default.Replay else if (playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                            if (state.ended) "Сначала" else if (playing) "Пауза" else "Воспроизвести", tint = if (exo != null) Accent else Muted)
                    }
                }
                IconButton(onClick = close) { Icon(Icons.Default.Close, "Закрыть плеер") }
            }
            FlowProgress(progress, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp))
        }
    }
}
