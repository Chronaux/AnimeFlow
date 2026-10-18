package dev.animeflow.player

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.ui.*
import java.util.Locale

internal data class PlayerChromeState(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val ended: Boolean = false,
    val canSeek: Boolean = false
)

internal fun playbackTime(milliseconds: Long): String {
    val total = milliseconds.coerceAtLeast(0) / 1000
    return if (total >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    else String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}

internal fun seekPosition(fraction: Float, durationMs: Long): Long =
    if (!fraction.isFinite() || durationMs <= 0) 0
    else (fraction.coerceIn(0f, 1f).toDouble() * durationMs).toLong().coerceIn(0, durationMs)

@Composable
internal fun PlayerLoadingIndicator(label: String, modifier: Modifier = Modifier) {
    Surface(modifier, color = SurfaceOne.copy(alpha = .95f), shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, SurfaceTwo)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(19.dp), color = Accent, trackColor = SurfaceTwo, strokeWidth = 2.dp)
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun PlayerIconButton(icon: ImageVector, description: String, onClick: () -> Unit,
    enabled: Boolean = true, modifier: Modifier = Modifier) {
    IconButton(onClick, enabled = enabled,
        modifier = modifier.size(48.dp).background(SurfaceOne.copy(alpha = .9f), RoundedCornerShape(16.dp))) {
        Icon(icon, description, modifier = Modifier.size(22.dp), tint = if (enabled) Accent else Muted.copy(alpha = .45f))
    }
}

/** Compose controls share the app's palette; Media3 renders video and captions only. */
@Composable
internal fun PlayerChrome(
    state: PlayerChromeState,
    episodeNumber: Int,
    fullscreen: Boolean,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onSkip: (Long) -> Unit,
    onToggleFullscreen: () -> Unit,
    onInteraction: () -> Unit,
    onScrubbing: (Boolean) -> Unit,
    settings: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    var scrubFraction by remember(state.durationMs) { mutableStateOf<Float?>(null) }
    val position = scrubFraction?.let { seekPosition(it, state.durationMs) } ?: state.positionMs
    val fraction = scrubFraction ?: if (state.durationMs > 0)
        (state.positionMs.toDouble() / state.durationMs).toFloat().coerceIn(0f, 1f) else 0f
    val seekEnabled = state.canSeek && state.durationMs > 0
    Box(modifier.background(Brush.verticalGradient(listOf(PageBg.copy(alpha = .78f),
        Color.Transparent, PageBg.copy(alpha = .92f))))) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.buffering) CircularProgressIndicator(Modifier.size(15.dp), color = Accent,
                    trackColor = SurfaceTwo, strokeWidth = 2.dp)
                Text(if (state.buffering) "Буферизация…" else "Серия $episodeNumber",
                    color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            settings()
            PlayerIconButton(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                if (fullscreen) "Выйти из полного экрана" else "Во весь экран",
                onClick = { onInteraction(); onToggleFullscreen() })
        }
        Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 28.dp else 20.dp)) {
            PlayerIconButton(Icons.Default.Replay10, "Назад на 10 секунд",
                onClick = { onInteraction(); onSkip(-10_000) }, enabled = seekEnabled)
            IconButton(onClick = { onInteraction(); onPlayPause() },
                modifier = Modifier.size(if (fullscreen) 68.dp else 56.dp)
                    .background(Accent, RoundedCornerShape(if (fullscreen) 24.dp else 20.dp))) {
                Icon(if (state.ended) Icons.Default.Replay else if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (state.ended) "Смотреть сначала" else if (state.playing) "Пауза" else "Воспроизвести",
                    tint = PageBg, modifier = Modifier.size(if (fullscreen) 34.dp else 29.dp))
            }
            PlayerIconButton(Icons.Default.Forward10, "Вперёд на 10 секунд",
                onClick = { onInteraction(); onSkip(10_000) }, enabled = seekEnabled)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(playbackTime(position), fontFamily = FontFamily.Monospace, color = Accent,
                    fontWeight = FontWeight.Medium, fontSize = 11.sp)
                Text(if (state.durationMs > 0) playbackTime(state.durationMs) else "--:--",
                    fontFamily = FontFamily.Monospace, color = Muted, fontSize = 11.sp)
            }
            Slider(value = fraction, enabled = seekEnabled,
                onValueChange = { scrubFraction = it; onScrubbing(true); onInteraction() },
                onValueChangeFinished = {
                    scrubFraction?.let { onSeek(seekPosition(it, state.durationMs)) }
                    scrubFraction = null; onScrubbing(false); onInteraction()
                },
                modifier = Modifier.fillMaxWidth().height(32.dp),
                colors = SliderDefaults.colors(thumbColor = Accent, activeTrackColor = Accent,
                    inactiveTrackColor = SurfaceTwo, disabledThumbColor = Muted,
                    disabledActiveTrackColor = SurfaceTwo, disabledInactiveTrackColor = SurfaceTwo))
        }
    }
}
