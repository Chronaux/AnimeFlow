package dev.animeflow.player

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.data.*
import java.io.File
import kotlinx.coroutines.*
import org.junit.Test
import org.junit.runner.RunWith

/** Diagnostic only. Availability varies by runner and region. No URLs or session data. */
@RunWith(AndroidJUnit4::class)
class SourceAvailabilityTest {
    @Test fun measureColdDiscoveryFromEmulator() = runBlocking {
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "player-ui")
        dir.mkdirs()
        val report = File(dir, "availability.txt")
        report.writeText("AniList ID | elapsed ms | verified provider | response ms | English subtitles\n")
        val sources = SourceResolver()
        val anime = Anime(154587, "Frieren: Beyond Journey’s End", "Frieren: Beyond Journey’s End",
            "Sousou no Frieren", "", "", "", 2023, 93, 28, listOf("Adventure"), 52991)
        val start = android.os.SystemClock.elapsedRealtime()
        try {
            withTimeoutOrNull(25_000) {
                sources.discoverAvailable(anime) { show ->
                    val elapsed = android.os.SystemClock.elapsedRealtime() - start
                    report.appendText("${anime.id} | $elapsed | ${show.provider} | ${show.latencyMs} | ${show.hasEnglishSubs}\n")
                }
                true
            } ?: report.appendText("Time budget reached\n")
        } catch (_: SourceException) { report.appendText("No verified responses\n") }
        for (error in sources.failures.value) report.appendText("${error.provider} | ${error.kind}\n")
        Unit
    }
}
