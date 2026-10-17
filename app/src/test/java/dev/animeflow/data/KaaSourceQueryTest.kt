package dev.animeflow.data

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class KaaSourceQueryTest {
    private val source = KaaSource()

    @Test fun searchTermsIncludeShortSteelBallRunName() {
        val show = Anime(
            id = 210482,
            title = "STEEL BALL RUN JoJo's Bizarre Adventure 1st STAGE",
            englishTitle = "STEEL BALL RUN JoJo's Bizarre Adventure 1st STAGE",
            romajiTitle = "JoJo no Kimyou na Bouken Steel Ball Run 1st STAGE",
            synopsis = "", cover = "", banner = "", year = 2026,
            rating = null, episodes = 5, genres = emptyList()
        )
        assertTrue(source.searchTerms(show).any { it.equals("Steel Ball Run", true) })
        assertTrue(source.searchTerms(show).any { it.equals("JoJo no Kimyou", true) })
    }

    @Test fun kaaPaginationUsesFirstEpisodeInsteadOfPageNumber() {
        assertEquals(51, source.pageStart(JSONObject("""{"number":2,"eps":[51,100]}""")))
        assertEquals(2, source.pageStart(JSONObject("""{"number":2}""")))
    }
}
