package dev.animeflow.data

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** A failure is separate from an empty catalog; cancellation is never a provider failure. */
enum class SourceFailureKind { NETWORK, TIMEOUT, RATE_LIMIT, NO_MATCH, NO_STREAM, UNSUPPORTED, UNKNOWN }
data class SourceFailure(val provider: String, val kind: SourceFailureKind, val message: String)
class SourceException(val failure: SourceFailure) : IOException(failure.message)

interface PlaybackSources {
    suspend fun episodes(show: ProviderTitle): List<Episode>
    suspend fun episodePages(show: ProviderTitle, preferred: Int, status: String,
        publish: (List<Episode>) -> Unit): EpisodeBatch = EpisodeBatch(episodes(show))
    suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit = {}): List<StreamInfo>
    suspend fun alternatives(anime: Anime, episodeNumber: Int, exclude: String?, onStreams: suspend (List<StreamInfo>) -> Unit)
    suspend fun verifyStreams(streams: List<StreamInfo>, onVerified: (StreamInfo) -> Unit): List<StreamInfo>
    suspend fun refresh(anime: Anime, stream: StreamInfo): List<StreamInfo>
    suspend fun reachable(stream: StreamInfo): Boolean = true
    suspend fun prepareNext(show: ProviderTitle, episode: Episode, current: StreamInfo?) = preload(show, episode)
    suspend fun preload(show: ProviderTitle, episode: Episode)
    fun preparedFor(show: ProviderTitle, episode: Episode, current: StreamInfo?): Long = 45_000L
    fun report(stream: StreamInfo, startupMs: Long? = null, stall: Boolean = false) {}
    fun score(stream: StreamInfo): Double = 0.0
    fun reject(stream: StreamInfo)
    fun registerTitle(animeId: Int, title: ProviderTitle) {}
    fun invalidate(animeId: Int)
}

/** Shared orchestration. A new provider is registered here, without changes to UI or player. */
class SourceResolver(
    persistentDir: File? = null,
    providers: List<AnimeProvider> = networkProviders(),
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val warm: suspend (StreamInfo) -> Unit = {},
    private val verify: suspend (List<StreamInfo>, (StreamInfo) -> Unit) -> List<StreamInfo> = { streams, publish ->
        StreamRanking.probeAndRank(streams, onVerified = publish)
    }
) : PlaybackSources {
    private val registry = providers.associateBy { it.id }.also {
        require(it.size == providers.size) { "Duplicate provider ID" }
    }
    private val health = ProviderHealth(now, persistentDir, registry.keys, ioDispatcher)
    private val scans = Semaphore(6)
    private val backups = Semaphore(4)
    private fun ordered(exclude: String? = null) = registry.values.filter { it.id != exclude }
        .sortedByDescending { health.score(it.id) }
    override fun report(stream: StreamInfo, startupMs: Long?, stall: Boolean) {
        val id = stream.owner?.title?.provider ?: return
        if (startupMs != null) health.played(id, startupMs) else health.failed(id, stall)
    }
    override fun score(stream: StreamInfo) = stream.owner?.let { health.score(it.title.provider) } ?: 0.0
    private val metadata = SourceMetadataStore(persistentDir, registry.keys, ioDispatcher)
    private data class Cached<T>(val until: Long, val data: T)
    private val discoveries = BoundedCache<Int, Cached<List<ProviderTitle>>>(64)
    private val knownTitles = ConcurrentHashMap<Int, Cached<ConcurrentHashMap<String, ProviderTitle>>>()
    private val episodeCache = BoundedCache<String, Cached<List<Episode>>>(96)
    private val verifiedCache = BoundedCache<String, Cached<List<StreamInfo>>>(128)
    private val extractionComplete = BoundedCache<String, Long>(128)
    private val episodeLocks = KeyedMutex<String>()
    private val streamLocks = KeyedMutex<String>()
    private val mutableFailures = MutableStateFlow<List<SourceFailure>>(emptyList())
    val failures = mutableFailures.asStateFlow()
    private fun <T> fresh(entry: Cached<T>?) = entry?.takeIf { it.until > now() }?.data
    private fun titleKey(show: ProviderTitle) = "${show.provider}:${show.slug}"
    private fun streamKey(show: ProviderTitle, episode: Episode) = "${titleKey(show)}:${episode.slug}"
    private fun provider(show: ProviderTitle): AnimeProvider = registry[show.provider]
        ?: throw SourceException(SourceFailure(show.provider, SourceFailureKind.UNSUPPORTED, "Источник больше не поддерживается"))
    private fun record(provider: String, error: Exception): SourceFailure {
        val kind = when {
            error is TimeoutCancellationException -> SourceFailureKind.TIMEOUT
            error is SourceException -> error.failure.kind
            error is IOException && error.message?.contains("429") == true -> SourceFailureKind.RATE_LIMIT
            error is IOException -> SourceFailureKind.NETWORK
            else -> SourceFailureKind.UNKNOWN
        }
        if (kind in setOf(SourceFailureKind.NETWORK, SourceFailureKind.TIMEOUT, SourceFailureKind.RATE_LIMIT))
            health.failed(provider)
        val message = when (kind) {
            SourceFailureKind.TIMEOUT -> "Источник не ответил вовремя"
            SourceFailureKind.RATE_LIMIT -> "Источник временно ограничил запросы"
            SourceFailureKind.NETWORK -> "Не удалось подключиться к источнику"
            else -> (error as? SourceException)?.failure?.message ?: "Не удалось получить данные источника"
        }
        return SourceFailure(provider, kind, message).also { failure ->
            mutableFailures.update { (it.filterNot { row -> row.provider == provider } + failure).takeLast(32) }
        }
    }
    private fun plausible(anime: Anime, show: ProviderTitle, id: String) =
        show.provider == id && show.slug.isNotBlank() && show.score >= 55 &&
            (anime.year == null || show.year == null || anime.year == show.year)

    suspend fun discoverAvailable(anime: Anime, onFound: (ProviderTitle) -> Unit) = supervisorScope {
        fresh(discoveries[anime.id])?.takeIf { it.isNotEmpty() }?.let { it.forEach(onFound); return@supervisorScope }
        val checked = ConcurrentHashMap.newKeySet<String>()
        val found = ConcurrentHashMap<String, ProviderTitle>()
        val errors = java.util.Collections.synchronizedList(ArrayList<SourceFailure>())
        val group = coroutineContext.job
        val good = ConcurrentHashMap.newKeySet<StreamKey>()
        suspend fun check(show: ProviderTitle) {
            registerTitle(anime.id, show)
            if (!checked.add(titleKey(show))) return
            run {
                try {
                    withTimeout(health.timeout(show.provider, preview = true)) {
                        val preview = provider(show).previewEpisode(show) ?: return@withTimeout
                        streams(show, preview) { candidates ->
                            verifyStreams(candidates) { stream ->
                                val key = titleKey(show)
                                found.compute(key) { _, old ->
                                    val candidate = show.copy(latencyMs = stream.latencyMs,
                                        hasEnglishSubs = StreamRanking.hasEnglish(stream),
                                        maxVideoHeight = stream.maxVideoHeight, reliability = health.score(show.provider))
                                    if (old == null || titleOrder.compare(candidate, old) < 0)
                                        candidate.also(onFound) else old
                                }
                                if (VideoQuality.tier(stream.maxVideoHeight) == 2 && StreamRanking.hasEnglish(stream)) {
                                    good.add(stream.key)
                                    if (good.size >= 3 && found.size >= 2) group.cancelChildren()
                                }
                            }
                        }
                    }
                } catch (timeout: TimeoutCancellationException) { errors.add(record(show.provider, timeout)) }
                catch (cancel: CancellationException) { throw cancel }
                catch (failure: Exception) { errors.add(record(show.provider, failure)) }
            }
        }
        // A stored match accelerates its own adapter only. A stale hit on a slow
        // provider must never block a new provider or suppress the rest of the scan.
        val previous = metadata.storedShows(anime).groupBy { it.provider }
        ordered().sortedByDescending { previous.containsKey(it.id) }.mapIndexed { index, adapter -> launch {
            if (index >= 4) delay(180L * (index / 4))
            scans.withPermit {
            val saved = previous[adapter.id].orEmpty().filter { plausible(anime, it, adapter.id) }
            saved.map { launch { check(it) } }.joinAll()
            if (saved.any { found.containsKey(titleKey(it)) }) return@withPermit
            try {
                withTimeout(health.timeout(adapter.id)) {
                    fun accept(rows: List<ProviderTitle>) {
                        rows.filter { plausible(anime, it, adapter.id) }.take(2).forEach { show -> launch { check(show) } }
                    }
                    val matches = adapter.search(anime) { accept(it) }
                    accept(matches)
                }
            } catch (timeout: TimeoutCancellationException) { errors.add(record(adapter.id, timeout)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { errors.add(record(adapter.id, failure)) }
            }
        } }.joinAll()
        val results = found.values.sortedWith(titleOrder)
        discoveries[anime.id] = Cached(now() + 90_000, results)
        metadata.storeShows(anime, results)
        if (results.isEmpty() && errors.isNotEmpty()) throw SourceException(errors.first())
    }

    override suspend fun episodes(show: ProviderTitle) = episodePages(show, 1, "") {}.rows

    /** Race cached matches and the shared catalog scan, looking up only the exact episode. */
    internal suspend fun resumeEpisode(anime: Anime, number: Int,
        discovery: StateFlow<SourceDiscoveryState>): StreamOwner? = withTimeoutOrNull(12_000) {
        channelFlow<StreamOwner> {
            val seen = mutableSetOf<String>()
            val slots = Semaphore(2)
            fun check(shows: List<ProviderTitle>) {
                for (show in shows) {
                    if (show.provider !in registry || !plausible(anime, show, show.provider) ||
                        !seen.add(titleKey(show))) continue
                    launch {
                        try {
                            val episode = slots.withPermit {
                                withTimeoutOrNull(5_000) {
                                    fresh(episodeCache[titleKey(show)])?.firstOrNull { it.number == number }
                                        ?: provider(show).episodeForPlayback(show, number) {
                                            episodePages(show, number, anime.status) {}.rows
                                        }
                                }
                            }
                            if (episode?.number == number && episode.slug.isNotBlank()) send(StreamOwner(show, episode))
                        } catch (cancel: CancellationException) { throw cancel }
                        catch (_: Exception) { /* Another match may have this episode. */ }
                    }
                }
            }
            check(discovery.value.shows)
            if (seen.isEmpty()) check(metadata.storedShows(anime))
            discovery.first { check(it.shows); !it.loading }
        }.firstOrNull()
    }

    override suspend fun episodePages(show: ProviderTitle, preferred: Int, status: String,
        publish: (List<Episode>) -> Unit): EpisodeBatch {
        val key = titleKey(show)
        return episodeLocks.withLock(key) {
            fresh(episodeCache[key])?.let { return@withLock EpisodeBatch(it) }
            var stale = emptyList<Episode>()
            val stored = metadata.storedEpisodes(show, status) { stale = it }
            if (stored.isNotEmpty()) {
                episodeCache[key] = Cached(now() + 60_000L, stored)
                return@withLock EpisodeBatch(stored)
            }
            if (stale.isNotEmpty()) publish(stale)
            fun merged(rows: List<Episode>) = if (stale.isEmpty()) rows else
                (rows + stale).distinctBy { it.number }.sortedBy { it.number }
            val result = provider(show).episodePages(show, preferred) { publish(merged(it)) }
            if (result.complete && result.rows.isNotEmpty()) {
                episodeCache[key] = Cached(now() + episodeTtl(status), result.rows)
                metadata.storeEpisodes(show, result.rows)
                result
            } else EpisodeBatch(merged(result.rows), false)
        }
    }
    override suspend fun streams(show: ProviderTitle, episode: Episode,
        onCandidates: suspend (List<StreamInfo>) -> Unit): List<StreamInfo> {
        val key = streamKey(show, episode)
        // A foreground subscriber gets the verified first result before waiting for remaining players.
        val sent = ConcurrentHashMap.newKeySet<StreamInfo>()
        suspend fun deliver(rows: List<StreamInfo>) {
            val delta = rows.filter { sent.add(it) }
            if (delta.isNotEmpty()) onCandidates(delta)
        }
        fresh(verifiedCache[key])?.takeIf { it.isNotEmpty() }?.let {
            deliver(it)
            if ((extractionComplete[key] ?: 0) > now()) return it
        }
        return streamLocks.withLock(key) {
            val previous = fresh(verifiedCache[key]).orEmpty()
            if (previous.isNotEmpty()) {
                deliver(previous)
                if ((extractionComplete[key] ?: 0) > now()) return@withLock previous
            }
            val owner = StreamOwner(show, episode)
            val result = provider(show).streams(show, episode) { rows ->
                currentCoroutineContext().ensureActive()
                deliver(rows.map { it.copy(owner = owner) })
            }.map { it.copy(owner = owner) }
            // The interface also supports adapters which only return a final list.
            deliver(result)
            extractionComplete[key] = now() + 90_000
            StreamRanking.rank(previous + result)
        }
    }
    override suspend fun verifyStreams(streams: List<StreamInfo>, onVerified: (StreamInfo) -> Unit): List<StreamInfo> =
        verify(streams) { verified ->
            val owner = verified.owner
            if (owner != null) {
                if (streams.none { it.key == verified.key && it.latencyMs != null })
                    health.verified(owner.title.provider, verified)
                val key = streamKey(owner.title, owner.episode)
                verifiedCache.update(key) { old -> Cached(minOf(fresh(old)?.let { old!!.until } ?: Long.MAX_VALUE, verified.validUntil(now())),
                    StreamRanking.verified(fresh(old).orEmpty() + verified)) }
            }
            onVerified(verified)
        }
    override suspend fun alternatives(anime: Anime, episodeNumber: Int, exclude: String?,
        onStreams: suspend (List<StreamInfo>) -> Unit) = supervisorScope {
        ordered(exclude).mapIndexed { index, adapter -> launch {
            if (index >= 3) delay(200L * (index / 3))
            backups.withPermit {
            val seen = ConcurrentHashMap.newKeySet<String>()
            try {
                withTimeout(health.timeout(adapter.id)) {
                    var received = false
                    suspend fun accept(rows: List<ProviderTitle>) {
                        for (show in rows.filter { plausible(anime, it, adapter.id) }.take(2)) {
                            if (!seen.add(titleKey(show))) continue
                            registerTitle(anime.id, show)
                            try {
                                val ep = fresh(episodeCache[titleKey(show)])?.firstOrNull { it.number == episodeNumber }
                                    ?: adapter.episodeForPlayback(show, episodeNumber) { episodes(show) } ?: continue
                                streams(show, ep) { candidates ->
                                    if (candidates.isNotEmpty()) received = true
                                    onStreams(candidates)
                                }
                            } catch (cancel: CancellationException) { throw cancel }
                            catch (error: Exception) { record(adapter.id, error) }
                        }
                    }
                    val known = fresh(knownTitles[anime.id])?.values.orEmpty()
                        .filter { it.provider == adapter.id }.sortedByDescending { it.score }
                    accept(known)
                    if (!received) {
                        val shows = adapter.search(anime) { accept(it) }
                        accept(shows)
                    }
                }
            } catch (timeout: TimeoutCancellationException) { record(adapter.id, timeout); Unit }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { record(adapter.id, failure); Unit }
            }
        } }.joinAll()
    }
    override fun reject(stream: StreamInfo) {
        StreamRanking.invalidate(stream)
        stream.owner?.let { extractionComplete.remove(streamKey(it.title, it.episode)) }
        verifiedCache.replaceAll { _, value -> value.copy(data = value.data.filterNot { it.key == stream.key }) }
    }
    // A validated default network can still be unable to use a URL issued to the previous IP.
    override suspend fun reachable(stream: StreamInfo) = Http.probeStream(stream) != null

    override suspend fun refresh(anime: Anime, stream: StreamInfo): List<StreamInfo> {
        val owner = stream.owner ?: throw SourceException(SourceFailure("", SourceFailureKind.NO_STREAM, "Неизвестное происхождение потока"))
        val key = streamKey(owner.title, owner.episode)
        return streamLocks.withLock(key) {
            // All variants for this provider/episode may belong to the old network.
            // Neither previous probes nor cached EN tracks can validate a renewed session.
            val adapter = provider(owner.title)
            adapter.invalidate(anime.id)
            extractionComplete.remove(key)
            verifiedCache.remove(key)
            StreamRanking.invalidate(stream)
            val rows = adapter.streams(owner.title, owner.episode).map {
                StreamRanking.invalidate(it)
                it.copy(owner = owner, latencyMs = null)
            }
            extractionComplete[key] = now() + 90_000
            StreamRanking.rank(rows)
        }
    }
    override fun preparedFor(show: ProviderTitle, episode: Episode, current: StreamInfo?): Long {
        val preferred = current?.owner?.title
        val primary = fresh(episodeCache[preferred?.let(::titleKey) ?: titleKey(show)])
            ?.firstOrNull { it.number == episode.number }
        val candidates = buildList {
            if (preferred != null && primary != null) add(streamKey(preferred, primary))
            add(streamKey(show, episode))
        }
        val until = candidates.firstNotNullOfOrNull { key -> verifiedCache[key]?.takeIf { it.data.isNotEmpty() }?.until }
        return until?.let { (it - now()).coerceIn(8_000L, 45_000L) } ?: 15_000L
    }

    override suspend fun prepareNext(show: ProviderTitle, episode: Episode, current: StreamInfo?) {
        val preferred = current?.owner?.title
        if (preferred != null && titleKey(preferred) != titleKey(show)) {
            try {
                val match = provider(preferred).episodeForPlayback(preferred, episode.number) { episodes(preferred) }
                if (match != null) {
                    preload(preferred, match)
                    if (fresh(verifiedCache[streamKey(preferred, match)]).orEmpty().any {
                            VideoQuality.tier(it.maxVideoHeight) == 2 && StreamRanking.hasEnglish(it) }) return
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Fall back to the selected catalog. */ }
        }
        preload(show, episode)
    }
    override suspend fun preload(show: ProviderTitle, episode: Episode) {
        streams(show, episode) { candidates -> verifyStreams(candidates) {} }
        fresh(verifiedCache[streamKey(show, episode)])?.firstOrNull()?.let { warm(it) }
    }
    override fun registerTitle(animeId: Int, title: ProviderTitle) {
        val entry = knownTitles.compute(animeId) { _, old ->
            Cached(now() + 3 * 86_400_000L, old?.data ?: ConcurrentHashMap())
        } ?: return
        entry.data[titleKey(title)] = title
        if (knownTitles.size > 256) knownTitles.entries.filter { it.key != animeId }
            .sortedBy { it.value.until }.take(32).forEach { knownTitles.remove(it.key, it.value) }
    }
    override fun invalidate(animeId: Int) {
        val shows = (discoveries.remove(animeId)?.data.orEmpty() +
            knownTitles.remove(animeId)?.data?.values.orEmpty()).distinctBy(::titleKey)
        metadata.invalidate(animeId, shows)
        for (show in shows) {
            registry[show.provider]?.invalidateTitle(show)
            episodeCache.remove(titleKey(show))
            val prefix = titleKey(show) + ":"
            verifiedCache.removeIf { it.startsWith(prefix) }
            extractionComplete.removeIf { it.startsWith(prefix) }
        }
        registry.values.forEach { it.invalidate(animeId) }
    }
}
