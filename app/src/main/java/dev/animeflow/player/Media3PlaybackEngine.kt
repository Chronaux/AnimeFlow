package dev.animeflow.player

import android.content.Context
import android.net.Uri
import androidx.media3.common.*
import androidx.media3.datasource.HttpDataSource
import android.net.ConnectivityManager
import android.os.SystemClock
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
    fun resumed(pausedMs: Long) {}
    fun progress(position: Long, duration: Long, buffered: Long, speed: Float, playing: Boolean,
        unmetered: Boolean, endingStart: Long?) {}
    fun rebuffer(stream: StreamInfo, elapsed: Long) {}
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
    private var malId: Int? = null
    private val skips = EpisodeSkips(scope)
    internal val intervals = skips.intervals
    private var pausedAt: Long? = null
    private var revision = -1
    private var foreground = true
    private var resumeWanted = false
    private var sessionVolume = 1f
    private var saving: Job? = null
    private val network = app.getSystemService(ConnectivityManager::class.java)
    private var bufferingAt = 0L
    private var started = false
    private fun updateSkips(exo: ExoPlayer) {
        val profile = store.snapshot.value.profile
        skips.update(malId, episode, exo.duration, profile.useAniSkip)
        if (exo.isPlaying && exo.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
            skips.autoTarget(exo.currentPosition, exo.duration, profile)?.let { exo.seekTo(it) }
        }
    }
    private fun unmetered() = runCatching {
        network != null && !network.isActiveNetworkMetered &&
            network.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }.getOrDefault(false)
    private fun startSaving() {
        if (saving?.isActive == true) return
        saving = scope.launch {
            var ticks = 0
            while (isActive) {
                delay(1000)
                val exo = player.value ?: continue
                if (!foreground) continue
                updateSkips(exo)
                val playing = exo.isPlaying
                if (playing && ++ticks % 4 == 0) save()
                val ending = skips.endingStart
                val nearEnd = shouldPrepare(exo.currentPosition, exo.duration, exo.bufferedPosition,
                    exo.playbackParameters.speed, ending)
                events.progress(exo.currentPosition, exo.duration, exo.bufferedPosition,
                    exo.playbackParameters.speed, playing, nearEnd && playing && unmetered(), ending)
                if (exo.playbackState != Player.STATE_BUFFERING || !exo.playWhenReady) {
                    bufferingAt = 0L
                    continue
                }
                val now = SystemClock.elapsedRealtime()
                if (bufferingAt == 0L) bufferingAt = now
                if (now - bufferingAt >= (if (started) 10_000L else 16_000L)) {
                    bufferingAt = 0L
                    save()
                    stream?.let { events.failed(it, PlaybackFailureKind.NETWORK) }
                }
            }
        }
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

    fun play(animeId: Int, episode: Int, stream: StreamInfo, revision: Int = 0, malId: Int? = null) {
        val old = player.value
        this.malId = malId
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
        if (!sameEpisode) skips.clear()
        val wanted = if (sameEpisode && old != null) (if (foreground) old.playWhenReady else resumeWanted) else true
        releasePlayer()
        pausedAt = if (wanted && foreground) null else SystemClock.elapsedRealtime()
        this.animeId = animeId; this.episode = episode; this.stream = stream; this.revision = revision
        val selector = DefaultTrackSelector(app).apply {
            parameters = buildUponParameters().setPreferredAudioLanguages(store.audioLanguage(), "ja", "jpn")
                .setPreferredTextLanguages(store.subtitleLanguage(), "en", "eng")
                .setSelectUndeterminedTextLanguage(false)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, store.subtitleLanguage() == "off").build()
        }
        val http = SegmentCache.factory(stream)
        val wifi = unmetered()
        bufferingAt = 0L
        started = false
        val exo = ExoPlayer.Builder(app).setTrackSelector(selector)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true).setSeekBackIncrementMs(10_000).setSeekForwardIncrementMs(10_000)
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(
                if (wifi) 18_000 else 12_000, if (wifi) 48_000 else 26_000, 1_000, if (wifi) 2_000 else 3_000).build())
            .setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
        exo.addListener(object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (player.value !== exo) return
                val now = SystemClock.elapsedRealtime()
                if (!playWhenReady) pausedAt = now else {
                    val since = pausedAt ?: return
                    pausedAt = null
                    if (foreground && exo.playbackState != Player.STATE_ENDED) events.resumed(now - since)
                }
            }
            override fun onRenderedFirstFrame() { if (player.value === exo) events.firstFrame() }
            override fun onPlaybackStateChanged(state: Int) {
                if (player.value !== exo) return
                if (state == Player.STATE_READY) {
                    if (started && bufferingAt > 0L) events.rebuffer(stream, SystemClock.elapsedRealtime() - bufferingAt)
                    started = true
                    bufferingAt = 0L
                    if (foreground) skips.update(malId, episode, exo.duration, store.snapshot.value.profile.useAniSkip)
                    events.ready()
                }
                if (state == Player.STATE_BUFFERING && exo.playWhenReady) bufferingAt = SystemClock.elapsedRealtime()
                if (state == Player.STATE_ENDED) { skips.replay(); store.markCompleted(animeId, episode); events.ended() }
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
        bufferingAt = 0L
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
    fun stopFailed() {
        val current = player.value ?: return
        if (current.playbackState != Player.STATE_IDLE) {
            save()
            current.stop()
        }
    }
    fun clear() { releasePlayer(); stream = null; revision = -1; skips.clear(); saving?.cancel(); saving = null }
    fun close() { clear() }
}
