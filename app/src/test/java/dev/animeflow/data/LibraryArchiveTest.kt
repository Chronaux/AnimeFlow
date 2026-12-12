package dev.animeflow.data

import dev.animeflow.data.local.*
import dev.animeflow.player.SkipTimes
import kotlinx.collections.immutable.persistentMapOf
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LibraryArchiveTest {
    private val item = Anime(1,"One","","","","https://img.example/1.jpg","",2024,85,12,listOf("Drama"), status = "FINISHED")
    private val snapshot = WatchSnapshot(mapOf(1 to item), mapOf(1 to LibraryEntity(1, true, 12, 1000)),
        persistentMapOf((1 to 12) to ProgressEntity(1,12,0,true)), LibraryProfile(mapOf(2 to Shelf.PLANNED),
            mapOf(1 to 9), listOf("Frieren"), blur = true, hidden = setOf(HomeSection.NEW)))
    private val archive = LibraryArchive(snapshot, PlayerSettings(1.5f,"en","ja",1080,110,false))

    @Test fun backupRoundTripAndFinish() {
        assertEquals(archive, LibraryArchive.decode(archive.encode()))
        assertEquals(Shelf.DONE, snapshot.shelf(1))
        assertEquals(Shelf.PLANNED, snapshot.shelf(2))
    }

    @Test fun invalidBackupIsRejectedBeforeMerging() {
        val root = JSONObject(archive.encode())
        assertTrue(runCatching { LibraryArchive.decode(root.put("schema",2).toString()) }.isFailure)
        root.put("schema",1).getJSONArray("progress").getJSONObject(0).put("episode",-1)
        assertTrue(runCatching { LibraryArchive.decode(root.toString()) }.isFailure)
    }

    @Test fun mismatchedSkipTimesAreIgnored() {
        val row = JSONObject("""{"results":[{"skipType":"op","interval":{"startTime":3,"endTime":92.4},"episodeLength":1440}]}""")
        assertEquals(92400L, SkipTimes.parse(row, 1441000L).single().end)
        assertTrue(SkipTimes.parse(row, 1400000L).isEmpty())
    }

    @Test fun seasonalQueriesKeepValidArguments() {
        val season = buildAniListDiscoverPayload("",false,status="THIS_SEASON").getString("query")
        assertTrue(season.contains("seasonYear:"))
        assertFalse(season.contains("THIS_SEASON"))
        val finished = buildAniListDiscoverPayload("",false,status="RECENT")
        assertTrue(finished.getString("query").contains("END_DATE_DESC"))
        assertEquals("FINISHED", finished.getJSONObject("variables").getString("status"))
    }
}
