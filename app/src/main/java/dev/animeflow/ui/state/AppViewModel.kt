package dev.animeflow.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.animeflow.AppContainer
import dev.animeflow.data.*
import dev.animeflow.data.local.AnimeJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.*
import org.json.JSONObject

sealed interface Page {
    data object Home : Page
    data object Favorites : Page
    data object Search : Page
    data class Detail(val anime: Anime) : Page
    data class Player(val anime: Anime, val show: ProviderTitle, val episode: Episode,
        val direct: Boolean = false) : Page
}

data class NavigationState(val page: Page = Page.Home, val origin: Page = Page.Home,
    val mini: Page.Player? = null) {
    val player get() = page as? Page.Player ?: mini
    fun minimize() = if (page is Page.Player) NavigationState(origin, mini = page) else this
    fun expand() = mini?.let { NavigationState(it, if (page is Page.Detail) origin else page) } ?: this
    fun next(episode: Episode) = when {
        page is Page.Player -> copy(page = page.copy(episode = episode))
        mini != null -> copy(mini = mini.copy(episode = episode))
        else -> this
    }
}

/** Small stable snapshots only; expiring playback URLs are never saved. */
object NavigationCodec {
    private fun tab(page: Page) = when (page) { Page.Favorites -> "library"; Page.Search -> "search"; else -> "home" }
    private fun tab(value: String): Page = when (value) { "library" -> Page.Favorites; "search" -> Page.Search; else -> Page.Home }
    fun encode(state: NavigationState): String = JSONObject().apply {
        put("schema", 1); put("origin", tab(state.origin))
        state.mini?.let { put("mini", encode(NavigationState(it))) }
        val page = state.page
        put("page", when (page) { is Page.Detail -> "detail"; is Page.Player -> "player"; else -> tab(page) })
        val anime = when (page) { is Page.Detail -> page.anime; is Page.Player -> page.anime; else -> null }
        // Details are reloaded from Room/network; keep the Android saved state bounded.
        anime?.let { put("anime", AnimeJson.encode(it.copy(synopsis = ""))) }
        if (page is Page.Player) {
            put("direct", page.direct)
            put("provider", page.show.provider); put("slug", page.show.slug)
            put("showTitle", page.show.title); put("originalTitle", page.show.originalTitle)
            put("showYear", page.show.year); put("score", page.show.score)
            put("episode", page.episode.number); put("episodeSlug", page.episode.slug)
            put("episodeTitle", page.episode.title)
        }
    }.toString()
    fun decode(value: String?): NavigationState = read(value, true)
    private fun read(value: String?, allowMini: Boolean): NavigationState = runCatching {
        if (value == null) return NavigationState()
        val row = JSONObject(value)
        require(row.optInt("schema") == 1)
        val origin = tab(row.optString("origin"))
        val page = when (val kind = row.getString("page")) {
            "detail", "player" -> {
                val anime = requireNotNull(AnimeJson.decode(row.getString("anime")))
                if (kind == "detail") Page.Detail(anime) else {
                    val provider = row.getString("provider")
                    val slug = row.getString("slug")
                    val number = row.getInt("episode")
                    val episodeSlug = row.getString("episodeSlug")
                    require(number > 0 && slug.isNotBlank() && episodeSlug.isNotBlank())
                    require(provider in listOf("kaa", "anipm", "anipm-pk", "dunya") || provider.startsWith("anivexa:"))
                    Page.Player(anime, ProviderTitle(slug, row.optString("showTitle"), row.optString("originalTitle"),
                        row.optInt("showYear").takeIf { it > 0 }, row.optInt("score"), provider),
                        Episode(number, episodeSlug, row.optString("episodeTitle")), row.optBoolean("direct"))
                }
            }
            else -> tab(kind)
        }
        val mini = if (allowMini && page !is Page.Player && row.has("mini"))
            read(row.optString("mini"), false).page as? Page.Player else null
        NavigationState(page, origin, mini)
    }.getOrDefault(NavigationState())
}

class AppViewModel(private val saved: SavedStateHandle, val container: AppContainer) : ViewModel() {
    private val mutableNavigation = MutableStateFlow(NavigationCodec.decode(saved["navigation"]))
    val navigation = mutableNavigation.asStateFlow()
    private val mutableResuming = MutableStateFlow<Anime?>(null)
    val resuming = mutableResuming.asStateFlow()
    private var resumeJob: Job? = null
    fun cancelResume() {
        resumeJob?.cancel()
        resumeJob = null
        if (mutableResuming.value != null) container.discovery.stopScan()
        mutableResuming.value = null
    }

    fun resume(anime: Anime) {
        if (navigation.value.page != Page.Home || resuming.value != null) return
        val store = container.store
        val last = store.episode(anime.id)
        val number = resumeNumber(last, store.isCompleted(anime.id, last), store.position(anime.id, last))
        val mini = navigation.value.mini
        if (mini?.anime?.id == anime.id && mini.episode.number == number) { expand(); return }
        previousDetails.clear()
        mutableResuming.value = anime
        container.discovery.open(anime)
        resumeJob = viewModelScope.launch {
            val match = container.sources.resumeEpisode(anime, number, container.discovery.observe(anime.id))
            ensureActive()
            mutableResuming.value = null
            resumeJob = null
            if (match == null) {
                // Keep the list and manual source choice available if the next number is missing.
                open(anime)
            } else {
                container.discovery.stopScan()
                navigate(NavigationState(Page.Player(anime, match.title, match.episode, direct = true)))
            }
        }
    }
    override fun onCleared() = cancelResume()
    private fun navigate(state: NavigationState) {
        cancelResume()
        saved["navigation"] = NavigationCodec.encode(state)
        mutableNavigation.value = state
    }
    fun tab(page: Page) = navigate(NavigationState(page, mini = navigation.value.mini))
    fun minimize() = navigate(navigation.value.minimize())
    fun expand() = navigate(navigation.value.expand())
    fun dismissMini() = navigate(navigation.value.copy(mini = null))
    private val previousDetails = ArrayDeque<Anime>()
    fun open(anime: Anime) {
        cancelResume()
        val previous = navigation.value.page as? Page.Detail
        if (previous != null) {
            if (previousDetails.size >= 12) previousDetails.removeFirst()
            previousDetails.addLast(previous.anime)
        } else previousDetails.clear()
        container.store.cacheAnime(anime)
        container.discovery.open(anime)
        navigate(NavigationState(Page.Detail(anime), if (previous == null) navigation.value.page else navigation.value.origin, navigation.value.mini))
    }
    fun play(anime: Anime, show: ProviderTitle, episode: Episode) {
        container.discovery.stopScan()
        navigate(NavigationState(Page.Player(anime, show, episode), navigation.value.origin))
    }
    fun next(episode: Episode) = navigate(navigation.value.next(episode))
    fun back() {
        val state = navigation.value
        navigate(state.copy(page = when (val page = state.page) {
            is Page.Player -> if (page.direct) state.origin else Page.Detail(page.anime)
            is Page.Detail -> previousDetails.removeLastOrNull()?.let { Page.Detail(it) } ?: state.origin
            else -> Page.Home
        }))
    }
}
