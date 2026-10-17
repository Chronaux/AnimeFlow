package dev.animeflow.player

import android.net.Uri
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.compose.foundation.background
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
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.DefaultHttpDataSource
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

@Composable
fun PlayerPage(
    modifier: Modifier,
    anime: Anime,
    show: KaaShow,
    episode: Episode,
    source: KaaSource,
    store: WatchStore,
    onBack: () -> Unit
) {
    var stream by remember(show.slug, episode.slug) { mutableStateOf<StreamInfo?>(null) }
    var error by remember(show.slug, episode.slug) { mutableStateOf<String?>(null) }
    var pending by remember(show.slug, episode.slug) { mutableStateOf(true) }
    var fullscreen by remember(show.slug, episode.slug) { mutableStateOf(false) }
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

    LaunchedEffect(show.slug, episode.slug) {
        pending = true
        stream = null
        error = null
        try {
            stream = source.stream(show, episode)
        } catch (e: Exception) {
            error = e.message ?: "Поток недоступен"
        } finally {
            pending = false
        }
    }

    Column(modifier.fillMaxSize().background(PageBg)) {
        if (!fullscreen) Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад")
            }
            Column(Modifier.weight(1f)) {
                Text("Серия ${episode.number}", fontWeight = FontWeight.Bold)
                Text(anime.title, color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            Text("JP · EN SUB", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }

        when {
            pending -> Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne),
                contentAlignment = Alignment.Center
            ) { CircularProgressIndicator() }

            error != null -> {
                Box(
                    Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Не удалось получить видео", color = Color.White)
                }
                Text(
                    error.orEmpty(), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(18.dp)
                )
            }
            stream != null -> EmbeddedPlayer(
                stream!!, anime.id, episode.number, store,
                fullscreen = fullscreen, onToggleFullscreen = { fullscreen = !fullscreen }
            )
        }

        if (!fullscreen) Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text(anime.title, fontWeight = FontWeight.Bold, fontSize = 20.sp)
            Spacer(Modifier.height(5.dp))
            Text(
                "Серия ${episode.number}${episode.title.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                color = Muted, fontSize = 13.sp
            )
            Spacer(Modifier.height(16.dp))
            HorizontalDivider(color = SurfaceOne)
            Spacer(Modifier.height(12.dp))
            Text("Источник: ${stream?.server ?: "KAA"}", color = Muted, fontSize = 12.sp)
            Text(
                "Японская дорожка и английские субтитры выбираются при наличии. " +
                    "Качество и дорожки меняются под видео, без перезапуска серии.",
                color = Muted, fontSize = 12.sp
            )
        }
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

@Composable
private fun EmbeddedPlayer(
    stream: StreamInfo,
    animeId: Int,
    episodeNumber: Int,
    store: WatchStore,
    fullscreen: Boolean,
    onToggleFullscreen: () -> Unit
) {
    val context = LocalContext.current
    var playbackError by remember(stream.url) { mutableStateOf<String?>(null) }

    val exo = remember(stream.url, stream.subtitles) {
        val selector = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguages("ja", "jpn")
                .setPreferredTextLanguages("en", "eng")
                .setSelectUndeterminedTextLanguage(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .build()
        }
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Android; AnimeFlow/0.1.4)")
            .setDefaultRequestProperties(
                mapOf("Referer" to stream.referer, "Origin" to stream.origin)
            )
            .setAllowCrossProtocolRedirects(false)
        ExoPlayer.Builder(context)
            .setTrackSelector(selector)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build().apply {
                // External KAA WebVTT must be merged with the HLS media item.
                // If the server provides embedded HLS subtitle renditions,
                // Media3 will expose those separately in currentTracks.
                val subs = stream.subtitles.map { sub ->
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                        .setMimeType(MimeTypes.TEXT_VTT)
                        .setLanguage(sub.language)
                        .setLabel(sub.label)
                        .setSelectionFlags(
                            if (sub.language.startsWith("en", ignoreCase = true))
                                C.SELECTION_FLAG_DEFAULT else 0
                        )
                        .build()
                }
                setMediaItem(
                    MediaItem.Builder()
                        .setUri(stream.url)
                        .setMimeType(MimeTypes.APPLICATION_M3U8)
                        .setSubtitleConfigurations(subs)
                        .build()
                )
                prepare()
                val last = store.position(animeId, episodeNumber)
                if (last > 0L) seekTo(last)
                playWhenReady = true
            }
    }

    var currentTracks by remember(exo) { mutableStateOf(exo.currentTracks) }
    var touchedSubtitles by remember(exo) { mutableStateOf(false) }
    var textDisabled by remember(exo) { mutableStateOf(false) }
    var qualityLabel by remember(exo) { mutableStateOf("Авто") }
    var decodedHeight by remember(exo) { mutableIntStateOf(0) }
    var audioLabel by remember(exo) { mutableStateOf("Японский · авто") }
    var subtitleLabel by remember(exo) { mutableStateOf("English · авто") }
    var subMenu by remember(exo) { mutableStateOf(false) }
    var qualityMenu by remember(exo) { mutableStateOf(false) }
    var audioMenu by remember(exo) { mutableStateOf(false) }

    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = "Ошибка воспроизведения: ${error.errorCodeName}"
            }

            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                decodedHeight = videoSize.height
            }

            override fun onTracksChanged(tracks: Tracks) {
                currentTracks = tracks
                // KAA's external subtitle is sometimes not auto-selected by
                // track selection heuristics. Select the English track explicitly,
                // but never override a viewer's own choice (including OFF).
                if (!touchedSubtitles) {
                    val english = tracksOf(tracks, C.TRACK_TYPE_TEXT).firstOrNull(::isEnglish)
                    if (english != null &&
                        !english.group.isTrackSelected(english.index)) {
                        selectTrack(exo, C.TRACK_TYPE_TEXT, english)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    store.save(animeId, episodeNumber, 0L)
                }
            }
        }
        exo.addListener(listener)
        listener.onTracksChanged(exo.currentTracks)
        onDispose {
            if (exo.playbackState != Player.STATE_ENDED) {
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
                    useController = true
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setKeepContentOnPlayerReset(true)
                    // PlayerView also renders SubtitleView over the video.
                    subtitleView?.setApplyEmbeddedStyles(true)
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { it.player = exo }
        )
        IconButton(
            onClick = onToggleFullscreen,
            modifier = Modifier.align(Alignment.TopEnd)
                .padding(9.dp)
                .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(11.dp))
        ) {
            Icon(
                if (fullscreen) Icons.Default.FullscreenExit else Icons.Default.Fullscreen,
                contentDescription = if (fullscreen) "Выйти из полного экрана" else "Во весь экран",
                tint = Color.White
            )
        }
        }

        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                OutlinedButton(
                    onClick = { subMenu = true },
                    contentPadding = PaddingValues(horizontal = 11.dp)
                ) {
                    Icon(Icons.Default.Subtitles, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Субтитры", fontSize = 12.sp)
                }
                DropdownMenu(expanded = subMenu, onDismissRequest = { subMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Выкл.") },
                        trailingIcon = {
                            if (textDisabled) Icon(Icons.Default.Check, null)
                        },
                        onClick = {
                            touchedSubtitles = true
                            textDisabled = true
                            subtitleLabel = "Выкл."
                            exo.trackSelectionParameters =
                                exo.trackSelectionParameters.buildUpon()
                                    .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                            subMenu = false
                        }
                    )
                    if (subtitles.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Дорожки не найдены") },
                            enabled = false,
                            onClick = {}
                        )
                    }
                    subtitles.forEach { sub ->
                        DropdownMenuItem(
                            text = { Text(sub.label) },
                            trailingIcon = {
                                if (!textDisabled && selectedSubtitle?.group == sub.group &&
                                    selectedSubtitle.index == sub.index) {
                                    Icon(Icons.Default.Check, null)
                                }
                            },
                            onClick = {
                                touchedSubtitles = true
                                textDisabled = false
                                subtitleLabel = sub.label
                                selectTrack(exo, C.TRACK_TYPE_TEXT, sub)
                                subMenu = false
                            }
                        )
                    }
                }
            }

            Box {
                OutlinedButton(
                    onClick = { qualityMenu = true },
                    contentPadding = PaddingValues(horizontal = 11.dp)
                ) {
                    Icon(Icons.Default.HighQuality, null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Качество", fontSize = 12.sp)
                }
                DropdownMenu(expanded = qualityMenu, onDismissRequest = { qualityMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Авто · адаптивное") },
                        trailingIcon = {
                            if (qualityLabel == "Авто") Icon(Icons.Default.Check, null)
                        },
                        onClick = {
                            exo.trackSelectionParameters =
                                exo.trackSelectionParameters.buildUpon()
                                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO).build()
                            qualityLabel = "Авто"
                            qualityMenu = false
                        }
                    )
                    if (videos.isEmpty()) {
                        DropdownMenuItem(
                            text = { Text("Ожидаем список качеств") },
                            enabled = false,
                            onClick = {}
                        )
                    }
                    videos.forEach { quality ->
                        DropdownMenuItem(
                            text = { Text(quality.label) },
                            trailingIcon = {
                                if (qualityLabel == quality.label) Icon(Icons.Default.Check, null)
                            },
                            onClick = {
                                selectTrack(exo, C.TRACK_TYPE_VIDEO, quality)
                                qualityLabel = quality.label
                                qualityMenu = false
                            }
                        )
                    }
                }
            }

            if (audios.size > 1) {
                Box {
                    OutlinedButton(
                        onClick = { audioMenu = true },
                        contentPadding = PaddingValues(horizontal = 10.dp)
                    ) {
                        Icon(Icons.Default.Language, null, modifier = Modifier.size(17.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Аудио", fontSize = 12.sp)
                    }
                    DropdownMenu(expanded = audioMenu, onDismissRequest = { audioMenu = false }) {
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
                                    audioLabel = audio.label
                                    audioMenu = false
                                }
                            )
                        }
                    }
                }
            }
        }

        if (!fullscreen) {
        val hasEnglish = subtitles.any(::isEnglish)
        val trackMessage = when {
            subtitles.isEmpty() && stream.subtitles.isEmpty() ->
                "Дорожки не извлечены. ${stream.extractionNote.ifBlank {
                    "KAA мог предоставить субтитры отдельно от HLS."
                }}"
            subtitles.isEmpty() ->
                "KAA предоставил ${stream.subtitles.size} дорожек WebVTT, но плеер их не загрузил. " +
                    "Возможно, CDN отказал в доступе к файлам субтитров."
            textDisabled -> "Субтитры выключены"
            hasEnglish -> "English subtitles · ${if (selectedSubtitle != null) selectedSubtitle.label else subtitleLabel}"
            else -> "Доступны субтитры, но английской дорожки среди них нет."
        }
        Text(
            trackMessage,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            color = Muted, fontSize = 12.sp
        )
        if (videos.isNotEmpty()) {
            Text(
                "Выбрано: ${if (qualityLabel == "Авто") "Авто" else qualityLabel}" +
                    " · фактически: ${if (decodedHeight > 0) "${decodedHeight}p" else "определяется"}" +
                    " · вариантов: ${videos.size}",
                color = Muted, fontSize = 11.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 3.dp)
            )
        }
        if (playbackError != null) {
            Text(
                playbackError.orEmpty(),
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp),
                fontSize = 12.sp
            )
        }
        } // Only display the diagnostics below video in portrait mode.
    }
}
