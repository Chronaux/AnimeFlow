package dev.animeflow.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.data.*
import dev.animeflow.diagnostics.LoadingMetrics
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

/** The UI owns focus/scroll; the ViewModel owns queries, pagination and cancellation. */
data class CatalogFilters(val query: String = "", val sort: String = "Тренды",
    val genreLabel: String = "Все жанры", val yearLabel: String = "Все годы",
    val statusLabel: String = "Любой статус") {
    val genre get() = genreLabel.takeUnless { it == "Все жанры" }
    val year get() = yearLabel.toIntOrNull()
    val status get() = when (sort) {
        "В этом сезоне" -> "THIS_SEASON"
        "Недавно завершились" -> "RECENT"
        else -> when (statusLabel) {
        "Выходит" -> "RELEASING"; "Завершено" -> "FINISHED"; "Ожидается" -> "NOT_YET_RELEASED"; else -> null
        }
    }
    val popular get() = sort == "Популярное"
}

data class CatalogState(val filters: CatalogFilters = CatalogFilters(), val anime: List<Anime> = emptyList(),
    val pending: Boolean = false, val error: String? = null, val page: Int = 1,
    val canLoadMore: Boolean = false, val loadingMore: Boolean = false, val moreError: Boolean = false)

class CatalogViewModel(private val saved: SavedStateHandle, private val repo: AniListRepository,
    private val searchMode: Boolean, private val metrics: LoadingMetrics) : ViewModel() {
    private val initial = CatalogFilters(saved["query"] ?: "", saved["sort"] ?: "Тренды",
        saved["genre"] ?: "Все жанры", saved["year"] ?: "Все годы", saved["status"] ?: "Любой статус")
    private val mutableState = MutableStateFlow(CatalogState(initial))
    val state = mutableState.asStateFlow()
    private var request: Job? = null
    private var pagination: Job? = null
    init { reload() }

    fun filters(change: (CatalogFilters) -> CatalogFilters) {
        val next = change(state.value.filters)
        if (next == state.value.filters) return
        saved["query"] = next.query; saved["sort"] = next.sort
        saved["genre"] = next.genreLabel; saved["year"] = next.yearLabel; saved["status"] = next.statusLabel
        val queryChanged = next.query != state.value.filters.query
        mutableState.value = CatalogState(next)
        reload(debounce = queryChanged)
    }
    fun reload(force: Boolean = false, debounce: Boolean = false) {
        request?.cancel(); pagination?.cancel()
        val f = state.value.filters
        request = viewModelScope.launch {
            if (searchMode && f.query.isBlank()) { mutableState.value = CatalogState(f); return@launch }
            val cached = repo.memoryDiscover(f.query, f.popular, genre = f.genre, year = f.year, status = f.status)
            mutableState.value = CatalogState(f, cached, pending = true)
            val finish = metrics.start("catalog_first_result")
            if (cached.isNotEmpty()) finish()
            try {
                if (debounce && f.query.isNotBlank()) delay(300)
                if (cached.isEmpty()) {
                    val disk = repo.cachedDiscover(f.query, f.popular, f.genre, f.year, f.status)
                    mutableState.update { it.copy(anime = disk) }
                    if (disk.isNotEmpty()) finish()
                }
                val items = repo.discover(f.query, f.popular, force, genre = f.genre, year = f.year, status = f.status)
                finish()
                mutableState.update { it.copy(anime = items, pending = false,
                    canLoadMore = repo.hasNextPage(f.query, f.popular, 1, f.genre, f.year, f.status)) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (e: Exception) {
                mutableState.update { it.copy(pending = false, error = if (it.anime.isEmpty())
                    "Каталог недоступен. Проверьте соединение" else "Сохранённый каталог · обновление недоступно") }
            }
        }
    }
    fun loadMore() {
        val old = state.value
        if (old.pending || old.loadingMore || !old.canLoadMore) return
        val f = old.filters
        val nextPage = old.page + 1
        mutableState.update { it.copy(loadingMore = true, moreError = false) }
        pagination = viewModelScope.launch {
            try {
                val more = repo.discover(f.query, f.popular, page = nextPage, genre = f.genre, year = f.year, status = f.status)
                mutableState.update { it.copy(anime = (it.anime + more).distinctBy(Anime::id), page = nextPage,
                    loadingMore = false, canLoadMore = more.isNotEmpty() &&
                        repo.hasNextPage(f.query, f.popular, nextPage, f.genre, f.year, f.status)) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { mutableState.update { it.copy(loadingMore = false, moreError = true) } }
        }
    }
}
