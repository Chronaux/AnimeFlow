package dev.animeflow.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.draw.scale
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.animeflow.ui.*
import java.util.Locale
import kotlinx.coroutines.delay

internal data class PlayerChromeState(
    val positionMs: Long = 0, val durationMs: Long = 0, val playing: Boolean = false,
    val buffering: Boolean = false, val ended: Boolean = false, val canSeek: Boolean = false,
    val bufferedPositionMs: Long = 0
)

internal fun playbackTime(milliseconds: Long): String {
    val total = milliseconds.coerceAtLeast(0) / 1000
    return if (total >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", total / 3600, total / 60 % 60, total % 60)
    else String.format(Locale.ROOT, "%02d:%02d", total / 60, total % 60)
}

internal fun seekPosition(fraction: Float, durationMs: Long): Long =
    if (!fraction.isFinite() || durationMs <= 0) 0
    else (fraction.coerceIn(0f, 1f).toDouble() * durationMs).toLong().coerceIn(0, durationMs)

internal fun seekFraction(x: Float, width: Float, inset: Float): Float =
    if (!x.isFinite() || width <= 2 * inset) 0f else ((x - inset) / (width - 2 * inset)).coerceIn(0f, 1f)

@Composable
internal fun PlayerLoadingIndicator(label: String, modifier: Modifier = Modifier) {
    Row(modifier.background(OnVideo, RadiusMedium)
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CircularProgressIndicator(Modifier.size(20.dp), color = Accent, trackColor = Color.White.copy(alpha = .2f), strokeWidth = 2.dp)
        Text(label, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun PlayerIconButton(icon: ImageVector, description: String, onClick: () -> Unit,
    enabled: Boolean = true, modifier: Modifier = Modifier) {
    IconButton(onClick, enabled = enabled,
        modifier = modifier.size(48.dp).background(PageBg.copy(alpha = .54f), CircleShape)) {
        Icon(icon, description, Modifier.size(24.dp), tint = if (enabled) Color.White else Color.White.copy(alpha = .3f))
    }
}

/** Transparent transport controls; video remains the visual focus. */
@Composable
internal fun PlayerChrome(
    state: PlayerChromeState, episodeNumber: Int, fullscreen: Boolean,
    onPlayPause: () -> Unit, onSeek: (Long) -> Unit, onSkip: (Long) -> Unit,
    onToggleFullscreen: () -> Unit, onInteraction: () -> Unit, onScrubbing: (Boolean) -> Unit,
    settings: @Composable () -> Unit, modifier: Modifier = Modifier,
    title: String = "", onBack: (() -> Unit)? = null,
    onPreviousEpisode: (() -> Unit)? = null, onNextEpisode: (() -> Unit)? = null,
    onMinimize: (() -> Unit)? = null, onEpisodes: (() -> Unit)? = null,
    autoNext: Boolean = true, onAutoNextChange: ((Boolean) -> Unit)? = null,
    captions: Boolean = false, onCaptions: (() -> Unit)? = null,
    serverCount: Int = 0, onServers: (() -> Unit)? = null
) {
    var scrubFraction by remember(state.durationMs) { mutableStateOf<Float?>(null) }
    val position = scrubFraction?.let { seekPosition(it, state.durationMs) } ?: state.positionMs
    val fraction = scrubFraction ?: if (state.durationMs > 0)
        (state.positionMs.toDouble() / state.durationMs).toFloat().coerceIn(0f, 1f) else 0f
    val buffered = if (state.durationMs > 0)
        (state.bufferedPositionMs.toDouble() / state.durationMs).toFloat().coerceIn(0f, 1f) else 0f
    val seekEnabled = state.canSeek && state.durationMs > 0
    val episodeNavigation = onPreviousEpisode != null || onNextEpisode != null
    val latestSeek by rememberUpdatedState(onSeek)
    val latestInteraction by rememberUpdatedState(onInteraction)
    val latestScrubbing by rememberUpdatedState(onScrubbing)
    Box(modifier.displayCutoutPadding().background(Brush.verticalGradient(
        0f to Color.Black.copy(.76f), .22f to Color.Black.copy(.58f), .5f to Color.Black.copy(.08f),
        .78f to Color.Black.copy(.58f), 1f to Color.Black.copy(.82f)))) {
        Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            if (!fullscreen && onMinimize != null)
                PlayerIconButton(Icons.Default.KeyboardArrowDown, "Свернуть плеер", onMinimize)
            else onBack?.let { PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", it) }
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(if (title.isBlank()) "Серия $episodeNumber" else title, color = Color.White,
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (title.isNotBlank()) Text("Серия $episodeNumber", color = Accent, fontSize = 11.sp)
            }
            Row(Modifier.background(OnVideo, CircleShape),
                verticalAlignment = Alignment.CenterVertically) {
                if (onAutoNextChange != null) Switch(checked = autoNext,
                    onCheckedChange = { onInteraction(); onAutoNextChange(it) },
                    modifier = Modifier.scale(.76f).semantics { contentDescription = "Автопереход" },
                    thumbContent = { Icon(if (autoNext) Icons.Default.PlayArrow else Icons.Default.Pause,
                        null, Modifier.size(14.dp)) },
                    colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = PageBg,
                        checkedIconColor = Accent, uncheckedTrackColor = SurfaceTwo))
                if (onCaptions != null) IconButton(onClick = { onInteraction(); onCaptions() }) {
                    Icon(Icons.Default.ClosedCaption, "Субтитры", tint = if (captions) Accent else Muted)
                }
                settings()
            }
        }
        if (scrubFraction != null) {
            Text(playbackTime(position), color = Color.White, fontWeight = FontWeight.Bold,
                modifier = Modifier.align(Alignment.Center).background(OnVideo, CircleShape)
                    .padding(horizontal = 24.dp, vertical = 12.dp))
        } else Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (fullscreen) 48.dp else 32.dp)) {
            PlayerIconButton(if (episodeNavigation) Icons.Default.SkipPrevious else Icons.Default.Replay10,
                if (episodeNavigation) "Предыдущая серия в плеере" else "Назад на 10 секунд",
                { onInteraction(); if (episodeNavigation) onPreviousEpisode?.invoke() else onSkip(-10_000) },
                if (episodeNavigation) onPreviousEpisode != null else seekEnabled)
            IconButton(onClick = { onInteraction(); onPlayPause() },
                modifier = Modifier.size(if (fullscreen) 72.dp else 60.dp)
                    .background(if (state.buffering || state.playing) OnVideo else Accent, CircleShape)) {
                if (state.buffering) CircularProgressIndicator(Modifier.size(34.dp), color = Accent,
                    trackColor = Color.White.copy(alpha = .2f), strokeWidth = 3.dp)
                else Icon(if (state.ended) Icons.Default.Replay else if (state.playing) Icons.Default.Pause else Icons.Default.PlayArrow,
                    if (state.ended) "Смотреть сначала" else if (state.playing) "Пауза" else "Воспроизвести",
                    tint = if (state.playing) Color.White else PageBg, modifier = Modifier.size(if (fullscreen) 42.dp else 36.dp))
            }
            PlayerIconButton(if (episodeNavigation) Icons.Default.SkipNext else Icons.Default.Forward10,
                if (episodeNavigation) "Следующая серия в плеере" else "Вперёд на 10 секунд",
                { onInteraction(); if (episodeNavigation) onNextEpisode?.invoke() else onSkip(10_000) },
                if (episodeNavigation) onNextEpisode != null else seekEnabled)
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(playbackTime(position) + " / " + if (state.durationMs > 0) playbackTime(state.durationMs) else "--:--",
                    color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
                if (state.buffering) Text("Буферизация…", color = Color.White.copy(alpha = .8f), fontSize = 11.sp)
                else {
                    if (fullscreen && onEpisodes != null) TextButton(onClick = { onInteraction(); onEpisodes() }) {
                        Icon(Icons.AutoMirrored.Filled.PlaylistPlay, null, tint = Color.White)
                        Text("Серии", color = Color.White)
                    }
                    if (onServers != null) TextButton(onClick = { onInteraction(); onServers() }) {
                        Icon(Icons.Default.Dns, "Выбрать сервер", Modifier.size(18.dp), tint = Color.White)
                        Text("  $serverCount", color = Color.White, fontWeight = FontWeight.SemiBold)
                    }
                }
                PlayerIconButton(if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                    if (fullscreen) "Выйти из полного экрана" else "Во весь экран",
                    { onInteraction(); onToggleFullscreen() })
            }
            Canvas(Modifier.fillMaxWidth().height(24.dp).padding(horizontal = 12.dp)
                .semantics {
                    contentDescription = "Позиция воспроизведения"
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    if (!seekEnabled) disabled()
                    setProgress { value ->
                        if (!seekEnabled) false else {
                            latestSeek(seekPosition(value, state.durationMs)); latestInteraction(); true
                        }
                    }
                }.pointerInput(state.durationMs, seekEnabled) {
                    if (seekEnabled) detectTapGestures { point ->
                        latestSeek(seekPosition(seekFraction(point.x, size.width.toFloat(), 6.dp.toPx()), state.durationMs))
                        latestInteraction()
                    }
                }.pointerInput(state.durationMs, seekEnabled) {
                    if (seekEnabled) detectDragGestures(
                        onDragStart = { point ->
                            scrubFraction = seekFraction(point.x, size.width.toFloat(), 6.dp.toPx())
                            latestScrubbing(true); latestInteraction()
                        }, onDragEnd = {
                            scrubFraction?.let { latestSeek(seekPosition(it, state.durationMs)) }
                            scrubFraction = null; latestScrubbing(false); latestInteraction()
                        }, onDragCancel = { scrubFraction = null; latestScrubbing(false) }
                    ) { change, _ ->
                        change.consume()
                        scrubFraction = seekFraction(change.position.x, size.width.toFloat(), 6.dp.toPx())
                    }
                }) {
                val inset = 6.dp.toPx()
                val width = (size.width - 2 * inset).coerceAtLeast(0f)
                val y = size.height / 2
                val start = Offset(inset, y)
                drawLine(Color.White.copy(alpha = .24f), start, Offset(inset + width, y), 3.dp.toPx(), StrokeCap.Round)
                drawLine(Color.White.copy(alpha = .48f), start, Offset(inset + width * buffered, y), 3.dp.toPx(), StrokeCap.Round)
                val played = inset + width * fraction
                drawLine(Brush.horizontalGradient(listOf(Indigo, Aqua, Accent), endX = played.coerceAtLeast(1f)),
                    start, Offset(played, y), 3.dp.toPx(), StrokeCap.Round)
                if (seekEnabled) drawCircle(Accent, if (scrubFraction != null) 7.dp.toPx() else 5.dp.toPx(), Offset(inset + width * fraction, y))
            }
        }
    }
}

/** Kept under the buttons so gestures never steal presses from controls or captions menus. */
@Composable
internal fun PlayerGestureSurface(canSeek: Boolean, onTap: () -> Unit, onSkip: (Long) -> Unit,
    onHoldSpeed: (Boolean) -> Unit, modifier: Modifier = Modifier,
    fullscreen: Boolean = false, onSwipeDown: (() -> Unit)? = null, onSwipeUp: (() -> Unit)? = null,
    onLevel: ((Boolean, Float) -> Float)? = null, onZoom: ((Boolean) -> Unit)? = null,
    canHoldSpeed: Boolean = true) {
    val zoom by rememberUpdatedState(onZoom)
    var dragSeconds by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableIntStateOf(0) }
    var feedbackVersion by remember { mutableIntStateOf(0) }
    var held by remember { mutableStateOf(false) }
    val down by rememberUpdatedState(onSwipeDown)
    val up by rememberUpdatedState(onSwipeUp)
    val adjust by rememberUpdatedState(onLevel)
    var level by remember { mutableStateOf<Pair<Boolean, Float>?>(null) }
    val tap by rememberUpdatedState(onTap)
    val skip by rememberUpdatedState(onSkip)
    val hold by rememberUpdatedState(onHoldSpeed)
    LaunchedEffect(feedbackVersion) { delay(800); feedback = 0 }
    fun releaseSpeed() {
        if (held) { held = false; hold(false) }
    }
    DisposableEffect(canHoldSpeed, fullscreen) { onDispose { releaseSpeed() } }
    Box(modifier.testTag("player-gesture-surface").semantics {
        contentDescription = "Область видео"
        onClick(label = "Показать управление") { tap(); true }
        if (canSeek) customActions = listOf(
            CustomAccessibilityAction("Назад на 10 секунд") { skip(-10_000); true },
            CustomAccessibilityAction("Вперёд на 10 секунд") { skip(10_000); true })
    }.pointerInput(fullscreen, canSeek) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var scale = 1f
            var pinch = false
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1 && zoom != null) {
                    pinch = true
                    scale *= event.calculateZoom()
                    if (scale > 1.14f || scale < .88f) zoom?.invoke(scale > 1f)
                }
                if (pinch) event.changes.forEach { it.consume() }
            } while (event.changes.any { it.pressed })
        }
    }.pointerInput(canSeek) {
        if (canSeek) {
            var dx = 0f
            detectHorizontalDragGestures(
                onDragStart = { dx = 0f },
                onDragCancel = { dragSeconds = 0 },
                onDragEnd = {
                    if (dragSeconds != 0) skip(dragSeconds * 1000L)
                    dragSeconds = 0
                }
            ) { change, delta ->
                change.consume()
                dx += delta
                dragSeconds = (dx * 120f / size.width.coerceAtLeast(1)).toInt().coerceIn(-120, 120)
            }
        }
    }.pointerInput(fullscreen) {
        var side: Boolean? = null
        var distance = 0f
        detectVerticalDragGestures(
            onDragStart = { start ->
                distance = 0f
                side = when {
                    !fullscreen -> null
                    start.x < size.width * .28f -> true
                    start.x > size.width * .72f -> false
                    else -> null
                }
            },
            onDragCancel = { level = null },
            onDragEnd = {
                level = null
                if (side == null) {
                    if (distance > 48.dp.toPx()) down?.invoke()
                    if (distance < -48.dp.toPx()) up?.invoke()
                }
            }
        ) { change, delta ->
            change.consume()
            distance += delta
            side?.let { left ->
                adjust?.invoke(left, -delta / size.height.coerceAtLeast(1))?.let { level = left to it }
            }
        }
    }.pointerInput(canSeek, canHoldSpeed, fullscreen) {
        detectTapGestures(onTap = { tap() }, onDoubleTap = { point ->
            if (canSeek) {
                val delta = if (point.x < size.width / 2) -10_000L else 10_000L
                feedback = (if ((feedback < 0) == (delta < 0)) feedback else 0) + (delta / 1000).toInt()
                feedbackVersion++; skip(delta)
            }
        }, onLongPress = { if (canHoldSpeed) { held = true; hold(true) } }, onPress = {
            try { tryAwaitRelease() } finally { releaseSpeed() }
        })
    }) {
        if (dragSeconds != 0) Text((if (dragSeconds > 0) "+" else "") + "$dragSeconds с",
            modifier = Modifier.align(Alignment.Center).background(OnVideo, CircleShape)
                .padding(horizontal = 16.dp, vertical = 10.dp), color = Color.White)
        level?.let { (left, value) ->
            Row(Modifier.align(if (left) Alignment.CenterStart else Alignment.CenterEnd)
                .padding(horizontal = 24.dp).background(OnVideo, CircleShape)
                .padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(if (left) Icons.Default.BrightnessMedium else Icons.AutoMirrored.Filled.VolumeUp, null, tint = Color.White)
                Text("  ${(value * 100).toInt()}%", color = Color.White)
            }
        }
        if (feedback != 0) Surface(Modifier.align(if (feedback < 0) Alignment.CenterStart else Alignment.CenterEnd)
            .padding(horizontal = 28.dp), shape = CircleShape, color = OnVideo) {
            Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(if (feedback < 0) Icons.Default.FastRewind else Icons.Default.FastForward, null, tint = Accent)
                Text("${kotlin.math.abs(feedback)} с", color = Color.White, fontSize = 12.sp)
            }
        }
        if (held) Surface(Modifier.align(Alignment.TopCenter).padding(top = 12.dp),
            shape = CircleShape, color = OnVideo) {
            Text("▶▶  2×", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = Accent, fontWeight = FontWeight.Bold)
        }
    }
}
