package dev.animeflow.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

data class LibraryState(val tab: String = "Избранное", val anime: List<Anime> = emptyList(),
    val pending: Boolean = false, val error: String? = null)

class LibraryViewModel(private val saved: SavedStateHandle, private val repo: AniListRepository,
    val store: WatchStore) : ViewModel() {
    private val mutableState = MutableStateFlow(LibraryState(tab = saved["tab"] ?: "Избранное"))
    val state = mutableState.asStateFlow()
    private var refresh: Job? = null
    private var observer: Job? = null
    fun activate() {
        if (observer?.isActive == true) return
        observer = viewModelScope.launch {
            store.snapshot.map { ids(it) }.distinctUntilChanged().collect { load(it) }
        }
    }
    fun deactivate() { observer?.cancel(); observer = null; refresh?.cancel() }
    fun select(tab: String) {
        saved["tab"] = tab
        mutableState.update { it.copy(tab = tab) }
        deactivate(); activate()
    }
    fun removeHistory(id: Int) = store.removeFromHistory(id)
    fun removeFavorite(id: Int) { if (store.isFavorite(id)) store.toggleFavorite(id) }
    fun watchedEpisode(id: Int) = store.episode(id)
    fun position(id: Int, episode: Int) = store.position(id, episode)
    private fun ids(snapshot: WatchSnapshot): List<Int> = when (val tab = state.value.tab) {
        "Избранное" -> snapshot.library.values.filter { it.favorite }.map { it.animeId }.sorted()
        "История" -> snapshot.library.values.filter { it.watchedAt > 0 }.sortedByDescending { it.watchedAt }.map { it.animeId }
        else -> (snapshot.library.keys + snapshot.profile.shelves.keys).filter { snapshot.shelf(it)?.label == tab }
            .sortedByDescending { snapshot.library[it]?.watchedAt ?: 0L }
    }
    fun retry() { load(ids(store.snapshot.value)) }
    fun readBackup(input: suspend () -> String, result: (Boolean) -> Unit) {
        viewModelScope.launch {
            try { store.importJson(withContext(Dispatchers.IO) { input() }); result(true) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { result(false) }
        }
    }
    private fun load(ids: List<Int>) {
        refresh?.cancel()
        val cached = ids.mapNotNull(store::cachedAnime)
        mutableState.update { it.copy(anime = cached, pending = ids.isNotEmpty(), error = null) }
        refresh = viewModelScope.launch {
            try {
                val fresh = repo.byIds(ids)
                fresh.forEach(store::cacheAnime)
                // A partial server response cannot remove locally saved titles.
                val byId = cached.associateBy(Anime::id) + fresh.associateBy(Anime::id)
                mutableState.update { it.copy(anime = ids.mapNotNull(byId::get), pending = false) }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) {
                mutableState.update { it.copy(pending = false,
                    error = if (cached.isEmpty() && ids.isNotEmpty()) "Не удалось загрузить библиотеку" else null) }
            }
        }
    }
}
