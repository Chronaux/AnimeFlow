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

    @Test fun thumbnailsAcceptHashesPathsAndUrls() {
        fun read(value: String) = kaaThumbnail(JSONObject().put("thumbnail", value))
        assertEquals("https://kaa.lt/image/thumbnail/a/b.webp", read("a/b"))
        assertEquals("https://kaa.lt/image/thumbnail/a.webp", read("/image/thumbnail/a.webp"))
        assertEquals("https://cdn.example/a.jpg", read("https://cdn.example/a.jpg"))
        assertEquals("", read("../a"))
        assertEquals("https://kaa.lt/image/thumbnail/b.png",
            kaaThumbnail(JSONObject("""{"thumbnail":{"sm":null,"lg":"b.png"}}""")))
    }

    @Test fun matchExplicitEpisodeNumbersOnly() {
        val rows = org.json.JSONArray("""[
            {"title":"Episode 12 - Finale","thumbnail":"https://cdn.example/12"},
            {"title":"Episode 1.5 - Special","thumbnail":"https://cdn.example/special"},
            {"title":"Extra","thumbnail":"https://cdn.example/extra"},
            {"title":"Episode 2","thumbnail":"http://cdn.example/2"},
            {"title":"Ep. 03","thumbnail":"https://cdn.example/3"}
        ]""")
        assertEquals(mapOf(12 to "https://cdn.example/12", 3 to "https://cdn.example/3"), streamingMetadata(rows).mapValues { it.value.thumbnail })
    }
    @Test fun explicitSeasonsAndSpecialsCannotWinByFuzzyTitleAlone() {
        val show = Anime(1,"Show Season 2","Show Season 2","Show 2nd Season","","","",2025,90,12,emptyList(),format="TV")
        assertFalse(compatibleEdition(show,"Show Season 3","", "tv"))
        assertFalse(compatibleEdition(show,"Show Season 2","", "movie"))
        assertTrue(compatibleEdition(show,"Show 2","", "tv"))
    }
}
