package dev.animeflow.ui.state

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import dev.animeflow.AppContainer
import dev.animeflow.data.*
import dev.animeflow.data.local.AnimeJson
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

sealed interface Page {
    data object Home : Page
    data object Favorites : Page
    data object Search : Page
    data class Detail(val anime: Anime) : Page
    data class Player(val anime: Anime, val show: ProviderTitle, val episode: Episode) : Page
}

data class NavigationState(val page: Page = Page.Home, val origin: Page = Page.Home)

/** Small stable snapshots only; expiring playback URLs are never saved. */
object NavigationCodec {
    private fun tab(page: Page) = when (page) { Page.Favorites -> "library"; Page.Search -> "search"; else -> "home" }
    private fun tab(value: String): Page = when (value) { "library" -> Page.Favorites; "search" -> Page.Search; else -> Page.Home }
    fun encode(state: NavigationState): String = JSONObject().apply {
        put("schema", 1); put("origin", tab(state.origin))
        val page = state.page
        put("page", when (page) { is Page.Detail -> "detail"; is Page.Player -> "player"; else -> tab(page) })
        val anime = when (page) { is Page.Detail -> page.anime; is Page.Player -> page.anime; else -> null }
        // Details are reloaded from Room/network; keep the Android saved state bounded.
        anime?.let { put("anime", AnimeJson.encode(it.copy(synopsis = ""))) }
        if (page is Page.Player) {
            put("provider", page.show.provider); put("slug", page.show.slug)
            put("showTitle", page.show.title); put("originalTitle", page.show.originalTitle)
            put("showYear", page.show.year); put("score", page.show.score)
            put("episode", page.episode.number); put("episodeSlug", page.episode.slug)
            put("episodeTitle", page.episode.title)
        }
    }.toString()
    fun decode(value: String?): NavigationState = runCatching {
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
                        Episode(number, episodeSlug, row.optString("episodeTitle")))
                }
            }
            else -> tab(kind)
        }
        NavigationState(page, origin)
    }.getOrDefault(NavigationState())
}

class AppViewModel(private val saved: SavedStateHandle, val container: AppContainer) : ViewModel() {
    private val mutableNavigation = MutableStateFlow(NavigationCodec.decode(saved["navigation"]))
    val navigation = mutableNavigation.asStateFlow()
    private fun navigate(state: NavigationState) {
        saved["navigation"] = NavigationCodec.encode(state)
        mutableNavigation.value = state
    }
    fun tab(page: Page) = navigate(NavigationState(page))
    fun open(anime: Anime) {
        container.store.cacheAnime(anime)
        container.discovery.open(anime)
        navigate(NavigationState(Page.Detail(anime), navigation.value.page))
    }
    fun play(anime: Anime, show: ProviderTitle, episode: Episode) =
        navigate(navigation.value.copy(page = Page.Player(anime, show, episode)))
    fun next(episode: Episode) {
        val current = navigation.value.page as? Page.Player ?: return
        navigate(navigation.value.copy(page = current.copy(episode = episode)))
    }
    fun back() {
        val state = navigation.value
        navigate(state.copy(page = when (val page = state.page) {
            is Page.Player -> Page.Detail(page.anime)
            is Page.Detail -> state.origin
            else -> Page.Home
        }))
    }
}
