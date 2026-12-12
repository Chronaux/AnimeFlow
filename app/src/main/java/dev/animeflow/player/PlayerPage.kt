package dev.animeflow.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import dev.animeflow.data.*
import dev.animeflow.ui.*
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerPage(
    modifier: Modifier,
    anime: Anime,
    show: ProviderTitle,
    episode: Episode,
    model: PlayerViewModel,
    store: WatchStore,
    onBack: () -> Unit,
    onEpisodeChange: (Episode) -> Unit,
    mini: Boolean, onMinimize: () -> Unit, onExpand: () -> Unit, onCloseMini: () -> Unit
) {
    val state by model.state.collectAsStateWithLifecycle()
    val watch by store.snapshot.collectAsStateWithLifecycle()
    val request = remember(anime, show, episode) { PlaybackRequest(anime, show, episode) }
    LaunchedEffect(request) { model.open(request) }
    val stream = state.stream
    val servers = state.servers
    val error = state.error
    val pending = state.request != request || state.phase in listOf(PlaybackPhase.RESOLVING, PlaybackPhase.RECOVERING)
    var episodeSheet by remember { mutableStateOf(false) }
    var serverSheet by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    val favorite = watch.library[anime.id]?.favorite == true
    val autoNext = state.autoNext
    val playbackEnded = state.ended
    val nextCountdown = state.nextCountdown
    val episodeList = state.episodes
    val loadingEpisodes = state.loadingEpisodes
    val episodeError = state.episodeError
    val followingEpisode = episodeList.consecutive(episode.number)
    LaunchedEffect(state.pendingEpisode) {
        model.controller.consumeNext()?.let(onEpisodeChange)
    }
    val activity = LocalContext.current.findActivity()
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(model, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) model.onStop()
            if (event == Lifecycle.Event.ON_START) model.onStart()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) model.onStart() else model.onStop()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler(enabled = fullscreen) { fullscreen = false }

    if (fullscreen && activity != null) {
        DisposableEffect(activity) {
            val oldOrientation = activity.requestedOrientation
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
            onDispose {
                activity.requestedOrientation = oldOrientation
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    DisposableEffect(model, activity) {
        onDispose { if (activity?.isChangingConfigurations != true) model.leave() }
    }

    if (mini) {
        MiniPlayer(modifier, model, state, anime.title, episode.number, onExpand, onCloseMini, onEpisodeChange)
        return
    }

    Column(modifier.fillMaxSize().background(PageBg)
        .then(if (fullscreen) Modifier else Modifier.systemBarsPadding())) {
        val frameModifier = if (fullscreen) Modifier.fillMaxWidth().weight(1f)
            else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        when {
            pending -> Box(frameModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                PlayerLoadingIndicator(if (state.phase == PlaybackPhase.RECOVERING) "Восстанавливаем просмотр…" else "Подключаем видеопоток…")
                PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", { if (fullscreen) fullscreen = false else onBack() },
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            error != null -> Box(frameModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", { if (fullscreen) fullscreen = false else onBack() },
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
                Column(Modifier.padding(horizontal = 52.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.ErrorOutline, null, tint = Warning, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(error.orEmpty(), color = Muted, fontSize = 12.sp, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = model::retry,
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = Selection,
                            contentColor = Accent)) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp)); Text("Повторить")
                    }
                    if (servers.isNotEmpty()) TextButton(onClick = { serverSheet = true }) { Text("Выбрать сервер") }
                }
            }
            stream != null -> EmbeddedPlayer(
                stream!!, anime.id, episode.number, store,
                malId = anime.malId, availableServers = servers, onScanAll = model.controller::scanAll, scanningAll = state.scanningAll,
                onSelectServer = model.controller::select,
                onStreamFailed = { _, _ -> },
                fullscreen = fullscreen, onToggleFullscreen = { fullscreen = !fullscreen },
                title = anime.title, onBack = onBack, onReady = {}, onMinimize = onMinimize,
                 onEpisodes = { episodeSheet = true }, autoNext = autoNext, onAutoNextChange = model::autoNext,
                 onEnded = {}, retainedEngine = model.engine,
                 autoNextRemaining = nextCountdown,
                 onCancelAutoNext = model.controller::cancelNext, onReplay = model.controller::replay,
                 onPlayNextNow = { followingEpisode?.let(onEpisodeChange) },
                onPreviousEpisode = episodeList.lastOrNull { it.number == episode.number - 1 }?.let { previous -> { onEpisodeChange(previous) } },
                onNextEpisode = followingEpisode?.let { next -> { onEpisodeChange(next) } }
            )
        }

        if (!fullscreen && nextCountdown != null && followingEpisode != null) {
            Row(Modifier.fillMaxWidth().background(SurfaceOne).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Следующая серия через ${nextCountdown} с", modifier = Modifier.weight(1f), color = Ink, fontSize = 12.sp)
                TextButton(onClick = model.controller::cancelNext) { Text("Отмена") }
                Button(onClick = { onEpisodeChange(followingEpisode) }, shape = RadiusSmall) { Text("Перейти") }
            }
        }
        if (!fullscreen) PlayerEpisodes(
            title = anime.title, current = episode, episodes = episodeList,
            loading = loadingEpisodes, error = episodeError,
            progress = watch.progress,
            onSelect = onEpisodeChange,
            onRetry = model.controller::loadEpisodes,
            modifier = Modifier.fillMaxWidth().weight(1f), synopsis = anime.synopsis,
            favorite = favorite, onFavorite = { store.toggleFavorite(anime.id) },
            anime = anime, blur = watch.profile.blur,
            autoNext = autoNext, onAutoNextChange = model::autoNext
        )
    }
    if (episodeSheet) ModalBottomSheet(onDismissRequest = { episodeSheet = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), shape = SheetShape, containerColor = PageBg) {
        PlayerEpisodes(anime.title, episode, episodeList, loadingEpisodes, episodeError,
            watch.progress,
            onSelect = { episodeSheet = false; if (it.number != episode.number) onEpisodeChange(it) },
            onRetry = model.controller::loadEpisodes, modifier = Modifier.fillMaxWidth().weight(1f),
            anime = anime, blur = watch.profile.blur)
    }
    if (serverSheet) ModalBottomSheet(onDismissRequest = { serverSheet = false }, shape = SheetShape, containerColor = SurfaceOne) {
        FlowTitle("Источники просмотра", Modifier.padding(horizontal = 20.dp), servers.size)
        Column(Modifier.navigationBarsPadding().verticalScroll(rememberScrollState())) {
            TextButton(onClick = model.controller::scanAll, enabled = !state.scanningAll) {
                Text(if (state.scanningAll) "Ищем серверы…" else "Проверить все серверы")
            }
            servers.forEach { candidate ->
                ListItem(headlineContent = { Text(candidate.server) },
                    leadingContent = { Icon(Icons.Default.Dns, null, tint = Accent) },
                    supportingContent = { Text(serverDetails(candidate)) },
                    modifier = Modifier.clickable { model.controller.select(candidate); serverSheet = false },
                    colors = ListItemDefaults.colors(containerColor = SurfaceOne))
            }
        }
    }
}

internal fun serverDetails(stream: StreamInfo): String = listOfNotNull(
    stream.format.uppercase(), stream.maxVideoHeight?.let { "до ${it}p" } ?: "Качество не определено",
    stream.latencyMs?.let { "$it мс" },
    when {
        stream.hardSub -> "Встроенные субтитры"
        StreamRanking.hasEnglish(stream) -> "EN soft-subs"
        stream.subtitles.isNotEmpty() -> "Без EN"
        else -> "Нет внешних субтитров"
    }
).joinToString(" · ")

private fun Context.findActivity(): Activity? {
    var candidate: Context = this
    while (candidate is ContextWrapper) {
        if (candidate is Activity) return candidate
        candidate = candidate.baseContext
    }
    return candidate as? Activity
}

/** A precise stream track, not a fabricated list of fixed 360/720/1080p options. */
private data class PlayerTrack(
    val group: Tracks.Group,
    val index: Int,
    val label: String,
    val language: String = ""
)

private fun tracksOf(tracks: Tracks, type: Int): List<PlayerTrack> =
    tracks.groups.asSequence().filter { it.type == type }.flatMap { group ->
        (0 until group.length).asSequence().filter { group.isTrackSupported(it) }.map { i ->
            val format = group.getTrackFormat(i)
            val language = format.language.orEmpty()
            val name = when (type) {
                C.TRACK_TYPE_VIDEO -> when {
                    format.height > 0 -> "${format.height}p"
                    format.bitrate > 0 -> "${format.bitrate / 1000} kbps"
                    else -> "Видео ${i + 1}"
                }
                C.TRACK_TYPE_TEXT -> format.label?.takeIf { it.isNotBlank() }
                    ?: when {
                        language.startsWith("en", true) -> "English"
                        language.isNotBlank() -> language
                        else -> "Субтитры ${i + 1}"
                    }
                C.TRACK_TYPE_AUDIO -> format.label?.takeIf { it.isNotBlank() }
                    ?: when {
                        language.startsWith("ja", true) || language == "jpn" -> "Japanese"
                        language.startsWith("en", true) -> "English"
                        language.isNotBlank() -> language
                        else -> "Аудио ${i + 1}"
                    }
                else -> ""
            }
            PlayerTrack(group, i, name, language)
        }
    }.toList()

private fun isEnglish(track: PlayerTrack): Boolean =
    track.language.equals("en", true) ||
        track.language.startsWith("en-", true) ||
        track.language.equals("eng", true) ||
        track.label.contains("English", ignoreCase = true)

private fun selectTrack(player: ExoPlayer, type: Int, option: PlayerTrack) {
    player.trackSelectionParameters = player.trackSelectionParameters.buildUpon()
        .clearOverridesOfType(type)
        .setTrackTypeDisabled(type, false)
        .setOverrideForType(TrackSelectionOverride(option.group.mediaTrackGroup, option.index))
        .build()
}

/**
 * A fixed resolution must constrain adaptation as well as select a HLS track.
 * Flush already buffered higher-quality frames by seeking to the same position.
 */
private fun selectVideoQuality(player: ExoPlayer, option: PlayerTrack?) {
    val builder = player.trackSelectionParameters.buildUpon()
        .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
        .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false)
    if (option == null) {
        builder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
    } else {
        val format = option.group.getTrackFormat(option.index)
        builder.setMaxVideoSize(
            format.width.takeIf { it > 0 } ?: Int.MAX_VALUE,
            format.height.takeIf { it > 0 } ?: Int.MAX_VALUE
        )
        builder.setMaxVideoBitrate(format.bitrate.takeIf { it > 0 } ?: Int.MAX_VALUE)
        builder.setOverrideForType(
            TrackSelectionOverride(option.group.mediaTrackGroup, option.index)
        )
    }
    player.trackSelectionParameters = builder.build()
    if (player.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
        player.seekTo(player.currentPosition)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmbeddedPlayer(
    stream: StreamInfo,
    animeId: Int,
    episodeNumber: Int,
    store: WatchStore,
    availableServers: List<StreamInfo>,
    onSelectServer: (StreamInfo) -> Unit,
    onStreamFailed: (StreamInfo, String) -> Unit,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit,
    title: String,
    onBack: () -> Unit,
    onReady: () -> Unit,
    onEnded: () -> Unit = {},
    autoNextRemaining: Int? = null, onCancelAutoNext: () -> Unit = {},
    onPlayNextNow: () -> Unit = {}, onReplay: () -> Unit = {},
    onPreviousEpisode: (() -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
    onFirstFrame: () -> Unit = {},
    onEpisodes: (() -> Unit)? = null, onMinimize: (() -> Unit)? = null, autoNext: Boolean = true, onAutoNextChange: ((Boolean) -> Unit)? = null,
    retainedEngine: Media3PlaybackEngine? = null,
    onScanAll: (() -> Unit)? = null, scanningAll: Boolean = false, malId: Int? = null
) {
    val context = LocalContext.current
    var playbackError by remember(stream.key) { mutableStateOf<String?>(null) }
    val latestFailure by rememberUpdatedState(onStreamFailed)
    val latestReady by rememberUpdatedState(onReady)
    val latestEnded by rememberUpdatedState(onEnded)
    val latestFirstFrame by rememberUpdatedState(onFirstFrame)
    val lifecycleOwner = LocalLifecycleOwner.current

    val localScope = rememberCoroutineScope()
    val engine = remember(retainedEngine, store) {
        retainedEngine ?: Media3PlaybackEngine(context.applicationContext, store, localScope)
    }
    DisposableEffect(engine) { onDispose { if (retainedEngine == null) engine.close() } }
    LaunchedEffect(engine, stream, animeId, episodeNumber) {
        if (retainedEngine == null) engine.play(animeId, episodeNumber, stream, malId = malId)
    }
    val nativePlayer by engine.player.collectAsStateWithLifecycle()
    val exo = nativePlayer ?: return
    val window = context.findActivity()?.window
    var brightness by remember(window, fullscreen) {
        mutableFloatStateOf(window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: runCatching {
            android.provider.Settings.System.getInt(context.contentResolver,
                android.provider.Settings.System.SCREEN_BRIGHTNESS) / 255f
        }.getOrDefault(.5f))
    }
    if (fullscreen && window != null) DisposableEffect(window) {
        val previous = window.attributes.screenBrightness
        onDispose { window.attributes = window.attributes.apply { screenBrightness = previous } }
    }

    var isPlaying by remember(exo) { mutableStateOf(exo.isPlaying) }
    var locked by remember(exo, fullscreen) { mutableStateOf(false) }
    var zoomed by rememberSaveable(animeId) { mutableStateOf(false) }
    var controlsVisible by remember(exo) { mutableStateOf(true) }
    var playbackState by remember(exo) { mutableIntStateOf(exo.playbackState) }
    var playWhenReady by remember(exo) { mutableStateOf(exo.playWhenReady) }
    var positionMs by remember(exo) { mutableLongStateOf(exo.currentPosition) }
    var durationMs by remember(exo) { mutableLongStateOf(exo.duration.coerceAtLeast(0)) }
    var bufferedPositionMs by remember(exo) { mutableLongStateOf(0) }
    var videoHeight by remember(exo) { mutableIntStateOf(0) }
    var controlInteraction by remember(exo) { mutableIntStateOf(0) }
    var scrubbing by remember(exo) { mutableStateOf(false) }
    if (retainedEngine == null) DisposableEffect(engine, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> engine.onStop()
                Lifecycle.Event.ON_START -> engine.onStart()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) engine.onStart() else engine.onStop()
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var currentTracks by remember(exo) { mutableStateOf(exo.currentTracks) }
    var subtitlePreference by remember(exo) { mutableStateOf(store.subtitleLanguage()) }
    var textDisabled by remember(exo) { mutableStateOf(subtitlePreference == "off") }
    var audioPreference by remember(exo) { mutableStateOf(store.audioLanguage()) }
    var preferredHeight by remember(exo) { mutableIntStateOf(store.qualityHeight()) }
    var qualityApplied by remember(exo) { mutableStateOf(false) }
    var qualityLabel by remember(exo) { mutableStateOf(if (preferredHeight == 0) "Авто" else "${preferredHeight}p") }
    var settingsMenu by remember(exo) { mutableStateOf(false) }
    var settingsSection by remember(exo) { mutableStateOf("root") }
    var speed by remember(exo) { mutableFloatStateOf(store.playbackSpeed()) }
    var subtitleSize by remember(exo) { mutableIntStateOf(store.subtitleSize()) }
    var temporarySpeed by remember(exo) { mutableStateOf(false) }
    val settingsSheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing }
            override fun onRenderedFirstFrame() { latestFirstFrame() }
            override fun onPlayWhenReadyChanged(ready: Boolean, reason: Int) { playWhenReady = ready }
            override fun onPlayerError(error: PlaybackException) {
                playbackError = "Ошибка воспроизведения: ${error.errorCodeName}"
                latestFailure(stream, error.errorCodeName)
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracks = tracks
                // Re-apply user choices after the media source changes, if tracks exist.
                if (subtitlePreference != "off") {
                    val sub = tracksOf(tracks, C.TRACK_TYPE_TEXT).firstOrNull {
                        if (subtitlePreference == "en") isEnglish(it)
                        else normalizeSubtitleLanguage(it.language, it.label) == subtitlePreference
                    }
                    if (sub != null && !sub.group.isTrackSelected(sub.index))
                        selectTrack(exo, C.TRACK_TYPE_TEXT, sub)
                }
                val audio = tracksOf(tracks, C.TRACK_TYPE_AUDIO).firstOrNull {
                    normalizeSubtitleLanguage(it.language, it.label) == audioPreference
                }
                if (audio != null && !audio.group.isTrackSelected(audio.index))
                    selectTrack(exo, C.TRACK_TYPE_AUDIO, audio)
                if (!qualityApplied && preferredHeight > 0) {
                    val option = tracksOf(tracks, C.TRACK_TYPE_VIDEO).firstOrNull {
                        it.group.getTrackFormat(it.index).height == preferredHeight
                    }
                    if (option != null) {
                        qualityApplied = true
                        selectVideoQuality(exo, option)
                    }
                }
            }

            override fun onPlaybackStateChanged(state: Int) {
                playbackState = state
                if (state == Player.STATE_READY) latestReady()
                if (state == Player.STATE_ENDED) {
                    latestEnded()
                }
            }
        }
        exo.addListener(listener)
        listener.onTracksChanged(exo.currentTracks)
        onDispose { exo.removeListener(listener) }
    }

    val intervals by engine.intervals.collectAsStateWithLifecycle()
    val snapshot by store.snapshot.collectAsStateWithLifecycle()
    val profile = snapshot.profile
    LaunchedEffect(exo) {
        while (true) {
            positionMs = exo.currentPosition.coerceAtLeast(0)
            durationMs = exo.duration.coerceAtLeast(0)
            bufferedPositionMs = exo.bufferedPosition.coerceAtLeast(0)
            videoHeight = exo.videoFormat?.height?.coerceAtLeast(0) ?: 0
            delay(if (controlsVisible && isPlaying) 300 else 850)
        }
    }
    LaunchedEffect(isPlaying, playbackState, settingsMenu, scrubbing, controlInteraction) {
        if (!isPlaying || playbackState == Player.STATE_BUFFERING) controlsVisible = true
        else if (!settingsMenu && !scrubbing) {
            delay(3500)
            controlsVisible = false
        }
    }
    val interact: () -> Unit = { controlsVisible = true; controlInteraction++ }

    val videos = remember(currentTracks) {
        tracksOf(currentTracks, C.TRACK_TYPE_VIDEO).distinctBy { it.label }
            .sortedByDescending { it.group.getTrackFormat(it.index).height }
    }
    val subtitles = remember(currentTracks) { tracksOf(currentTracks, C.TRACK_TYPE_TEXT) }
    val audios = remember(currentTracks) { tracksOf(currentTracks, C.TRACK_TYPE_AUDIO) }
    val selectedSubtitle = subtitles.firstOrNull { it.group.isTrackSelected(it.index) }

    Column(if (fullscreen) Modifier.fillMaxSize().background(Color.Black) else Modifier.fillMaxWidth()) {
        Box(if (fullscreen) Modifier.fillMaxWidth().weight(1f) else Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
        AndroidView(
            factory = { c ->
                PlayerView(c).apply {
                    player = exo
                    useController = false
                    setShowBuffering(PlayerView.SHOW_BUFFERING_NEVER)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    setKeepContentOnPlayerReset(true)
                    subtitleView?.applyAnimeSubtitleStyle()
                    // Only video/subtitles belong to PlayerView. All visual controls
                    // and the loading state are rendered using the Compose theme.
                }
            },
            modifier = Modifier.fillMaxSize(), onRelease = { it.player = null },
            update = {
                it.player = exo
                it.resizeMode = if (zoomed) androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                    else androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT
                it.keepScreenOn = isPlaying
                // Default-position captions remain above the themed seek controls.
                it.subtitleView?.setBottomPaddingFraction(if (controlsVisible || settingsMenu) { if (fullscreen) .18f else .32f } else .08f)
                it.subtitleView?.setFractionalTextSize(.052f * subtitleSize / 100f)
            }
        )
        if (locked) {
            IconButton(onClick = { locked = false; interact() },
                modifier = Modifier.align(Alignment.CenterEnd).padding(16.dp).background(OnVideo, CircleShape)) {
                Icon(Icons.Default.LockOpen, "Разблокировать управление", tint = Color.White)
            }
        } else key(exo) { PlayerGestureSurface(
            onZoom = { zoomed = it },
            canHoldSpeed = playWhenReady && playbackState != Player.STATE_ENDED &&
                exo.isCommandAvailable(Player.COMMAND_SET_SPEED_AND_PITCH),
            canSeek = durationMs > 0 && exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
            fullscreen = fullscreen,
            onSwipeDown = if (fullscreen) onToggleFullscreen else onMinimize,
            onSwipeUp = if (fullscreen) onEpisodes else onToggleFullscreen,
            onLevel = { left, delta ->
                if (left) {
                    brightness = (brightness + delta).coerceIn(.02f, 1f)
                    if (window != null) window.attributes = window.attributes.apply { screenBrightness = brightness }
                    brightness
                } else {
                    exo.volume = (exo.volume + delta).coerceIn(0f, 1f)
                    exo.volume
                }
            },
            onTap = { controlsVisible = if (isPlaying) !controlsVisible else true; controlInteraction++ },
            onSkip = { delta ->
                val target = (exo.currentPosition + delta).coerceIn(0, durationMs.coerceAtLeast(0))
                exo.seekTo(target); positionMs = target; controlInteraction++
            }, onHoldSpeed = { held ->
                if (held != temporarySpeed && engine.player.value === exo) {
                    temporarySpeed = held
                    exo.setPlaybackSpeed(if (held) 2f else speed)
                }
            }, modifier = Modifier.fillMaxSize()) }
        if (profile.skipHints && !locked && !settingsMenu && !controlsVisible) {
            intervals.firstOrNull { positionMs >= it.start && positionMs < it.end - 500 }?.let { interval ->
                FilledTonalButton(onClick = { exo.seekTo(interval.end); positionMs = interval.end },
                    shape = RadiusMedium, colors = ButtonDefaults.filledTonalButtonColors(containerColor = OnVideo,
                        contentColor = Accent), modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp)) {
                    Text(interval.kind.label)
                }
            }
        }
        androidx.compose.animation.AnimatedVisibility(visible = !locked && (controlsVisible || settingsMenu),
            modifier = Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            PlayerChrome(
                state = PlayerChromeState(positionMs, durationMs,
                    playing = playWhenReady && playbackState != Player.STATE_ENDED,
                    buffering = playbackState == Player.STATE_BUFFERING,
                    ended = playbackState == Player.STATE_ENDED,
                    canSeek = exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
                    bufferedPositionMs = bufferedPositionMs),
                episodeNumber = episodeNumber, fullscreen = fullscreen,
                onPlayPause = {
                    if (playbackState == Player.STATE_ENDED) { onReplay(); exo.seekTo(0); exo.play() }
                    else if (exo.playWhenReady) exo.pause() else exo.play()
                },
                onSeek = { exo.seekTo(it); positionMs = it },
                onSkip = { delta ->
                    val target = (exo.currentPosition + delta).coerceIn(0, durationMs.coerceAtLeast(0))
                    exo.seekTo(target); positionMs = target
                },
                onToggleFullscreen = onToggleFullscreen, onInteraction = interact,
                title = title, onBack = { if (fullscreen) onToggleFullscreen() else onBack() },
                onPreviousEpisode = onPreviousEpisode, onNextEpisode = onNextEpisode,
                onScrubbing = { scrubbing = it },
                onMinimize = onMinimize, onEpisodes = onEpisodes,
                autoNext = autoNext, onAutoNextChange = onAutoNextChange,
                serverCount = availableServers.size, onServers = { settingsSection = "servers"; settingsMenu = true },
                captions = stream.hardSub || (!textDisabled && selectedSubtitle != null),
                onCaptions = { settingsSection = "subs"; settingsMenu = true },
                settings = {
            Box {
            PlayerIconButton(Icons.Default.Settings, "Настройки плеера", onClick = {
                interact(); settingsSection = "root"; settingsMenu = true
            })
            if (settingsMenu) ModalBottomSheet(
                onDismissRequest = { settingsMenu = false }, sheetState = settingsSheet,
                shape = SheetShape, containerColor = SurfaceOne, contentColor = Ink
            ) {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Text(when (settingsSection) {
                    "servers" -> "Серверы воспроизведения"
                    "subs" -> "Субтитры"
                    "quality" -> "Качество видео"
                    "audio" -> "Аудиодорожка"
                    "speed" -> "Скорость воспроизведения"
                    "captionStyle" -> "Размер субтитров"
                    "skip" -> "Пропуски AniSkip"
                    else -> "Настройки плеера"
                }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                if (settingsSection == "root") {
                    DropdownMenuItem(
                        text = { Text("Сервер · ${stream.server}") },
                        leadingIcon = { Icon(Icons.Default.Dns, null, tint = Iris) },
                        onClick = { settingsSection = "servers" },
                        enabled = availableServers.isNotEmpty()
                    )
                    DropdownMenuItem(
                        text = { Text("Субтитры · " +
                            if (stream.hardSub) "Встроенные в видео" else if (textDisabled) "Выкл." else if (subtitles.isNotEmpty()) "Доступны" else "Не найдены") },
                        leadingIcon = { Icon(Icons.Default.Subtitles, null, tint = Iris) },
                        onClick = { settingsSection = "subs" }
                    )
                    DropdownMenuItem(
                        text = { Text("Качество · $qualityLabel") },
                        leadingIcon = { Icon(Icons.Default.HighQuality, null, tint = Iris) },
                        onClick = { settingsSection = "quality" }
                    )
                    DropdownMenuItem(
                        text = { Text("Аудио · ${audios.size} дорожек") },
                        leadingIcon = { Icon(Icons.Default.Language, null, tint = Iris) },
                        onClick = { settingsSection = "audio" }
                    )
                    DropdownMenuItem(
                        text = { Text("Размер субтитров · ${subtitleSize}%") },
                        leadingIcon = { Icon(Icons.Default.FormatSize, null, tint = Iris) },
                        onClick = { settingsSection = "captionStyle" }
                    )
                    DropdownMenuItem(
                        text = { Text("Скорость · ${speed}x") },
                        leadingIcon = { Icon(Icons.Default.Speed, null, tint = Iris) },
                        onClick = { settingsSection = "speed" }
                    )
                    DropdownMenuItem(text = { Text("Пропуски AniSkip") },
                        leadingIcon = { Icon(Icons.Default.FastForward, null, tint = Iris) },
                        onClick = { settingsSection = "skip" })
                    DropdownMenuItem(text = { Text("Заблокировать управление") },
                        leadingIcon = { Icon(Icons.Default.Lock, null, tint = Iris) },
                        onClick = { settingsMenu = false; controlsVisible = false; locked = true })
                } else {
                    DropdownMenuItem(
                        text = { Text("Назад к настройкам") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Iris) },
                        onClick = { settingsSection = "root" }
                    )
                    HorizontalDivider(color = Hairline)
                    when (settingsSection) {
                        "skip" -> {
                            DropdownMenuItem(text = { Text("Показывать кнопку пропуска") },
                                trailingIcon = { Switch(profile.skipHints, onCheckedChange = null) },
                                onClick = { store.profile { it.copy(skipHints = !it.skipHints) } })
                            DropdownMenuItem(text = { Text("Пропускать опенинги") },
                                trailingIcon = { Switch(profile.skipOpenings, onCheckedChange = null) },
                                onClick = { store.profile { it.copy(skipOpenings = !it.skipOpenings) } })
                            DropdownMenuItem(text = { Text("Пропускать эндинги") },
                                trailingIcon = { Switch(profile.skipEndings, onCheckedChange = null) },
                                onClick = { store.profile { it.copy(skipEndings = !it.skipEndings) } })
                            Text(if (malId == null) "Для этого тайтла нет идентификатора MAL. Настройки сохранятся для других тайтлов."
                                else "Автопропуск срабатывает один раз за серию, если есть подходящие метки AniSkip. Повторы пропускаются вручную.",
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp), color = Muted, fontSize = 12.sp)
                        }
                        "servers" -> {
                            onScanAll?.let { action ->
                                TextButton(onClick = action, enabled = !scanningAll) {
                                    Text(if (scanningAll) "Ищем серверы…" else "Проверить все серверы")
                                }
                            }
                            availableServers.forEach { candidate ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(candidate.server, maxLines = 1)
                                            Text(
                                                serverDetails(candidate),
                                                color = Muted, fontSize = 11.sp
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        if (stream.key == candidate.key)
                                            Icon(Icons.Default.Check, null, tint = Accent)
                                    },
                                    onClick = {
                                        settingsMenu = false
                                        if (stream.key != candidate.key) {
                                            store.save(animeId, episodeNumber, exo.currentPosition)
                                            onSelectServer(candidate)
                                        }
                                    }
                                )
                            }
                        }
                        "subs" -> {
                            if (stream.hardSub) {
                                Text("Субтитры встроены в видео. Для выбора дорожки переключитесь на сервер с soft-subs.",
                                    Modifier.padding(horizontal = 20.dp, vertical = 12.dp), color = Muted, fontSize = 13.sp)
                                TextButton(onClick = { settingsSection = "servers" }, modifier = Modifier.padding(horizontal = 12.dp)) {
                                    Text("Выбрать сервер")
                                }
                            }
                            DropdownMenuItem(
                                text = { Text("Выкл.") }, enabled = !stream.hardSub,
                                trailingIcon = {
                                    if (textDisabled) Icon(Icons.Default.Check, null, tint = Accent)
                                },
                                onClick = {
                                    textDisabled = true
                                    subtitlePreference = "off"
                                    store.setSubtitleLanguage("off")
                                    exo.trackSelectionParameters =
                                        exo.trackSelectionParameters.buildUpon()
                                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                            .build()
                                    settingsMenu = false
                                }
                            )
                            if (subtitles.isEmpty()) DropdownMenuItem(
                                text = { Text("Субтитры не извлечены") },
                                enabled = false, onClick = {}
                            )
                            subtitles.forEach { sub ->
                                DropdownMenuItem(
                                    text = { Text(sub.label) },
                                    trailingIcon = {
                                        if (!textDisabled &&
                                            selectedSubtitle?.group == sub.group &&
                                            selectedSubtitle.index == sub.index) {
                                            Icon(Icons.Default.Check, null, tint = Accent)
                                        }
                                    },
                                    onClick = {
                                        subtitlePreference = normalizeSubtitleLanguage(sub.language, sub.label)
                                        store.setSubtitleLanguage(subtitlePreference)
                                        textDisabled = false
                                        selectTrack(exo, C.TRACK_TYPE_TEXT, sub)
                                        settingsMenu = false
                                    }
                                )
                            }
                        }
                        "quality" -> {
                            DropdownMenuItem(
                                text = { Text("Авто · адаптивное") },
                                trailingIcon = {
                                    if (qualityLabel == "Авто") Icon(Icons.Default.Check, null, tint = Accent)
                                },
                                onClick = {
                                    selectVideoQuality(exo, null)
                                    preferredHeight = 0; qualityApplied = false
                                    store.setQualityHeight(0)
                                    qualityLabel = "Авто"
                                    settingsMenu = false
                                }
                            )
                            videos.forEach { quality ->
                                DropdownMenuItem(
                                    text = { Text(quality.label) },
                                    trailingIcon = {
                                        if (qualityLabel == quality.label) Icon(Icons.Default.Check, null, tint = Accent)
                                    },
                                    onClick = {
                                        selectVideoQuality(exo, quality)
                                        preferredHeight = quality.group.getTrackFormat(quality.index).height
                                        qualityApplied = true
                                        store.setQualityHeight(preferredHeight)
                                        qualityLabel = quality.label
                                        settingsMenu = false
                                    }
                                )
                            }
                            if (videos.isEmpty()) DropdownMenuItem(
                                text = { Text("Качество ещё не определено") },
                                enabled = false, onClick = {}
                            )
                        }
                        "audio" -> {
                            audios.forEach { audio ->
                                DropdownMenuItem(
                                    text = { Text(audio.label) },
                                    trailingIcon = {
                                        if (audio.group.isTrackSelected(audio.index)) {
                                            Icon(Icons.Default.Check, null, tint = Accent)
                                        }
                                    },
                                    onClick = {
                                        selectTrack(exo, C.TRACK_TYPE_AUDIO, audio)
                                        audioPreference = normalizeSubtitleLanguage(audio.language, audio.label)
                                        store.setAudioLanguage(audioPreference)
                                        settingsMenu = false
                                    }
                                )
                            }
                            if (audios.isEmpty()) DropdownMenuItem(
                                text = { Text("Аудиодорожки ещё не определены") },
                                enabled = false, onClick = {}
                            )
                        }
                        "captionStyle" -> {
                            listOf(75, 100, 125, 150).forEach { value ->
                                DropdownMenuItem(
                                    text = { Text("${value}%") },
                                    trailingIcon = { if (subtitleSize == value) Icon(Icons.Default.Check, null, tint = Accent) },
                                    onClick = {
                                        subtitleSize = value
                                        store.setSubtitleSize(value)
                                        settingsMenu = false
                                    }
                                )
                            }
                        }
                        "speed" -> {
                            listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).forEach { value ->
                                DropdownMenuItem(
                                    text = { Text("${value}x") },
                                    trailingIcon = {
                                        if (speed == value) Icon(Icons.Default.Check, null, tint = Accent)
                                    },
                                    onClick = {
                                        speed = value
                                        store.setPlaybackSpeed(value)
                                        exo.setPlaybackSpeed(value)
                                        settingsMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
                }
            }
        }
                }, modifier = Modifier.fillMaxSize()
            )
        }
        }

        if (fullscreen && autoNextRemaining != null) {
            Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                color = SurfaceOne, shape = RadiusMedium) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Следующая серия через ${autoNextRemaining} с",
                        modifier = Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = onCancelAutoNext) { Text("Отмена") }
                    Button(onClick = onPlayNextNow, shape = RadiusSmall) { Text("Смотреть") }
                }
            }
        }
        if (!fullscreen) Row(Modifier.fillMaxWidth().background(SurfaceOne).clickable {
            interact(); settingsSection = "servers"; settingsMenu = true
        }.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Dns, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(stream.server, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val selectedAudio = audios.firstOrNull { it.group.isTrackSelected(it.index) }
            val info = listOfNotNull(videoHeight.takeIf { it > 0 }?.let { "${it}p" },
                selectedAudio?.language?.takeIf { it.isNotBlank() }?.uppercase(),
                if (stream.hardSub) "Встроенные субтитры" else if (selectedSubtitle != null && !textDisabled) selectedSubtitle.label else "Субтитры: выкл.")
            Text(info.joinToString(" · "), fontSize = 11.sp, color = Iris,
                modifier = Modifier.widthIn(max = 190.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!fullscreen && playbackError != null) {
            Text(
                playbackError.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
                fontSize = 12.sp
            )
        }
    }
}

