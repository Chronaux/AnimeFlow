package dev.animeflow.player

import dev.animeflow.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

enum class PlaybackPhase { IDLE, RESOLVING, CONNECTING, PLAYING, RECOVERING, FAILED }
enum class PlaybackFailureKind { NETWORK, EXPIRED, DECODER, UNAVAILABLE }
data class PlaybackRequest(val anime: Anime, val show: ProviderTitle, val episode: Episode)
data class PlaybackState(
    val request: PlaybackRequest? = null, val phase: PlaybackPhase = PlaybackPhase.IDLE,
    val stream: StreamInfo? = null, val servers: List<StreamInfo> = emptyList(),
    val error: String? = null, val revision: Int = 0,
    val episodes: List<Episode> = emptyList(), val loadingEpisodes: Boolean = false, val episodeError: String? = null,
    val ended: Boolean = false, val autoNext: Boolean = true, val nextCountdown: Int? = null,
    val scanningAll: Boolean = false, val pendingEpisode: Episode? = null
)

/** Session policy has no Compose, Context or ExoPlayer dependency. Calls are serialized on main. */
class PlaybackController(private val scope: CoroutineScope, private val sources: PlaybackSources,
    autoNext: Boolean = true, private val preferEnglish: () -> Boolean = { true }) {
    private val mutableState = MutableStateFlow(PlaybackState(autoNext = autoNext))
    val state = mutableState.asStateFlow()
    private var generation = 0L
    private var discovery: Job? = null
    private var episodeJob: Job? = null
    private var recovery: Job? = null
    private var preload: Job? = null
    private var fullScan: Job? = null
    private var prepared: Episode? = null
    private var prepareAgainAt = 0L
    private var connectedAt = 0L
    private var frameReported = false
    private var countdown: Job? = null
    private var sessionCheck: Job? = null
    private var qualityGrace: Job? = null
    private var discovering = false
    private val failed = HashSet<StreamKey>()
    private val retried = HashSet<StreamKey>()
    private val refreshed = HashSet<StreamKey>()
    private var recoveries = 0
    private var requireEnglish = false
    private var lastNetworkFailure = false
    private var reconnectPending = false
    private var nextCancelled = false
    private var foreground = true

    fun open(request: PlaybackRequest, force: Boolean = false, keepEnglish: Boolean = false) {
        if (!force && state.value.request == request && state.value.phase != PlaybackPhase.IDLE) return
        stopJobs(); generation++
        lastNetworkFailure = false
        reconnectPending = false
        prepared = null
        failed.clear(); retried.clear(); refreshed.clear(); recoveries = 0; requireEnglish = keepEnglish; nextCancelled = false
        mutableState.value = PlaybackState(request = request, phase = PlaybackPhase.RESOLVING,
            revision = if (force) state.value.revision else 0,
            autoNext = state.value.autoNext, loadingEpisodes = true)
        sources.registerTitle(request.anime.id, request.show)
        loadEpisodes()
        val epoch = generation
        discovering = true
        discovery = scope.launch {
            var failure: String? = null
            supervisorScope {
                launch {
                    try { sources.streams(request.show, request.episode) { accept(it, epoch) } }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (e: Exception) { failure = (e as? SourceException)?.failure?.message ?: "Не удалось получить поток выбранного источника" }
                }
                launch {
                    try { sources.alternatives(request.anime, request.episode.number, request.show.provider) { accept(it, epoch) } }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) { }
                }
            }
            if (epoch != generation) return@launch
            discovering = false
            if (state.value.stream == null && recovery?.isActive != true) {
                val last = state.value.servers.firstOrNull(::allowed)
                if (last != null && state.value.phase in listOf(PlaybackPhase.RESOLVING, PlaybackPhase.RECOVERING)) connect(last)
                else terminal(failure ?: "Нет доступного потока для этой серии с выбранными предпочтениями")
            }
        }
    }
    private suspend fun accept(candidates: List<StreamInfo>, epoch: Long) =
        withContext(scope.coroutineContext.minusKey(Job)) {
        sources.verifyStreams(candidates) { verified ->
            if (epoch == generation && state.value.phase != PlaybackPhase.IDLE) {
                val current = state.value.stream
                val servers = StreamRanking.rank(state.value.servers + verified, sources::score)
                val enriched = current?.let { old -> servers.firstOrNull { it.key == old.key } ?: old }
                mutableState.update { it.copy(servers = servers, stream = enriched) }
                if (current == null && state.value.phase in listOf(PlaybackPhase.RESOLVING, PlaybackPhase.RECOVERING)) {
                    chooseAutomatic(epoch)
                }
                if (!state.value.scanningAll && state.value.stream != null &&
                    servers.count { allowed(it) && StreamRanking.hasEnglish(it) && VideoQuality.tier(it.maxVideoHeight) == 2 } >= 3) {
                    discovery?.cancel()
                    discovering = false
                }
            }
        }
        Unit
    }
    /** Start the quality deadline at the first viable candidate, never reset it on later responses. */
    private fun chooseAutomatic(epoch: Long) {
        val best = state.value.servers.firstOrNull(::allowed) ?: return
        if (!discovering) { connect(best); return }
        // One deadline for both quality and subtitles, even if the first Full HD stream arrives late.
        if (VideoQuality.tier(best.maxVideoHeight) == 2 &&
            (StreamRanking.hasEnglish(best) || !preferEnglish() || state.value.phase == PlaybackPhase.RECOVERING)) {
            connect(best)
        } else if (qualityGrace?.isActive != true) {
            qualityGrace = scope.launch {
                delay(3000)
                if (canChoose(epoch)) state.value.servers.firstOrNull(::allowed)?.let(::connect)
            }
        }
    }

    private fun canChoose(epoch: Long) = generation == epoch && state.value.stream == null &&
        state.value.phase in listOf(PlaybackPhase.RESOLVING, PlaybackPhase.RECOVERING)

    private fun allowed(stream: StreamInfo) = stream.validUntil(System.currentTimeMillis()) > System.currentTimeMillis() &&
        stream.key !in failed && (!requireEnglish || StreamRanking.hasEnglish(stream))
    private fun connect(stream: StreamInfo) {
        lastNetworkFailure = false
        connectedAt = System.nanoTime()
        frameReported = false
        preload?.cancel()
        prepared = null
        sessionCheck?.cancel(); qualityGrace?.cancel()
        mutableState.update { it.copy(stream = stream, phase = PlaybackPhase.CONNECTING,
            error = null, ended = false, revision = it.revision + 1) }
    }
    fun select(stream: StreamInfo) {
        if (state.value.servers.none { it.key == stream.key }) return
        recovery?.cancel(); failed.remove(stream.key); retried.remove(stream.key); refreshed.remove(stream.key)
        requireEnglish = false; recoveries = 0
        connect(stream)
    }
    fun ready() {
        if (state.value.phase != PlaybackPhase.CONNECTING) return
        mutableState.update { it.copy(phase = PlaybackPhase.PLAYING) }
    }
    fun firstFrame() {
        val stream = state.value.stream ?: return
        if (!frameReported) {
            frameReported = true
            sources.report(stream, (System.nanoTime() - connectedAt) / 1_000_000)
        }
    }

    /** Called by the engine also in mini mode. Re-evaluate on every tick, including late pages. */
    fun progress(position: Long, duration: Long, buffered: Long, speed: Float, playing: Boolean,
        unmetered: Boolean, now: Long = System.nanoTime() / 1_000_000L, endingStart: Long? = null) {
        val request = state.value.request ?: return
        val next = state.value.episodes.consecutive(request.episode.number)
        if (!foreground || !playing || !unmetered || next == null ||
            !shouldPrepare(position, duration, buffered, speed, endingStart)) {
            if (preload?.isActive == true) { preload?.cancel(); prepared = null }
            return
        }
        if (next == prepared && (preload?.isActive == true || now < prepareAgainAt)) return
        preload?.cancel()
        prepared = next
        prepareAgainAt = now + 15_000L
        preload = scope.launch {
            try {
                val current = state.value.stream
                withTimeoutOrNull(18_000) { sources.prepareNext(request.show, next, current) }
                ensureActive()
                prepareAgainAt = now + sources.preparedFor(request.show, next, current)
            }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Playback can still resolve this episode on demand. */ }
        }
    }

    fun scanAll() {
        val request = state.value.request ?: return
        if (fullScan?.isActive == true) return
        val epoch = generation
        discovery?.cancel()
        discovering = true
        mutableState.update { it.copy(scanningAll = true) }
        fullScan = scope.launch {
            try {
                sources.alternatives(request.anime, request.episode.number, null) { accept(it, epoch) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Keep the working choices. */ }
            finally {
                if (epoch == generation) {
                    discovering = false
                    mutableState.update { it.copy(scanningAll = false) }
                    if (canChoose(epoch)) {
                        val candidate = state.value.servers.firstOrNull(::allowed)
                        if (candidate == null) terminal("Подходящие видеосерверы недоступны") else connect(candidate)
                    }
                }
            }
        }
    }
    fun failure(stream: StreamInfo, kind: PlaybackFailureKind) {
        val request = state.value.request ?: return
        if (state.value.stream?.key != stream.key || state.value.phase !in listOf(PlaybackPhase.CONNECTING, PlaybackPhase.PLAYING)) return
        sessionCheck?.cancel(); preload?.cancel(); countdown?.cancel()
        lastNetworkFailure = kind == PlaybackFailureKind.NETWORK
        sources.report(stream)
        requireEnglish = requireEnglish || StreamRanking.hasEnglish(stream)
        if (++recoveries > 3) { terminal("Не удалось восстановить просмотр. Выберите другой сервер или повторите загрузку"); return }
        mutableState.update { it.copy(phase = PlaybackPhase.RECOVERING) }
        val epoch = generation
        recovery?.cancel()
        recovery = scope.launch {
            if (kind == PlaybackFailureKind.NETWORK && retried.add(stream.key)) {
                delay(750)
                if (epoch == generation) connect(stream)
                return@launch
            }
            if (kind == PlaybackFailureKind.EXPIRED && refreshed.add(stream.key)) {
                try {
                    val fresh = sources.refresh(request.anime, stream)
                    val verified = sources.verifyStreams(fresh) {}
                    if (epoch != generation) return@launch
                    val choice = StreamRanking.rank(verified).firstOrNull(::allowed)
                    if (choice != null) {
                        if (choice.key != stream.key) failed.add(stream.key)
                        replaceServers(stream, verified)
                        val better = state.value.servers.firstOrNull(::allowed)
                            ?.takeIf { VideoQuality.tier(it.maxVideoHeight) > VideoQuality.tier(choice.maxVideoHeight) }
                        connect(better ?: choice); return@launch
                    }
                } catch (cancel: CancellationException) { throw cancel }
                catch (_: Exception) { }
            }
            if (epoch != generation) return@launch
            failed.add(stream.key); sources.reject(stream)
            val next = state.value.servers.firstOrNull(::allowed)
            if (next != null || discovering) {
                mutableState.update { it.copy(stream = null, phase = PlaybackPhase.RECOVERING) }
                chooseAutomatic(epoch)
            }
            else terminal(when (kind) {
                PlaybackFailureKind.DECODER -> "Не удалось декодировать видео. Совместимого резерва нет"
                else -> "Подходящие видеосерверы недоступны. Выберите сервер вручную или повторите загрузку"
            })
        }
    }
    private fun terminal(message: String) {
        sessionCheck?.cancel(); qualityGrace?.cancel()
        mutableState.update { it.copy(stream = null, phase = PlaybackPhase.FAILED, error = message) }
    }
    private fun replaceServers(old: StreamInfo, verified: List<StreamInfo>) {
        // An unchanged manifest can get a different subtitle token. Do not merge expired tracks back in.
        val replaced = verified.mapTo(mutableSetOf(old.key)) { it.key }
        mutableState.update { row ->
            val retained = row.servers.filterNot {
                it.key in replaced || (old.owner != null && it.owner == old.owner)
            }
            row.copy(servers = StreamRanking.rank(retained + verified, sources::score))
        }
    }

    /** Keep the existing player alive during a best-effort refresh. Normal failure recovery stays available. */
    fun checkSession(pausedMs: Long = 0, networkChanged: Boolean = false, now: Long = System.currentTimeMillis()) {
        val value = state.value
        val request = value.request ?: return
        val stream = value.stream ?: return
        if (!foreground || value.ended || stream.owner == null ||
            value.phase !in listOf(PlaybackPhase.PLAYING, PlaybackPhase.CONNECTING)) return
        val expiring = (stream.linkDeadline() ?: Long.MAX_VALUE) <= now + 30_000L
        val longPause = pausedMs >= 90_000L
        if (!networkChanged && !expiring && !longPause) return
        if (networkChanged) sessionCheck?.cancel() else if (sessionCheck?.isActive == true) return
        val epoch = generation
        sessionCheck = scope.launch {
            try {
                withTimeoutOrNull(12_000) {
                    if (!expiring && !longPause) {
                        val reachable = try { sources.reachable(stream) }
                        catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { false }
                        if (reachable) return@withTimeoutOrNull
                    }
                    val fresh = sources.refresh(request.anime, stream)
                    val verified = sources.verifyStreams(fresh) {}
                    ensureActive()
                    if (generation != epoch || !foreground || state.value.revision != value.revision ||
                        state.value.ended || state.value.stream?.key != stream.key) return@withTimeoutOrNull
                    val current = state.value.stream ?: return@withTimeoutOrNull
                    val eligible = StreamRanking.rank(verified, sources::score).filter {
                        allowed(it) && (!StreamRanking.hasEnglish(current) || StreamRanking.hasEnglish(it)) &&
                            VideoQuality.tier(it.maxVideoHeight) >= VideoQuality.tier(current.maxVideoHeight)
                    }
                    val choice = eligible.firstOrNull { it.key == current.key }
                        ?: eligible.firstOrNull { it.server == current.server }
                        ?: eligible.firstOrNull() ?: return@withTimeoutOrNull
                    replaceServers(current, verified)
                    if (choice.key == current.key && choice.subtitles == current.subtitles) return@withTimeoutOrNull
                    connect(choice)
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* A probe must never stop a working stream. */ }
        }
    }
    fun networkRestored() {
        if (!foreground) { reconnectPending = true; return }
        val value = state.value
        if (value.phase == PlaybackPhase.PLAYING || value.phase == PlaybackPhase.CONNECTING) {
            checkSession(networkChanged = true)
            return
        }
        if (!lastNetworkFailure || value.phase != PlaybackPhase.FAILED || value.request == null) return
        val english = requireEnglish
        open(value.request, force = true, keepEnglish = english)
    }
    fun retry() {
        val request = state.value.request ?: return
        sources.invalidate(request.anime.id)
        open(request, force = true)
    }
    fun loadEpisodes() {
        val request = state.value.request ?: return
        val epoch = generation
        episodeJob?.cancel()
        mutableState.update { it.copy(loadingEpisodes = true, episodeError = null) }
        episodeJob = scope.launch {
            try {
                fun display(rows: List<Episode>, done: Boolean, complete: Boolean) {
                    if (epoch != generation || !isActive) return
                    mutableState.update { it.copy(episodes = rows, loadingEpisodes = !done,
                        episodeError = if (complete) null else "Не все серии удалось загрузить") }
                    if (state.value.ended && countdown?.isActive != true && state.value.pendingEpisode == null)
                        startCountdown()
                }
                val result = sources.episodePages(request.show, request.episode.number, request.anime.status) {
                    display(it, false, true)
                }
                display(result.rows, true, result.complete)
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { if (epoch == generation) mutableState.update {
                it.copy(loadingEpisodes = false, episodeError = "Не удалось загрузить список серий") } }
        }
    }
    fun replay() {
        cancelNext()
        nextCancelled = false
        mutableState.update { it.copy(ended = false, pendingEpisode = null) }
    }
    fun ended() {
        sessionCheck?.cancel()
        mutableState.update { it.copy(ended = true) }
        startCountdown()
    }
    fun setAutoNext(enabled: Boolean) {
        if (enabled) nextCancelled = false
        mutableState.update { it.copy(autoNext = enabled) }
        if (enabled && state.value.ended) startCountdown() else cancelNext()
    }
    private fun startCountdown() {
        if (!foreground || !state.value.autoNext || nextCancelled) return
        val episode = state.value.request?.episode ?: return
        val next = state.value.episodes.consecutive(episode.number) ?: return
        countdown?.cancel()
        countdown = scope.launch {
            mutableState.update { it.copy(nextCountdown = 5) }
            repeat(5) { delay(1000); mutableState.update { row -> row.copy(nextCountdown = 4 - it) } }
            mutableState.update { it.copy(pendingEpisode = next, nextCountdown = null) }
        }
    }
    fun onStop() {
        foreground = false
        sessionCheck?.cancel()
        prepared = null
        countdown?.cancel(); preload?.cancel()
        mutableState.update { it.copy(nextCountdown = null, pendingEpisode = null) }
    }
    fun onStart() {
        foreground = true
        if (reconnectPending) { reconnectPending = false; networkRestored() }
        if (state.value.ended) startCountdown()
    }
    fun cancelNext() { nextCancelled = true; countdown?.cancel(); mutableState.update { it.copy(nextCountdown = null) } }
    fun consumeNext(): Episode? = state.value.pendingEpisode.also { mutableState.update { row -> row.copy(pendingEpisode = null) } }
    private fun stopJobs() {
        fullScan?.cancel()
        sessionCheck?.cancel(); qualityGrace?.cancel(); discovery?.cancel(); episodeJob?.cancel(); recovery?.cancel(); preload?.cancel(); countdown?.cancel()
        discovering = false
    }
    fun close() { stopJobs(); generation++; mutableState.value = PlaybackState(autoNext = state.value.autoNext) }
}
