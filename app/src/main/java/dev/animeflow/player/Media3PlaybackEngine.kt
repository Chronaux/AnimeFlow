package dev.animeflow.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import dev.animeflow.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

interface PlaybackEvents {
    fun ready() {}
    fun ended() {}
    fun failed(stream: StreamInfo, kind: PlaybackFailureKind) {}
    fun firstFrame() {}
}

/** Owns native resources independently of Compose and the Activity's video surface. Main-thread only. */
class Media3PlaybackEngine(context: Context, private val store: WatchStore,
    private val scope: CoroutineScope, private val events: PlaybackEvents = object : PlaybackEvents {}) {
    private val app = context.applicationContext
    private val mutablePlayer = MutableStateFlow<ExoPlayer?>(null)
    val player = mutablePlayer.asStateFlow()
    private var stream: StreamInfo? = null
    private var animeId = 0
    private var episode = 0
    private var revision = -1
    private var foreground = true
    private var resumeWanted = false
    private var sessionVolume = 1f
    private var saving: Job? = null
    private fun startSaving() {
        if (saving?.isActive == true) return
        saving = scope.launch { while (isActive) { delay(4000); if (player.value?.isPlaying == true) save() } }
    }
    private fun item(stream: StreamInfo): MediaItem = MediaItem.Builder().setUri(stream.url)
        .setMimeType(when (stream.format) {
            "mp4" -> MimeTypes.VIDEO_MP4
            "dash" -> MimeTypes.APPLICATION_MPD
            else -> MimeTypes.APPLICATION_M3U8
        })
        .setSubtitleConfigurations(stream.subtitles.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url)).setMimeType(sub.mimeType)
                .setLanguage(sub.language).setLabel(sub.label)
                .setSelectionFlags(if (normalizeSubtitleLanguage(sub.language, sub.label) == "en") C.SELECTION_FLAG_DEFAULT else 0).build()
        }).build()

    fun play(animeId: Int, episode: Int, stream: StreamInfo, revision: Int = 0) {
        val old = player.value
        if (this.animeId == animeId && this.episode == episode && this.stream?.key == stream.key && this.revision == revision && old != null) {
            if (this.stream?.subtitles != stream.subtitles) {
                val position = old.currentPosition
                val wasPlaying = old.playWhenReady
                old.setMediaItem(item(stream), position)
                old.prepare(); old.playWhenReady = wasPlaying
            }
            this.stream = stream
            return
        }
        val sameEpisode = this.animeId == animeId && this.episode == episode
        val wanted = if (sameEpisode && old != null) (if (foreground) old.playWhenReady else resumeWanted) else true
        releasePlayer()
        this.animeId = animeId; this.episode = episode; this.stream = stream; this.revision = revision
        val selector = DefaultTrackSelector(app).apply {
            parameters = buildUponParameters().setPreferredAudioLanguages(store.audioLanguage(), "ja", "jpn")
                .setPreferredTextLanguages(store.subtitleLanguage(), "en", "eng")
                .setSelectUndeterminedTextLanguage(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, store.subtitleLanguage() == "off").build()
        }
        val http = OkHttpDataSource.Factory(Http.playbackClient)
            .setUserAgent("Mozilla/5.0 (Android; AnimeFlow)")
            .setDefaultRequestProperties(mapOf("Referer" to stream.referer, "Origin" to stream.origin))
        val exo = ExoPlayer.Builder(app).setTrackSelector(selector)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(15_000, 45_000, 1_000, 2_500).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
        exo.addListener(object : Player.Listener {
            override fun onRenderedFirstFrame() { if (player.value === exo) events.firstFrame() }
            override fun onPlaybackStateChanged(state: Int) {
                if (player.value !== exo) return
                if (state == Player.STATE_READY) events.ready()
                if (state == Player.STATE_ENDED) { store.markCompleted(animeId, episode); events.ended() }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (player.value !== exo) return
                save()
                var cause: Throwable? = error
                var response: Int? = null
                while (cause != null) {
                    if (cause is HttpDataSource.InvalidResponseCodeException) response = cause.responseCode
                    cause = cause.cause
                }
                val kind = when {
                    response == 401 || response == 403 -> PlaybackFailureKind.EXPIRED
                    error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT) -> PlaybackFailureKind.NETWORK
                    error.errorCode in listOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED) -> PlaybackFailureKind.DECODER
                    else -> PlaybackFailureKind.UNAVAILABLE
                }
                this@Media3PlaybackEngine.stream?.let { events.failed(it, kind) }
            }
        })
        startSaving()
        mutablePlayer.value = exo
        exo.setMediaItem(item(stream))
        val position = store.position(animeId, episode)
        if (position > 0) exo.seekTo(position)
        exo.volume = sessionVolume
        exo.setPlaybackSpeed(store.playbackSpeed())
        if (!foreground) resumeWanted = wanted
        exo.playWhenReady = foreground && wanted
        exo.prepare()
    }
    fun save() {
        val exo = player.value ?: return
        if (exo.currentPosition > 0 && exo.playbackState != Player.STATE_ENDED)
            store.save(animeId, episode, exo.currentPosition)
    }
    fun onStop() {
        if (!foreground) return
        foreground = false
        resumeWanted = player.value?.playWhenReady ?: true
        player.value?.pause(); save()
    }
    fun onStart() {
        if (foreground) return
        foreground = true
        if (resumeWanted && player.value?.playbackState != Player.STATE_ENDED) player.value?.play()
        resumeWanted = false
    }
    private fun releasePlayer() {
        save()
        val old = player.value
        mutablePlayer.value = null
        if (old != null) sessionVolume = old.volume
        old?.release()
    }
    fun clear() { releasePlayer(); stream = null; revision = -1; saving?.cancel(); saving = null }
    fun close() { clear() }
}
