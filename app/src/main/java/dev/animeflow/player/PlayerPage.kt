package dev.animeflow.player

import android.net.Uri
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.ui.PlayerView
import dev.animeflow.data.*
import dev.animeflow.ui.Accent
import dev.animeflow.ui.Muted
import dev.animeflow.ui.PageBg
import dev.animeflow.ui.SurfaceOne
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.CancellationException

@Composable
fun PlayerPage(
    modifier: Modifier,
    anime: Anime,
    show: KaaShow,
    episode: Episode,
    source: KaaSource,
    store: WatchStore,
    onBack: () -> Unit,
    onEpisodeChange: (Episode) -> Unit,
    metrics: dev.animeflow.diagnostics.LoadingMetrics? = null
) {
    val firstFrameTiming = remember(anime.id, episode.number) { metrics?.start("play_to_first_frame") }
    var stream by remember(show.provider, show.slug, episode.slug) { mutableStateOf<StreamInfo?>(null) }
    var servers by remember(show.provider, show.slug, episode.slug) {
        mutableStateOf<List<StreamInfo>>(emptyList())
    }
    var error by remember(show.provider, show.slug, episode.slug) { mutableStateOf<String?>(null) }
    var pending by remember(show.provider, show.slug, episode.slug) { mutableStateOf(true) }
    var fullscreen by remember(show.provider, show.slug, episode.slug) { mutableStateOf(false) }
    var playbackReady by remember(show.provider, show.slug, episode.slug) { mutableStateOf(false) }
    var favorite by remember(anime.id) { mutableStateOf(store.isFavorite(anime.id)) }
    var autoNext by remember(anime.id) { mutableStateOf(store.autoNext()) }
    var playbackEnded by remember(episode.number) { mutableStateOf(false) }
    var cancelNext by remember(episode.number) { mutableStateOf(false) }
    var nextCountdown by remember(episode.number) { mutableIntStateOf(5) }
    LaunchedEffect(playbackReady, anime.id) { if (playbackReady) store.recordWatch(anime) }
    var retryAttempt by remember(show.provider, show.slug, episode.slug) { mutableIntStateOf(0) }
    var failedUrls by remember(show.provider, show.slug, episode.slug) {
        mutableStateOf<Set<String>>(emptySet())
    }
    var episodeList by remember(show.provider, show.slug) { mutableStateOf<List<Episode>>(emptyList()) }
    var loadingEpisodes by remember(show.provider, show.slug) { mutableStateOf(true) }
    var episodeError by remember(show.provider, show.slug) { mutableStateOf<String?>(null) }
    var episodeRetry by remember(show.provider, show.slug) { mutableIntStateOf(0) }
    LaunchedEffect(show.provider, show.slug, episodeRetry) {
        loadingEpisodes = true; episodeError = null
        try { episodeList = source.episodes(show) }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { episodeError = "Не удалось загрузить список серий." }
        finally { loadingEpisodes = false }
    }
    val activity = LocalContext.current.findActivity()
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

    LaunchedEffect(show.provider, show.slug, episode.slug, retryAttempt) {
        pending = true
        stream = null
        servers = emptyList()
        failedUrls = emptySet()
        error = null
        var sourceError: String? = null

        suspend fun accept(candidates: List<StreamInfo>) {
            if (candidates.isEmpty()) return
            StreamRanking.probeAndRank(candidates) { verified ->
                source.cacheVerified(show, episode, listOf(verified))
                servers = StreamRanking.rank(servers + verified)
                val current = stream
                if (current != null) servers.firstOrNull { it.url == current.url }?.let { enriched ->
                    if (enriched.subtitles != current.subtitles) stream = current.copy(subtitles = enriched.subtitles)
                }
                if (stream == null) {
                    stream = servers.firstOrNull { it.url !in failedUrls }
                    if (stream != null) { error = null; pending = false }
                }
            }
        }

        supervisorScope {
            launch {
                try {
                    val direct = source.streams(show, episode) { accept(it) }
                    if (direct.isEmpty()) sourceError = "Источник не предоставил видеопоток."
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    sourceError = if (e is IllegalStateException) e.message
                        else "Не удалось получить поток от выбранного источника."
                }
            }
            launch {
                try { source.alternatives(anime, episode.number, show.provider) { accept(it) } }
                catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { /* Retain the primary-source error. */ }
            }
        }
        if (stream == null) {
            error = sourceError ?: "Нет доступных видеопотоков для этой серии."
        }
        pending = false
    }

    LaunchedEffect(playbackReady, episodeList, show.provider, show.slug, episode.slug) {
        if (playbackReady) {
            val next = episodeList.firstOrNull { it.number > episode.number } ?: return@LaunchedEffect
            delay(2500)
            try { source.preload(show, next) }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Next-episode prefetch must never interrupt playback. */ }
        }
    }

    val followingEpisode = episodeList.firstOrNull { it.number > episode.number }
    LaunchedEffect(playbackEnded, followingEpisode?.number, autoNext, cancelNext) {
        if (playbackEnded && followingEpisode != null && autoNext && !cancelNext) {
            nextCountdown = 5
            repeat(5) { delay(1000); nextCountdown-- }
            onEpisodeChange(followingEpisode)
        }
    }
    val handlePlaybackFailure: (StreamInfo, String) -> Unit = { failed, reason ->
        source.reject(show, episode, failed)
        failedUrls = failedUrls + failed.url
        if (stream?.url == failed.url) {
            val next = servers.firstOrNull { it.url !in failedUrls }
            if (next != null) {
                stream = next
                error = null
            } else {
                stream = null
                error = "Видеосервер не запустил воспроизведение ($reason). " +
                    "Других доступных потоков нет."
            }
        }
    }

    Column(modifier.fillMaxSize().background(PageBg)
        .then(if (fullscreen) Modifier else Modifier.systemBarsPadding())) {
        val frameModifier = if (fullscreen) Modifier.fillMaxWidth().weight(1f)
            else Modifier.fillMaxWidth().aspectRatio(16f / 9f)
        when {
            pending -> Box(frameModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                PlayerLoadingIndicator("Подключаем видеопоток…")
                PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", { if (fullscreen) fullscreen = false else onBack() },
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
            }
            error != null -> Box(frameModifier.background(Color.Black), contentAlignment = Alignment.Center) {
                PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", { if (fullscreen) fullscreen = false else onBack() },
                    modifier = Modifier.align(Alignment.TopStart).padding(4.dp))
                Column(Modifier.padding(horizontal = 52.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.ErrorOutline, null, tint = Accent, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.height(8.dp))
                    Text(error.orEmpty(), color = Muted, fontSize = 12.sp, maxLines = 3,
                        overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(8.dp))
                    FilledTonalButton(onClick = { source.invalidate(anime.id); retryAttempt++ },
                        colors = ButtonDefaults.filledTonalButtonColors(containerColor = SurfaceOne,
                            contentColor = Accent)) {
                        Icon(Icons.Default.Refresh, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp)); Text("Повторить")
                    }
                }
            }
            stream != null -> EmbeddedPlayer(
                stream!!, anime.id, episode.number, store,
                availableServers = servers,
                onSelectServer = { chosen ->
                    failedUrls = failedUrls - chosen.url
                    stream = chosen
                },
                onStreamFailed = { failed, reason -> handlePlaybackFailure(failed, reason) },
                fullscreen = fullscreen, onToggleFullscreen = { fullscreen = !fullscreen },
                title = anime.title, onBack = onBack, onReady = { playbackReady = true },
                onFirstFrame = { firstFrameTiming?.invoke() },
                 onEnded = { playbackEnded = true },
                 autoNextRemaining = nextCountdown.takeIf { playbackEnded && autoNext && !cancelNext && followingEpisode != null },
                 onCancelAutoNext = { cancelNext = true },
                 onPlayNextNow = { followingEpisode?.let(onEpisodeChange) },
                onPreviousEpisode = episodeList.lastOrNull { it.number < episode.number }?.let { previous -> { onEpisodeChange(previous) } },
                onNextEpisode = episodeList.firstOrNull { it.number > episode.number }?.let { next -> { onEpisodeChange(next) } }
            )
        }

        if (!fullscreen && playbackEnded && autoNext && !cancelNext && followingEpisode != null) {
            Row(Modifier.fillMaxWidth().background(SurfaceOne).padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Следующая серия через ${nextCountdown} с", modifier = Modifier.weight(1f), fontSize = 12.sp)
                TextButton(onClick = { cancelNext = true }) { Text("Отмена") }
                TextButton(onClick = { onEpisodeChange(followingEpisode) }) { Text("Перейти") }
            }
        }
        if (!fullscreen) PlayerEpisodes(
            title = anime.title, current = episode, episodes = episodeList,
            loading = loadingEpisodes, error = episodeError,
            positions = remember(episodeList, episode.number) {
                episodeList.associate { it.number to store.position(anime.id, it.number) }
            },
            onSelect = onEpisodeChange,
            onRetry = { source.invalidate(anime.id); episodeRetry++ },
            modifier = Modifier.fillMaxWidth().weight(1f), synopsis = anime.synopsis,
            favorite = favorite, onFavorite = { favorite = store.toggleFavorite(anime.id) },
            completed = episodeList.filter { store.isCompleted(anime.id, it.number) }.map { it.number }.toSet(),
            autoNext = autoNext, onAutoNextChange = { autoNext = it; store.setAutoNext(it) }
        )
    }
}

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
    onPlayNextNow: () -> Unit = {},
    onPreviousEpisode: (() -> Unit)? = null,
    onNextEpisode: (() -> Unit)? = null,
    onFirstFrame: () -> Unit = {}
) {
    val context = LocalContext.current
    var playbackError by remember(stream.url) { mutableStateOf<String?>(null) }
    val latestFailure by rememberUpdatedState(onStreamFailed)
    val latestReady by rememberUpdatedState(onReady)
    val latestEnded by rememberUpdatedState(onEnded)
    val latestFirstFrame by rememberUpdatedState(onFirstFrame)
    val lifecycleOwner = LocalLifecycleOwner.current

    val subtitleConfigs = remember(stream.subtitles) {
        stream.subtitles.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                .setMimeType(sub.mimeType)
                .setLanguage(sub.language)
                .setLabel(sub.label)
                .setSelectionFlags(if (normalizeSubtitleLanguage(sub.language, sub.label) == "en")
                    C.SELECTION_FLAG_DEFAULT else 0)
                .build()
        }
    }

    val exo = remember(animeId, episodeNumber, stream.url) {
        val selector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguages(store.audioLanguage(), "ja", "jpn")
                .setPreferredTextLanguages(store.subtitleLanguage(), "en", "eng")
                .setSelectUndeterminedTextLanguage(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, store.subtitleLanguage() == "off")
                .build()
        }
        val http = OkHttpDataSource.Factory(Http.playbackClient)
            .setUserAgent("Mozilla/5.0 (Android; AnimeFlow)")
            .setDefaultRequestProperties(mapOf("Referer" to stream.referer, "Origin" to stream.origin))
        ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setLoadControl(DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 45_000, 1_000, 2_500).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build().apply {
                // External KAA WebVTT must be merged with the HLS media item.
                // If the server provides embedded HLS subtitle renditions,
                // Media3 will expose those separately in currentTracks.
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(stream.url)
                        .setMimeType(if (stream.format == "dash")
                            MimeTypes.APPLICATION_MPD else MimeTypes.APPLICATION_M3U8)
                        .setSubtitleConfigurations(subtitleConfigs)
                        .build()
                )
                prepare()
                val last = store.position(animeId, episodeNumber)
                if (last > 0L) seekTo(last)
                setPlaybackSpeed(store.playbackSpeed())
                playWhenReady = true
            }
    }

    LaunchedEffect(exo, subtitleConfigs) {
        val item = exo.currentMediaItem
        if (item != null && item.localConfiguration?.subtitleConfigurations != subtitleConfigs) {
            // A faster API can return the same video URL without its subtitles.
            // Add the later metadata without replacing the player or losing position.
            val position = exo.currentPosition
            exo.setMediaItem(item.buildUpon().setSubtitleConfigurations(subtitleConfigs).build(), position)
            exo.prepare()
        }
    }

    var isPlaying by remember(exo) { mutableStateOf(exo.isPlaying) }
    var controlsVisible by remember(exo) { mutableStateOf(true) }
    var playbackState by remember(exo) { mutableIntStateOf(exo.playbackState) }
    var playWhenReady by remember(exo) { mutableStateOf(exo.playWhenReady) }
    var positionMs by remember(exo) { mutableLongStateOf(exo.currentPosition) }
    var durationMs by remember(exo) { mutableLongStateOf(exo.duration.coerceAtLeast(0)) }
    var bufferedPositionMs by remember(exo) { mutableLongStateOf(0) }
    var videoHeight by remember(exo) { mutableIntStateOf(0) }
    var controlInteraction by remember(exo) { mutableIntStateOf(0) }
    var scrubbing by remember(exo) { mutableStateOf(false) }
    var resumeOnStart by remember(exo) { mutableStateOf(false) }
    DisposableEffect(exo, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    resumeOnStart = exo.playWhenReady
                    exo.pause()
                    if (exo.currentPosition > 0 && exo.playbackState != Player.STATE_ENDED)
                        store.save(animeId, episodeNumber, exo.currentPosition)
                }
                Lifecycle.Event.ON_START -> if (resumeOnStart) { exo.play(); resumeOnStart = false }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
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
                if (exo.currentPosition > 0) store.save(animeId, episodeNumber, exo.currentPosition)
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
                    store.markCompleted(animeId, episodeNumber)
                    latestEnded()
                }
            }
        }
        exo.addListener(listener)
        listener.onTracksChanged(exo.currentTracks)
        onDispose {
            if (exo.playbackState != Player.STATE_ENDED && exo.currentPosition > 0L) {
                store.save(animeId, episodeNumber, exo.currentPosition)
            }
            exo.removeListener(listener)
            exo.release()
        }
    }

    LaunchedEffect(exo) {
        while (true) {
            delay(4000)
            if (exo.isPlaying && exo.currentPosition > 0L) {
                store.save(animeId, episodeNumber, exo.currentPosition)
            }
        }
    }

    LaunchedEffect(exo) {
        while (true) {
            positionMs = exo.currentPosition.coerceAtLeast(0)
            durationMs = exo.duration.coerceAtLeast(0)
            bufferedPositionMs = exo.bufferedPosition.coerceAtLeast(0)
            videoHeight = exo.videoFormat?.height?.coerceAtLeast(0) ?: 0
            delay(300)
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
                    subtitleView?.setApplyEmbeddedStyles(true)
                    // Only video/subtitles belong to PlayerView. All visual controls
                    // and the loading state are rendered using the Compose theme.
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = {
                it.player = exo
                it.keepScreenOn = isPlaying
                // Default-position captions remain above the themed seek controls.
                it.subtitleView?.setBottomPaddingFraction(if (controlsVisible || settingsMenu) { if (fullscreen) .18f else .32f } else .08f)
                it.subtitleView?.setFractionalTextSize(.052f * subtitleSize / 100f)
            }
        )
        PlayerGestureSurface(
            canSeek = durationMs > 0 && exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM),
            onTap = { controlsVisible = if (isPlaying) !controlsVisible else true; controlInteraction++ },
            onSkip = { delta ->
                val target = (exo.currentPosition + delta).coerceIn(0, durationMs.coerceAtLeast(0))
                exo.seekTo(target); positionMs = target; controlInteraction++
            }, onHoldSpeed = { held ->
                if (held != temporarySpeed) {
                    temporarySpeed = held
                    exo.setPlaybackSpeed(if (held) 2f else speed)
                }
            }, modifier = Modifier.fillMaxSize())
        androidx.compose.animation.AnimatedVisibility(visible = controlsVisible || settingsMenu,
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
                    if (playbackState == Player.STATE_ENDED) { exo.seekTo(0); exo.play() }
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
                settings = {
            Box {
            PlayerIconButton(Icons.Default.Settings, "Настройки плеера", onClick = {
                interact(); settingsSection = "root"; settingsMenu = true
            })
            if (settingsMenu) ModalBottomSheet(
                onDismissRequest = { settingsMenu = false }, sheetState = settingsSheet,
                containerColor = SurfaceOne, contentColor = Color.White
            ) {
                Column(Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()).navigationBarsPadding()) {
                Text(when (settingsSection) {
                    "servers" -> "Серверы воспроизведения"
                    "subs" -> "Субтитры"
                    "quality" -> "Качество видео"
                    "audio" -> "Аудиодорожка"
                    "speed" -> "Скорость воспроизведения"
                    "captionStyle" -> "Размер субтитров"
                    else -> "Настройки плеера"
                }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                if (settingsSection == "root") {
                    DropdownMenuItem(
                        text = { Text("Сервер · ${stream.server}") },
                        leadingIcon = { Icon(Icons.Default.Dns, null) },
                        onClick = { settingsSection = "servers" },
                        enabled = availableServers.size > 1
                    )
                    DropdownMenuItem(
                        text = { Text("Субтитры · " +
                            if (stream.hardSub) "Встроенные в видео" else if (textDisabled) "Выкл." else if (subtitles.isNotEmpty()) "Доступны" else "Не найдены") },
                        leadingIcon = { Icon(Icons.Default.Subtitles, null) },
                        onClick = { settingsSection = "subs" }
                    )
                    DropdownMenuItem(
                        text = { Text("Качество · $qualityLabel") },
                        leadingIcon = { Icon(Icons.Default.HighQuality, null) },
                        onClick = { settingsSection = "quality" }
                    )
                    DropdownMenuItem(
                        text = { Text("Аудио · ${audios.size} дорожек") },
                        leadingIcon = { Icon(Icons.Default.Language, null) },
                        onClick = { settingsSection = "audio" }
                    )
                    DropdownMenuItem(
                        text = { Text("Размер субтитров · ${subtitleSize}%") },
                        leadingIcon = { Icon(Icons.Default.FormatSize, null) },
                        onClick = { settingsSection = "captionStyle" }
                    )
                    DropdownMenuItem(
                        text = { Text("Скорость · ${speed}x") },
                        leadingIcon = { Icon(Icons.Default.Speed, null) },
                        onClick = { settingsSection = "speed" }
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text("Назад к настройкам") },
                        leadingIcon = { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) },
                        onClick = { settingsSection = "root" }
                    )
                    HorizontalDivider()
                    when (settingsSection) {
                        "servers" -> {
                            availableServers.forEach { candidate ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(candidate.server, maxLines = 1)
                                            Text(
                                                candidate.latencyMs?.let { "$it мс" }
                                                    ?: "Скорость не определена",
                                                color = Muted, fontSize = 11.sp
                                            )
                                        }
                                    },
                                    trailingIcon = {
                                        if (stream.url == candidate.url)
                                            Icon(Icons.Default.Check, null)
                                    },
                                    onClick = {
                                        settingsMenu = false
                                        if (stream.url != candidate.url) {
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
                                    if (textDisabled) Icon(Icons.Default.Check, null)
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
                                            Icon(Icons.Default.Check, null)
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
                                    if (qualityLabel == "Авто") Icon(Icons.Default.Check, null)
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
                                        if (qualityLabel == quality.label) Icon(Icons.Default.Check, null)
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
                                            Icon(Icons.Default.Check, null)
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
                                    trailingIcon = { if (subtitleSize == value) Icon(Icons.Default.Check, null) },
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
                                        if (speed == value) Icon(Icons.Default.Check, null)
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
                color = SurfaceOne, shape = RoundedCornerShape(12.dp)) {
                Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Следующая серия через ${autoNextRemaining} с",
                        modifier = Modifier.weight(1f), fontSize = 13.sp)
                    TextButton(onClick = onCancelAutoNext) { Text("Отмена") }
                    TextButton(onClick = onPlayNextNow) { Text("Смотреть") }
                }
            }
        }
        if (!fullscreen) Row(Modifier.fillMaxWidth().clickable {
            interact(); settingsSection = "servers"; settingsMenu = true
        }.padding(horizontal = 12.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Dns, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
            Text(stream.server, Modifier.weight(1f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val selectedAudio = audios.firstOrNull { it.group.isTrackSelected(it.index) }
            val info = listOfNotNull(videoHeight.takeIf { it > 0 }?.let { "${it}p" },
                selectedAudio?.language?.takeIf { it.isNotBlank() }?.uppercase(),
                if (stream.hardSub) "Встроенные субтитры" else if (selectedSubtitle != null && !textDisabled) selectedSubtitle.label else "Субтитры: выкл.")
            Text(info.joinToString(" · "), fontSize = 11.sp, color = Muted,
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

