package dev.animeflow.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.data.*
import dev.animeflow.diagnostics.LoadingMetrics
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class DetailState(val anime: Anime? = null, val shows: List<ProviderTitle> = emptyList(),
    val loadingShows: Boolean = true, val sourceError: String? = null,
    val related: List<Pair<String, Anime>> = emptyList(),
    val selected: ProviderTitle? = null, val episodes: List<Episode> = emptyList(),
    val loadingEpisodes: Boolean = false, val episodeError: String? = null, val detailsError: Boolean = false)

class DetailViewModel(private val saved: SavedStateHandle, private val repo: AniListRepository,
    private val source: SourceResolver, private val manager: SourceDiscoveryManager,
    private val store: WatchStore, private val metrics: LoadingMetrics) : ViewModel() {
    private val mutableState = MutableStateFlow(DetailState())
    val state = mutableState.asStateFlow()
    private var observation: Job? = null
    private var detailsJob: Job? = null
    private var episodesJob: Job? = null
    private var episodesFor: String? = null
    private var activeId: Int? = null
    private var finishDiscovery: (() -> Unit)? = null

    fun open(anime: Anime) {
        val shown = metrics.start("detail_state")
        val changed = activeId != anime.id
        if (!changed && observation?.isActive == true) return
        deactivate()
        activeId = anime.id
        if (changed) {
            if (saved.get<Int>("animeId") != anime.id) saved["selectedSource"] = ""
            saved["animeId"] = anime.id
            mutableState.value = DetailState(anime = store.cachedAnime(anime.id) ?: anime)
        }
        shown()
        store.cacheAnime(anime)
        finishDiscovery = metrics.start("first_compatible_source")
        manager.open(anime)
        observation = viewModelScope.launch {
            manager.observe(anime.id).collect { discovery ->
                val selectedKey = saved.get<String>("selectedSource").orEmpty()
                val selected = discovery.shows.firstOrNull { key(it) == selectedKey } ?: discovery.shows.firstOrNull()
                if (selected != null) {
                    finishDiscovery?.invoke(); finishDiscovery = null
                }
                val old = state.value.selected
                mutableState.update { it.copy(shows = discovery.shows, loadingShows = discovery.loading,
                    sourceError = discovery.error, selected = selected) }
                if (selected != null && (old == null || key(old) != key(selected) || episodesFor != key(selected)))
                    loadEpisodes(selected)
            }
        }
        loadDetails(anime)
    }
    fun deactivate() {
        observation?.cancel(); observation = null
        detailsJob?.cancel()
        if (episodesJob?.isActive == true) episodesFor = null
        episodesJob?.cancel()
    }
    private fun loadDetails(anime: Anime) {
        detailsJob?.cancel()
        detailsJob = viewModelScope.launch {
            try {
                val fresh = repo.byId(anime.id)
                fresh?.let(store::cacheAnime)
                mutableState.update { it.copy(anime = fresh ?: it.anime, related = repo.related(anime.id), detailsError = false) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { mutableState.update { it.copy(detailsError = true) } }
        }
    }
    fun select(show: ProviderTitle) {
        saved["selectedSource"] = key(show)
        mutableState.update { it.copy(selected = show) }
        loadEpisodes(show)
    }
    private fun loadEpisodes(show: ProviderTitle) {
        episodesJob?.cancel()
        episodesFor = key(show)
        mutableState.update { it.copy(loadingEpisodes = true, episodeError = null, episodes = emptyList()) }
        episodesJob = viewModelScope.launch {
            val anime = state.value.anime ?: return@launch
            val finish = metrics.start("episodes_visible")
            fun update(rows: List<Episode>, done: Boolean, complete: Boolean) {
                if (!isActive || activeId != anime.id || episodesFor != key(show)) return
                if (rows.isNotEmpty()) finish()
                mutableState.update { it.copy(episodes = rows, loadingEpisodes = !done,
                    episodeError = if (complete) null else "Не все серии удалось загрузить") }
            }
            try {
                val result = source.episodePages(show, store.episode(anime.id), anime.status) { update(it, false, true) }
                update(result.rows, true, result.complete)
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                mutableState.update { it.copy(loadingEpisodes = false, episodeError = "Ошибка загрузки серий") }
            }
        }
    }
    fun retryEpisodes() { state.value.selected?.let(::loadEpisodes) }
    fun retry() {
        val anime = state.value.anime ?: return
        episodesJob?.cancel()
        episodesFor = null
        mutableState.update { it.copy(episodes = emptyList(), selected = null) }
        finishDiscovery = metrics.start("first_compatible_source")
        manager.retry(anime)
        loadDetails(anime)
    }
    private fun key(show: ProviderTitle) = show.provider + ":" + show.slug
}
