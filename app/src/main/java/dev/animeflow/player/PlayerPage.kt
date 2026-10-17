package dev.animeflow.player

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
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
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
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
fun PlayerPage(modifier: Modifier, anime: Anime, show: KaaShow, episode: Episode,
    source: KaaSource, store: WatchStore, onBack: () -> Unit) {
    var stream by remember(show.slug, episode.slug) { mutableStateOf<StreamInfo?>(null) }
    var error by remember(show.slug, episode.slug) { mutableStateOf<String?>(null) }
    var pending by remember(show.slug, episode.slug) { mutableStateOf(true) }
    LaunchedEffect(show.slug, episode.slug) {
        pending = true; error = null
        try { stream = source.stream(show, episode) }
        catch (e: Exception) { error = e.message ?: "Поток недоступен" }
        finally { pending = false }
    }
    Column(modifier.fillMaxSize().background(PageBg)) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
            Column(Modifier.weight(1f)) {
                Text("Серия ${episode.number}", fontWeight = FontWeight.Bold)
                Text(anime.title, color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            Text("JP · EN SUB", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        when {
            pending -> Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne),
                contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            error != null -> {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(SurfaceOne),
                    contentAlignment = Alignment.Center) {
                    Text("Не удалось получить видео", color = Color.White)
                }
                Text(error.orEmpty(), color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(18.dp))
            }
            stream != null -> EmbeddedPlayer(stream!!, anime.id, episode.number, store)
        }
        Column(Modifier.padding(20.dp)) {
            Text(anime.title, fontWeight = FontWeight.Bold, fontSize = 21.sp)
            Spacer(Modifier.height(5.dp))
            Text("Серия ${episode.number}${episode.title.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                color = Muted, fontSize = 13.sp)
            Spacer(Modifier.height(22.dp))
            Text("Язык и субтитры", fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(7.dp))
            Text(if (stream?.subtitles?.any { it.language.startsWith("en") } == true)
                "Английские WebVTT-субтитры обнаружены и подключены. Приоритет аудио: японский. " +
                    "Встроенные в видео субтитры изменить нельзя."
            else
                "Внешние английские субтитры не обнаружены. Возможно, сайт изменил плеер. " +
                    "Проверь наличие субтитров непосредственно в HLS-потоке.",
                color = Muted, fontSize = 13.sp, lineHeight = 20.sp)
            Spacer(Modifier.height(18.dp))
            HorizontalDivider(color = SurfaceOne)
            Spacer(Modifier.height(15.dp))
            Text("Источник: ${stream?.server ?: "KAA"}", color = Muted, fontSize = 12.sp)
            Text("Реклама сайта не загружается: используется собственный видеоплеер.",
                color = Muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun EmbeddedPlayer(stream: StreamInfo, animeId: Int, episodeNumber: Int, store: WatchStore) {
    val context = LocalContext.current
    var playbackError by remember(stream.url) { mutableStateOf<String?>(null) }
    val exo = remember(stream.url) {
        val tracks = DefaultTrackSelector(context).apply {
            parameters = buildUponParameters()
                .setPreferredAudioLanguages("ja", "jpn")
                .setPreferredTextLanguages("en", "eng")
                .setSelectUndeterminedTextLanguage(true)
                .build()
        }
        // Both headers: manifest uses Referer; KAA segment/subtitle CDNs require Origin.
        val http = DefaultHttpDataSource.Factory()
            .setUserAgent("Mozilla/5.0 (Android; AnimeFlow/0.1)")
            .setDefaultRequestProperties(mapOf("Referer" to stream.referer, "Origin" to stream.origin))
            .setAllowCrossProtocolRedirects(false)
        ExoPlayer.Builder(context)
            .setTrackSelector(tracks)
            .setMediaSourceFactory(DefaultMediaSourceFactory(http))
            .build().apply {
                val englishSubs = stream.subtitles.filter { it.language.startsWith("en", ignoreCase = true) }
                    .map { sub ->
                        MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                            .setMimeType(MimeTypes.TEXT_VTT)
                            .setLanguage("en")
                            .setLabel(sub.label)
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build()
                    }
                setMediaItem(MediaItem.Builder().setUri(stream.url)
                    .setMimeType(MimeTypes.APPLICATION_M3U8)
                    .setSubtitleConfigurations(englishSubs).build())
                prepare()
                val last = store.position(animeId, episodeNumber)
                if (last > 0) seekTo(last)
                playWhenReady = true
            }
    }
    DisposableEffect(exo) {
        val listener = object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                playbackError = "Ошибка воспроизведения: ${error.errorCodeName}. " +
                    "Проверь доступность потока и поддержку заголовков CDN."
            }
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) store.save(animeId, episodeNumber, 0L)
            }
        }
        exo.addListener(listener)
        onDispose {
            if (exo.playbackState != Player.STATE_ENDED) store.save(animeId, episodeNumber, exo.currentPosition)
            exo.removeListener(listener)
            exo.release()
        }
    }
    LaunchedEffect(exo) {
        while (true) {
            delay(4000)
            if (exo.isPlaying && exo.currentPosition > 0) store.save(animeId, episodeNumber, exo.currentPosition)
        }
    }
    Column {
        AndroidView(factory = { c ->
            PlayerView(c).apply {
                player = exo
                useController = true
                setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                setKeepContentOnPlayerReset(true)
            }
        }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
            update = { it.player = exo })
        if (playbackError != null) {
            Text(playbackError.orEmpty(), color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(16.dp), fontSize = 12.sp)
        }
    }
}
