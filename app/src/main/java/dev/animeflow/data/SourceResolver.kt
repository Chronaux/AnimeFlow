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
    suspend fun streams(show: ProviderTitle, episode: Episode, onCandidates: suspend (List<StreamInfo>) -> Unit = {}): List<StreamInfo>
    suspend fun alternatives(anime: Anime, episodeNumber: Int, exclude: String?, onStreams: suspend (List<StreamInfo>) -> Unit)
    suspend fun verifyStreams(streams: List<StreamInfo>, onVerified: (StreamInfo) -> Unit): List<StreamInfo>
    suspend fun refresh(anime: Anime, stream: StreamInfo): List<StreamInfo>
    suspend fun preload(show: ProviderTitle, episode: Episode)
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
    private val verify: suspend (List<StreamInfo>, (StreamInfo) -> Unit) -> List<StreamInfo> = { streams, publish ->
        StreamRanking.probeAndRank(streams, onVerified = publish)
    }
) : PlaybackSources {
    private val registry = providers.associateBy { it.id }.also {
        require(it.size == providers.size) { "Duplicate provider ID" }
    }
    private val metadata = SourceMetadataStore(persistentDir, registry.keys, ioDispatcher)
    private data class Cached<T>(val until: Long, val data: T)
    private val discoveries = ConcurrentHashMap<Int, Cached<List<ProviderTitle>>>()
    private val knownTitles = ConcurrentHashMap<Int, Cached<ConcurrentHashMap<String, ProviderTitle>>>()
    private val episodeCache = ConcurrentHashMap<String, Cached<List<Episode>>>()
    private val verifiedCache = ConcurrentHashMap<String, Cached<List<StreamInfo>>>()
    private val extractionComplete = ConcurrentHashMap<String, Long>()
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
        val permits = Semaphore(6)
        suspend fun check(show: ProviderTitle) {
            registerTitle(anime.id, show)
            if (!checked.add(titleKey(show))) return
            permits.withPermit {
                try {
                    withTimeout(if (show.provider.startsWith("anipm")) 14_000L else 7000L) {
                        val preview = provider(show).previewEpisode(show) ?: return@withTimeout
                        streams(show, preview) { candidates ->
                            verifyStreams(candidates) { stream ->
                                val key = titleKey(show)
                                found.compute(key) { _, old ->
                                    val english = StreamRanking.hasEnglish(stream)
                                    val best = when {
                                        old == null -> true
                                        english != old.hasEnglishSubs -> english
                                        else -> (stream.latencyMs ?: Long.MAX_VALUE) < (old.latencyMs ?: Long.MAX_VALUE)
                                    }
                                    if (best) show.copy(latencyMs = stream.latencyMs, hasEnglishSubs = english)
                                        .also(onFound) else old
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
        registry.values.map { adapter -> launch {
            val saved = previous[adapter.id].orEmpty().filter { plausible(anime, it, adapter.id) }
            saved.map { launch { check(it) } }.joinAll()
            if (saved.any { found.containsKey(titleKey(it)) }) return@launch
            try {
                withTimeout(if (adapter.id.startsWith("anipm")) 22_000L else 14_000L) {
                    fun accept(rows: List<ProviderTitle>) {
                        rows.filter { plausible(anime, it, adapter.id) }.take(2).forEach { show -> launch { check(show) } }
                    }
                    val matches = adapter.search(anime) { accept(it) }
                    accept(matches)
                }
            } catch (timeout: TimeoutCancellationException) { errors.add(record(adapter.id, timeout)) }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { errors.add(record(adapter.id, failure)) }
        } }.joinAll()
        val results = found.values.sortedWith(compareByDescending<ProviderTitle> { it.hasEnglishSubs }
            .thenBy { it.latencyMs ?: Long.MAX_VALUE })
        if (discoveries.size > 64) discoveries.clear()
        discoveries[anime.id] = Cached(now() + 90_000, results)
        metadata.storeShows(anime, results)
        if (results.isEmpty() && errors.isNotEmpty()) throw SourceException(errors.first())
    }

    override suspend fun episodes(show: ProviderTitle): List<Episode> {
        val key = titleKey(show)
        return episodeLocks.withLock(key) {
            fresh(episodeCache[key])?.let { return@withLock it }
            val stored = metadata.storedEpisodes(show)
            val rows = stored.ifEmpty { provider(show).episodes(show) }
            if (rows.isNotEmpty()) {
                if (episodeCache.size > 96) episodeCache.clear()
                episodeCache[key] = Cached(now() + 240_000, rows)
                if (stored.isEmpty()) metadata.storeEpisodes(show, rows)
            }
            rows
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
            if (extractionComplete.size > 128) extractionComplete.clear()
            extractionComplete[key] = now() + 90_000
            StreamRanking.rank(previous + result)
        }
    }
    override suspend fun verifyStreams(streams: List<StreamInfo>, onVerified: (StreamInfo) -> Unit): List<StreamInfo> =
        verify(streams) { verified ->
            val owner = verified.owner
            if (owner != null) {
                if (verifiedCache.size > 128) verifiedCache.clear()
                val key = streamKey(owner.title, owner.episode)
                verifiedCache.compute(key) { _, old -> Cached(now() + 90_000,
                    StreamRanking.verified(fresh(old).orEmpty() + verified)) }
            }
            onVerified(verified)
        }
    override suspend fun alternatives(anime: Anime, episodeNumber: Int, exclude: String?,
        onStreams: suspend (List<StreamInfo>) -> Unit) = supervisorScope {
        registry.values.filter { it.id != exclude }.map { adapter -> launch {
            val seen = ConcurrentHashMap.newKeySet<String>()
            try {
                withTimeout(if (adapter.id.startsWith("anipm")) 22_000L else 14_000L) {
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
        } }.joinAll()
    }
    override fun reject(stream: StreamInfo) {
        StreamRanking.invalidate(stream)
        stream.owner?.let { extractionComplete.remove(streamKey(it.title, it.episode)) }
        verifiedCache.replaceAll { _, value -> value.copy(data = value.data.filterNot { it.key == stream.key }) }
    }
    override suspend fun refresh(anime: Anime, stream: StreamInfo): List<StreamInfo> {
        val owner = stream.owner ?: throw SourceException(SourceFailure("", SourceFailureKind.NO_STREAM, "Неизвестное происхождение потока"))
        reject(stream)
        provider(owner.title).invalidate(anime.id)
        return streams(owner.title, owner.episode)
    }
    override suspend fun preload(show: ProviderTitle, episode: Episode) {
        streams(show, episode) { candidates -> verifyStreams(candidates) {} }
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
            verifiedCache.keys.removeAll { it.startsWith(prefix) }
            extractionComplete.keys.removeAll { it.startsWith(prefix) }
        }
        registry.values.forEach { it.invalidate(animeId) }
    }
}
