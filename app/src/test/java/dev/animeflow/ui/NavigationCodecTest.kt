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
    @Test fun directlyResumedPlaybackKeepsItsOriginAndDoesNotSaveStreamLinks() {
        val page = Page.Player(anime, ProviderTitle("s", "Title", "", 2025, 95),
            Episode(4, "four", ""), direct = true)
        val restored = NavigationCodec.decode(NavigationCodec.encode(NavigationState(page).minimize()))
        assertEquals(page, restored.expand().page)
        assertEquals(Page.Home, restored.expand().origin)
        assertEquals(5, resumeNumber(4, true, 0))
        assertEquals(4, resumeNumber(4, true, 10_000))
        assertEquals(4, resumeNumber(4, false, 0))
    }
    @Test fun everyTopLevelTabAndDetailOriginSurvivesSerialization() {
        for (tab in listOf(Page.Home, Page.Search, Page.Favorites)) {
            val state = NavigationState(tab)
            assertEquals(state, NavigationCodec.decode(NavigationCodec.encode(state)))
            val detail = NavigationState(Page.Detail(anime), tab)
            assertEquals(detail, NavigationCodec.decode(NavigationCodec.encode(detail)))
        }
    }
    @Test fun miniPlayerUsesTheSameEpisodeAcrossTabsAndRecreation() {
        val player = Page.Player(anime, ProviderTitle("7:settlar:11", "Title", "", 2025, 100, "anipm-pk"),
            Episode(1, "1", "First"))
        val mini = NavigationState(player, Page.Search).minimize()
        assertEquals(Page.Search, mini.page)
        val next = mini.copy(page = Page.Favorites).next(Episode(2, "2", "Second"))
        val restored = NavigationCodec.decode(NavigationCodec.encode(next))
        assertEquals(next, restored)
        assertEquals(2, restored.player?.episode?.number)
        assertEquals(Page.Favorites, restored.expand().origin)
        assertNull(restored.expand().mini)
    }
}
