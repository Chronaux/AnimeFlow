package dev.animeflow.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

/** One application-scoped discovery per title, shared by catalog and detail screens. */
data class SourceDiscoveryState(
    val shows: List<ProviderTitle> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val checkedAt: Long = 0L
)

class SourceDiscoveryManager(
    private val discover: suspend (Anime, (ProviderTitle) -> Unit) -> Unit,
    private val invalidate: (Int) -> Unit = {},
    private val isMetered: () -> Boolean = { false }
) {
    constructor(source: SourceResolver, isMetered: () -> Boolean = { false }) :
        this({ anime, callback -> source.discoverAvailable(anime, callback) }, source::invalidate, isMetered)

    private class Entry {
        val state = MutableStateFlow(SourceDiscoveryState())
        var job: Job? = null
        var started = false
        var foreground = false
        var lastCompleted = 0L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val entries = ConcurrentHashMap<Int, Entry>()
    private val lock = Any()
    private val backgroundPermits = Semaphore(2)
    private var browsing = false
    private var foregroundId: Int? = null
    private var wanted = emptySet<Int>()

    fun observe(id: Int): StateFlow<SourceDiscoveryState> =
        entries.computeIfAbsent(id) { Entry() }.state.asStateFlow()

    /** Stop background work on navigation/playback, keeping the selected title alive. */
    fun setBrowsing(enabled: Boolean) {
        synchronized(lock) {
            browsing = enabled
            if (enabled) {
                foregroundId = null
                entries.values.forEach { it.foreground = false }
            }
            if (!enabled) {
                wanted = emptySet()
                entries.forEach { (id, entry) ->
                    if (id != foregroundId && !entry.foreground) {
                        entry.job?.cancel()
                        entry.job = null
                        entry.state.update { it.copy(loading = false) }
                    }
                }
            }
        }
    }

    /** Visible cards and watch history are ranked by the caller; only a few are warmed. */
    fun prefetch(candidates: List<Anime>) {
        synchronized(lock) {
            if (!browsing) return
            val limit = if (isMetered()) 1 else 4
            val relevant = candidates.distinctBy { it.id }.take(limit)
            wanted = relevant.mapTo(HashSet()) { it.id }
            entries.forEach { (id, entry) ->
                if (id !in wanted && !entry.foreground) {
                    entry.job?.cancel()
                    entry.job = null
                    entry.state.update { it.copy(loading = false) }
                }
            }
            if (entries.size > 64) entries.entries.removeAll { (id, entry) ->
                id !in wanted && !entry.foreground && entry.job == null
            }
            relevant.forEach { anime ->
                val entry = entries.computeIfAbsent(anime.id) { Entry() }
                schedule(anime, entry, foreground = false)
            }
        }
    }

    fun open(anime: Anime) {
        synchronized(lock) {
            // A mini-player can stay on screen while the user visits several titles.
            // Only the most recently opened title may retain foreground priority.
            foregroundId?.takeIf { it != anime.id }?.let { previous ->
                entries[previous]?.let { old ->
                    old.foreground = false
                    old.job?.cancel()
                    old.job = null
                    old.state.update { it.copy(loading = false) }
                }
            }
            foregroundId = anime.id
            val entry = entries.computeIfAbsent(anime.id) { Entry() }
            entry.foreground = true
            // A task waiting behind other background titles must not delay a tap.
            if (entry.job?.isActive == true && !entry.started) {
                entry.job?.cancel()
                entry.job = null
            }
            schedule(anime, entry, foreground = true)
        }
    }

    fun stopScan() {
        synchronized(lock) {
            foregroundId?.let { id -> entries[id]?.let { entry ->
                entry.foreground = false
                entry.job?.cancel()
                entry.job = null
                entry.state.update { it.copy(loading = false) }
            } }
            foregroundId = null
        }
    }

    fun retry(anime: Anime) {
        synchronized(lock) {
            val entry = entries.computeIfAbsent(anime.id) { Entry() }
            entry.job?.cancel()
            entry.job = null
            entry.lastCompleted = 0L
            entry.state.value = SourceDiscoveryState()
            invalidate(anime.id)
        }
        open(anime)
    }

    private fun schedule(anime: Anime, entry: Entry, foreground: Boolean) {
        if (entry.job?.isActive == true) return
        val now = System.currentTimeMillis()
        // Reuse a recently finished scan; manifest URLs are rechecked on playback.
        if (entry.lastCompleted > 0L && now - entry.lastCompleted < 90_000L) return
        entry.started = foreground
        entry.state.value = SourceDiscoveryState(loading = true)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val thisJob = currentCoroutineContext()[Job]
            var completed = false
            try {
                if (foreground) scan(anime, entry)
                else backgroundPermits.withPermit {
                    synchronized(lock) { entry.started = true }
                    scan(anime, entry)
                }
                completed = entry.state.value.shows.isNotEmpty()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (failure: Exception) {
                synchronized(lock) {
                    if (entry.job === thisJob) entry.state.update {
                        it.copy(error = failure.message ?: "Источник временно недоступен") }
                }
            } finally {
                synchronized(lock) {
                    if (entry.job === thisJob) {
                        entry.lastCompleted = if (completed) System.currentTimeMillis() else 0L
                        entry.job = null
                        entry.started = false
                        entry.state.update { it.copy(loading = false, checkedAt = System.currentTimeMillis()) }
                    }
                }
            }
        }
        entry.job = job
        job.start()
    }

    private suspend fun scan(anime: Anime, entry: Entry) {
        val job = currentCoroutineContext()[Job]
        discover(anime) { show ->
            if (job?.isActive != true) return@discover
            entry.state.update { old ->
                val combined = (old.shows.filterNot {
                    it.provider == show.provider && it.slug == show.slug
                } + show).sortedWith(titleOrder)
                old.copy(shows = combined, error = null)
            }
        }
    }

    fun close() {
        synchronized(lock) { entries.values.forEach { it.job?.cancel() } }
        scope.cancel()
    }
}
