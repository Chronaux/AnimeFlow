package dev.animeflow.data

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.animeflow.data.local.AnimeJson
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class WatchStoreMigrationTest {
    @Test fun migrationAndReopenPreserveDataWithoutReimportingOldValues() = runBlocking {
        withTimeout(30_000) {
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val name = "migration-test-${UUID.randomUUID()}"
            val legacyName = "$name-legacy"
            val prefs = context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
            val anime = Anime(701, "Offline title", "Offline title", "Title", "Saved synopsis", "", "", 2025, 90, 12, emptyList())
            prefs.edit().putBoolean("fav_701", true).putInt("episode_701", 3)
                .putLong("position_701_3", 120_000).putBoolean("completed_701_2", true)
                .putString("recent_titles", "[701]").putString("meta_701", AnimeJson.encode(anime))
                .putFloat("player_speed", 1.5f).putString("player_subtitles", "off")
                .putString("player_audio", "ja").putInt("player_quality_height", 720)
                .putInt("player_subtitle_size", 125).putBoolean("player_autonext", false).commit()
            var store = WatchStore(context, name, legacyName)
            try {
                store.awaitReady()
                assertTrue(store.isFavorite(701))
                assertEquals(120_000L, store.position(701, 3))
                assertTrue(store.isCompleted(701, 2))
                assertEquals(anime, store.cachedAnime(701))
                assertEquals(listOf(701), store.recentIds())
                assertEquals(1.5f, store.playbackSpeed(), .001f)
                assertEquals("off", store.subtitleLanguage())
                assertEquals("ja", store.audioLanguage())
                assertEquals(720, store.qualityHeight())
                assertEquals(125, store.subtitleSize())
                assertFalse(store.autoNext())
                store.toggleFavorite(701)
                store.save(701, 3, 130_000)
                store.save(701, 3, 140_000)
                store.setPlaybackSpeed(1.25f)
                store.setSubtitleLanguage("en")
                store.profile { it.copy(skipOpenings = true, skipEndings = false, skipHints = false) }
                // A less complete catalog card must not erase cached details.
                store.cacheAnime(anime.copy(synopsis = ""))
                store.shutdown()
                store = WatchStore(context, name, legacyName)
                store.awaitReady()
                assertFalse(store.isFavorite(701))
                assertEquals(140_000L, store.position(701, 3))
                assertEquals(1.25f, store.playbackSpeed(), .001f)
                assertEquals("en", store.subtitleLanguage())
                assertTrue(store.snapshot.value.profile.skipOpenings)
                assertFalse(store.snapshot.value.profile.skipEndings)
                assertFalse(store.snapshot.value.profile.skipHints)
                assertEquals("Saved synopsis", store.cachedAnime(701)?.synopsis)
                val copy = store.exportJson().toString(Charsets.UTF_8)
                store.save(701, 3, 150_000)
                store.setPlaybackSpeed(2f)
                store.profile { it.copy(skipOpenings = false, skipEndings = true) }
                store.importJson(copy)
                assertTrue(store.snapshot.value.profile.skipOpenings)
                assertFalse(store.snapshot.value.profile.skipEndings)
                assertEquals(150_000L, store.position(701, 3))
                assertEquals(1.25f, store.playbackSpeed(), .001f)
                assertTrue("Legacy recovery data must remain intact", prefs.getBoolean("fav_701", false))
            } finally {
                store.shutdown()
                context.deleteDatabase("$name.db")
                context.preferencesDataStoreFile("$name-settings").delete()
                prefs.edit().clear().commit()
            }
        }
    }
}
