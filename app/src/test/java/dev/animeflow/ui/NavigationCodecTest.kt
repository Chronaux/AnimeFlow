package dev.animeflow.ui

import dev.animeflow.data.*
import dev.animeflow.ui.state.*
import org.junit.Assert.*
import org.junit.Test

class NavigationCodecTest {
    private val anime = Anime(7, "Title", "Title", "Title", "", "", "", 2025, 90, 12, emptyList())
    @Test fun playerSnapshotRestoresProviderEpisodeAndReturnTabWithoutMediaUrls() {
        val state = NavigationState(Page.Player(anime, ProviderTitle("show", "Title", "Title", 2025, 90, "anipm"),
            Episode(3, "episode-three", "Third")), Page.Search)
        val encoded = NavigationCodec.encode(state)
        assertEquals(state, NavigationCodec.decode(encoded))
        assertFalse(encoded.contains("https://"))
    }
    @Test fun invalidSnapshotFallsBackToHome() {
        for (value in listOf(null, "broken", "{}", """{"schema":99,"page":"player"}"""))
            assertEquals(NavigationState(), NavigationCodec.decode(value))
    }
    @Test fun everyTopLevelTabAndDetailOriginSurvivesSerialization() {
        for (tab in listOf(Page.Home, Page.Search, Page.Favorites)) {
            val state = NavigationState(tab)
            assertEquals(state, NavigationCodec.decode(NavigationCodec.encode(state)))
            val detail = NavigationState(Page.Detail(anime), tab)
            assertEquals(detail, NavigationCodec.decode(NavigationCodec.encode(detail)))
        }
    }
}
