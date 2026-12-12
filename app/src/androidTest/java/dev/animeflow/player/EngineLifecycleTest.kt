package dev.animeflow.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.data.*
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

/** Native resource/position semantics do not depend on a reachable streaming provider. */
@RunWith(AndroidJUnit4::class)
class EngineLifecycleTest {
    @Test fun metadataAndLifecycleKeepPlayerButDifferentHeadersReplaceItAndPreservePosition() = runBlocking {
        withTimeout(30_000) {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val context = instrumentation.targetContext
            val name = "engine-test-${UUID.randomUUID()}"
            val store = WatchStore(context, name, "$name-legacy")
            store.awaitReady()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            try {
                instrumentation.runOnMainSync {
                    val engine = Media3PlaybackEngine(context, store, scope)
                    try {
                        val stream = StreamInfo("https://example.invalid/video.m3u8", "https://one.invalid/", "https://one.invalid", "Fixture")
                        engine.play(7, 1, stream)
                        val player = requireNotNull(engine.player.value)
                        player.seekTo(12_345); player.pause(); player.volume = .35f
                        engine.onStop(); engine.onStart()
                        assertSame(player, engine.player.value)
                        assertFalse(player.playWhenReady)
                        val enriched = stream.copy(subtitles = listOf(SubtitleTrack("en", "English", "https://example.invalid/en.vtt")))
                        engine.play(7, 1, enriched)
                        assertSame(player, engine.player.value)
                        assertFalse(player.playWhenReady)
                        assertEquals(12_345L, player.currentPosition)
                        engine.play(7, 1, enriched.copy(referer = "https://two.invalid/"))
                        assertNotSame(player, engine.player.value)
                        assertEquals(12_345L, engine.player.value?.currentPosition)
                        assertFalse(engine.player.value!!.playWhenReady)
                        assertEquals(.35f, engine.player.value!!.volume, .001f)
                        engine.clear()
                        assertNull(engine.player.value)
                    } finally { engine.close() }
                }
                store.flush()
                assertEquals(12_345L, store.position(7, 1))
            } finally {
                scope.cancel(); store.shutdown(); context.deleteDatabase("$name.db")
                context.preferencesDataStoreFile("$name-settings").delete()
            }
        }
    }
}
