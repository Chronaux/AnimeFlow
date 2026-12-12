package dev.animeflow.player

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.data.Episode
import dev.animeflow.data.EpisodeArt
import dev.animeflow.data.Anime
import dev.animeflow.data.AniPmSource
import dev.animeflow.data.WatchStore
import dev.animeflow.data.StreamRanking
import dev.animeflow.ui.AnimeFeedCard
import dev.animeflow.ui.Brand
import dev.animeflow.ui.FeaturedTitle
import dev.animeflow.ui.AnimeCompactCard
import dev.animeflow.ui.AnimeWideArtwork
import dev.animeflow.ui.CatalogTransition
import dev.animeflow.ui.ContinueWatchingStrip
import dev.animeflow.ui.state.Page
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assume.assumeTrue
import dev.animeflow.ui.AnimeFlowTheme
import dev.animeflow.ui.PageBg
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Deterministic native UI fixtures exercise the same controls/episode list as production. */
@RunWith(AndroidJUnit4::class)
class PlayerUiTest {
    @get:Rule val compose = createComposeRule()
    @Test fun compactEpisodeListWithLiveSeasonMetadata() {
        val show = Anime(140960, "SPY x FAMILY", "SPY x FAMILY", "SPY x FAMILY",
            "A spy assembles a family for his mission.", "", "", 2022, null, 12, emptyList(), malId = 50265)
        val episodes = (1..12).map { Episode(it, "ep$it", "Episode $it", durationSeconds = 1465) }
        // Network availability is diagnostic. The same layout must work offline.
        val rows = runBlocking { EpisodeArt.load(show.id, show.malId, show.episodes) }
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "player-ui")
        dir.mkdirs()
        File(dir, "episode-titles.txt").writeText(episodes.joinToString("\n") {
            "${it.number} ${rows[it.number]?.title.orEmpty()}"
        })
        var favorite by mutableStateOf(false)
        compose.setContent { TestScene {
            BoxWithConstraints(Modifier.fillMaxSize().systemBarsPadding()) {
                // Reproduce the 394 × 790 dp area between the system bars.
                val scale = minOf(constraints.maxWidth / 394f, constraints.maxHeight / 790f)
                CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
                    Column(Modifier.size(394.dp, 790.dp)) {
                        PlayerChrome(PlayerChromeState(98_000, 1_449_000, canSeek = true), 1, false,
                            onPlayPause = {}, onSeek = {}, onSkip = {}, onToggleFullscreen = {},
                            onInteraction = {}, onScrubbing = {}, settings = {
                                PlayerIconButton(Icons.Default.Settings, "Настройки плеера", {})
                            }, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                            title = show.title, onMinimize = {}, onAutoNextChange = {},
                            onCaptions = {}, onNextEpisode = {}, onServers = {}, serverCount = 6)
                        Row(Modifier.fillMaxWidth().height(40.dp).background(dev.animeflow.ui.SurfaceOne)
                            .padding(horizontal = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                            Text("Ani.pm · soft-subs", Modifier.weight(1f))
                            Text("1080p · English", color = dev.animeflow.ui.Iris)
                        }
                        PlayerEpisodes(show.title, episodes.first(), episodes, false, null, emptyMap(),
                            onSelect = {}, onRetry = {}, modifier = Modifier.weight(1f), synopsis = show.synopsis,
                            favorite = favorite, onFavorite = { favorite = !favorite }, anime = show)
                    }
                }
            }
        } }
        compose.onNodeWithTag("player-episode-search").assertDoesNotExist()
        compose.onNodeWithText("Episode 1", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("episode-5").assertIsDisplayed()
        val fifth = compose.onNodeWithTag("episode-5").fetchSemanticsNode()
        assertTrue(fifth.boundsInRoot.height >= fifth.size.height - 1f)
        rows[1]?.title?.takeIf { it.isNotBlank() }?.let { name ->
            compose.waitUntil(5000) { compose.onAllNodesWithText(name, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
        }
        screenshot("spy-family-episodes")
        compose.onNodeWithContentDescription("В избранное").performClick()
        compose.onNodeWithContentDescription("Убрать из избранного").assertExists()
        compose.onNodeWithContentDescription("Описание").performClick()
        compose.onNodeWithText(show.synopsis).assertIsDisplayed()
    }


    private fun screenshot(name: String, fullWindow: Boolean = false) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "player-ui")
        folder.mkdirs()
        (if (fullWindow) instrumentation.uiAutomation.takeScreenshot() else compose.onRoot().captureToImage().asAndroidBitmap()).let { bitmap ->
            File(folder,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }

    @Composable
    private fun TestScene(content: @Composable () -> Unit) {
        AnimeFlowTheme { Surface(Modifier.fillMaxSize(), color=PageBg) { content() } }
    }

    @Test fun themedControlsAndDirectEpisodeSelection() {
        val episodes = (1..60).map { Episode(it,"ep$it", "Episode title $it",25) }
        var current by mutableStateOf(episodes[2])
        var playing by mutableStateOf(false)
        var settings = false
        var fullscreen = false
        var skip = 0L
        compose.setContent {
            TestScene {
                Column(Modifier.fillMaxSize().background(PageBg).statusBarsPadding().navigationBarsPadding()) {
                    PlayerChrome(PlayerChromeState(60_000,1_512_000,playing=playing,canSeek=true,bufferedPositionMs=240_000),
                        current.number, fullscreen=false,
                        onPlayPause={playing=!playing}, onSeek={}, onSkip={skip=it},
                        onToggleFullscreen={fullscreen=true}, onInteraction={}, onScrubbing={},
                        settings={PlayerIconButton(Icons.Default.Settings,"Настройки плеера",{settings=true})},
                        modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f))
                    PlayerEpisodes("STEEL BALL RUN · JoJo’s Bizarre Adventure",current,episodes,false,null,
                        emptyMap(),onSelect={current=it},onRetry={},modifier=Modifier.weight(1f))
                }
            }
        }
        compose.onNodeWithContentDescription("Воспроизвести").performClick()
        compose.onNodeWithContentDescription("Пауза").assertExists()
        compose.onNodeWithContentDescription("Вперёд на 10 секунд").performClick()
        compose.runOnIdle { assertEquals(10_000L,skip) }
        compose.onNodeWithContentDescription("Настройки плеера").performClick()
        compose.runOnIdle { assertTrue(settings) }
        screenshot("player-portrait")
        compose.onNodeWithContentDescription("Следующая серия").performClick()
        compose.runOnIdle { assertEquals(4,current.number) }
        compose.onNodeWithContentDescription("Поиск серий").performClick()
        compose.onNodeWithTag("player-episode-search").performTextInput("17")
        screenshot("episode-search")
        compose.onNodeWithTag("episode-17").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(17,current.number) }
        compose.onNodeWithTag("episode-17").assertIsDisplayed()
        compose.onNodeWithTag("player-episode-search").assertDoesNotExist()
        compose.onNodeWithContentDescription("Во весь экран").performClick()
        compose.runOnIdle { assertTrue(fullscreen) }
    }

    @Test fun bufferingAndLoadingUseTheAppPalette() {
        compose.setContent {
            TestScene {
                Column(Modifier.fillMaxSize().background(PageBg).statusBarsPadding()) {
                    PlayerChrome(PlayerChromeState(buffering=true),3,false,onPlayPause={},onSeek={},
                        onSkip={},onToggleFullscreen={},onInteraction={},onScrubbing={},
                        settings={PlayerIconButton(Icons.Default.Settings,"Настройки плеера",{})},
                        modifier=Modifier.fillMaxWidth().aspectRatio(16f/9f))
                    Box(Modifier.fillMaxWidth().height(160.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
                        PlayerLoadingIndicator("Подключаем видеопоток…")
                    }
                }
            }
        }
        compose.onNodeWithText("Буферизация…").assertExists()
        compose.onNodeWithContentDescription("Вперёд на 10 секунд").assertIsNotEnabled()
        screenshot("player-loading")
    }
    @Test fun videoGesturesSeekInBothDirectionsAndRestoreSpeedOnRelease() {
        var delta = 0L
        var holding by mutableStateOf(false)
        val holdEvents = mutableListOf<Boolean>()
        var taps = 0
        compose.setContent { TestScene {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
                PlayerGestureSurface(true, onTap={taps++}, onSkip={delta+=it}, onHoldSpeed={holding=it;holdEvents+=it}, modifier=Modifier.fillMaxSize())
            }
        } }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput {
            doubleClick(Offset(width * .85f, height * .5f))
        }
        compose.runOnIdle { assertEquals(10_000L,delta) }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput {
            doubleClick(Offset(width * .15f, height * .5f))
        }
        compose.runOnIdle { assertEquals(0L,delta) }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput { longClick(center, durationMillis=800) }
        compose.runOnIdle { assertTrue(holdEvents.contains(true)); assertFalse(holding) }
    }

    @Test fun speedHoldIsIndependentOfSeekingAndRestoredOnPointerCancellation() {
        var speed = 1.25f
        val changes = mutableListOf<Float>()
        compose.setContent { TestScene {
            PlayerGestureSurface(canSeek = false, onTap = {}, onSkip = { error("Unexpected seek") },
                onHoldSpeed = { speed = if (it) 2f else 1.25f; changes += speed },
                modifier = Modifier.fillMaxSize())
        } }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput {
            down(center)
            advanceEventTime(900)
            moveTo(center)
            cancel()
        }
        compose.runOnIdle { assertEquals(listOf(2f, 1.25f), changes) }
    }

    @Test fun continueStripSeparatesPlaybackFromDetailsForBothLayouts() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "resume-test-${java.util.UUID.randomUUID()}"
        val store = WatchStore(context, name, "$name-legacy")
        val anime = Anime(50, "First", "First", "", "", "", "", 2025, 85, 12, emptyList())
        val actions = mutableListOf<String>()
        try {
            runBlocking { store.awaitReady() }
            compose.runOnUiThread { store.recordWatch(anime); store.save(50, 3, 60_000) }
            compose.setContent { TestScene {
                Column(Modifier.fillMaxSize().statusBarsPadding()) {
                    ContinueWatchingStrip(store, { actions += "play ${it.id}" }, { actions += "info ${it.id}" })
                }
            } }
            compose.onNodeWithText("Продолжить").performClick()
            compose.onNodeWithContentDescription("О тайтле First").performClick()
            compose.runOnIdle {
                store.recordWatch(anime.copy(id = 51, title = "Second"))
                store.markCompleted(51, 4)
            }
            compose.onNodeWithText("Далее · серия 5").performClick()
            compose.onNodeWithContentDescription("О тайтле Second").performClick()
            compose.runOnIdle { assertEquals(listOf("play 50", "info 50", "play 51", "info 51"), actions) }
            screenshot("continue-watching")
        } finally {
            runBlocking { store.shutdown() }
            context.deleteDatabase("$name.db")
            context.preferencesDataStoreFile("$name-settings").delete()
        }
    }

    @Test fun catalogUsesCompactWideFeedCards() {
        val anime = Anime(154587,"Frieren: Beyond Journey’s End","Frieren","Sousou no Frieren","","","",2023,93,28,listOf("Adventure"),52991)
        var opened = false
        compose.setContent { TestScene {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                AnimeFeedCard(anime,onClick={opened=true})
            }
        } }
        compose.onNodeWithText(anime.title).assertExists()
        screenshot("catalog-feed")
        compose.onNodeWithText(anime.title).performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun featuredCardSeparatesBookmarkFromDetailsAtLargeFont() {
        val artwork = "android.resource://dev.animeflow/${dev.animeflow.R.drawable.af_mark}"
        val anime = Anime(1, "Очень длинное название сериала для проверки переноса слов", "", "", "",
            "", artwork, 2026, 90, 24, listOf("Adventure", "Comedy"))
        var opened = false
        var saved by mutableStateOf(false)
        compose.setContent { TestScene {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                Column(Modifier.width(320.dp).statusBarsPadding()) {
                    Brand({}, true, {})
                    FeaturedTitle(anime, saved, { opened = true }, { saved = !saved })
                }
            }
        } }
        compose.onNodeWithText("AnimeFlow").assertIsDisplayed()
        compose.onNodeWithContentDescription("Сохранить в избранное").performClick()
        compose.onNodeWithContentDescription("Убрать из избранного").assertIsDisplayed()
        compose.runOnIdle { assertFalse(opened) }
        screenshot("featured-large-font")
        compose.onNodeWithText(anime.title).assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(opened) }
    }

    @Test fun posterTransitionsFromListAndGridAtLargeFont() {
        val artwork = "android.resource://dev.animeflow/${dev.animeflow.R.drawable.ic_launcher_foreground}"
        val anime = Anime(1, "Тестовый тайтл", "", "", "", artwork, artwork, 2023, 93, 28, emptyList())
        var screen by mutableStateOf<Page>(Page.Home)
        var grid by mutableStateOf(false)
        compose.setContent { TestScene {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 1.4f)) {
                Column(Modifier.widthIn(max = 320.dp).statusBarsPadding()) {
                    CatalogTransition(screen) { page ->
                        if (page is Page.Detail) {
                            Column {
                                AnimeWideArtwork(page.anime, Modifier.fillMaxWidth().aspectRatio(1.9f))
                                TextButton(onClick = { screen = Page.Home }) { Text("К каталогу") }
                            }
                        } else {
                            val open = { screen = Page.Detail(anime) }
                            if (grid) Box(Modifier.width(136.dp)) { AnimeCompactCard(anime, open) }
                            else AnimeFeedCard(anime, open)
                        }
                    }
                }
            }
        } }
        repeat(2) { pass ->
            compose.runOnIdle { grid = pass == 1 }
            compose.onNodeWithText(anime.title).assertIsDisplayed().performClick()
            compose.onNodeWithText("К каталогу").assertIsDisplayed()
            if (pass == 0) screenshot("poster-large-font")
            compose.onNodeWithText("К каталогу").performClick()
            compose.onNodeWithText(anime.title).assertIsDisplayed()
        }
    }

    @Test fun liveBackupCanPlayJapaneseVideoWithEnglishSubtitlesWhenCdnIsReachable() {
        val anime = Anime(154587,"Frieren: Beyond Journey’s End","Frieren: Beyond Journey’s End","Sousou no Frieren","","","",2023,93,28,listOf("Adventure"),52991)
        val stream = runBlocking {
            try { withTimeoutOrNull(35_000) {
                val adapter = AniPmSource()
                val show = adapter.show(anime) ?: return@withTimeoutOrNull null
                val episode = adapter.episodes(show).firstOrNull() ?: return@withTimeoutOrNull null
                StreamRanking.probeAndRank(adapter.streams(show,episode)).firstOrNull { StreamRanking.hasEnglish(it) && !it.hardSub }
            } } catch (_: Exception) { null }
        }
        assumeTrue("Live API/CDN unavailable from this runner; deterministic controls tests still run",stream!=null)
        val candidate = requireNotNull(stream)
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as dev.animeflow.AnimeFlowApplication
        val store = app.container.store
        runBlocking { store.awaitReady() }
        store.save(anime.id,1,0)
        val startedAt = android.os.SystemClock.elapsedRealtime()
        val frameTime = java.util.concurrent.atomic.AtomicLong(-1)
        val ready = AtomicBoolean(false)
        val firstFrame = AtomicBoolean(false)
        val failure = AtomicReference<String?>(null)
        compose.setContent { TestScene {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                EmbeddedPlayer(candidate,anime.id,1,store,listOf(candidate),onSelectServer={},
                    onStreamFailed={_,reason->failure.set(reason)},fullscreen=false,onToggleFullscreen={},
                    title=anime.title,onBack={},onReady={ready.set(true)},onFirstFrame={
                        frameTime.compareAndSet(-1, android.os.SystemClock.elapsedRealtime() - startedAt)
                        firstFrame.set(true)
                    })
            }
        } }
        compose.waitUntil(timeoutMillis=45_000) { failure.get()!=null || (ready.get() && firstFrame.get() && store.position(anime.id,1)>1000) }
        assertNull("Playback error",failure.get())
        assertTrue(ready.get())
        assertTrue("Video must render a real frame",firstFrame.get())
        InstrumentationRegistry.getInstrumentation().sendStatus(2, android.os.Bundle().apply {
            putString("render_ms", frameTime.get().toString())
        })
        compose.onAllNodesWithText("English",substring=true).onFirst().assertExists()
        assertTrue("Playback position must advance",store.position(anime.id,1)>1000)
        // A first frame and a saved position do not imply that the controls have auto-hidden.
        // Tapping an already visible overlay hides the very button we want to exercise.
        val controls = compose.onAllNodesWithContentDescription("Настройки плеера")
        compose.waitUntil(timeoutMillis = 12_000) { controls.fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput { click(Offset(width*.95f,height*.45f)) }
        compose.waitUntil(timeoutMillis = 4_000) { controls.fetchSemanticsNodes().isNotEmpty() }
        screenshot("live-backup-player",fullWindow=true)
        compose.onNodeWithContentDescription("Настройки плеера").assertIsDisplayed().performClick()
        compose.onNodeWithText("Качество · Авто").performClick()
        compose.onNodeWithText("Авто · адаптивное").assertIsDisplayed()
        screenshot("player-quality-sheet",fullWindow=true)
    }

    @Test fun streamTubeControlsExposeCaptionsAutoplayServersAndMinimize() {
        var autoplay by mutableStateOf(true)
        var captions = false
        var servers = false
        var minimized = false
        compose.setContent { TestScene {
            Column(Modifier.fillMaxSize().statusBarsPadding()) {
                PlayerChrome(PlayerChromeState(60_000, 1_512_000, canSeek = true), 4, false,
                    onPlayPause = {}, onSeek = {}, onSkip = {}, onToggleFullscreen = {},
                    onInteraction = {}, onScrubbing = {}, settings = {},
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                    title = "Frieren", autoNext = autoplay, onAutoNextChange = { autoplay = it },
                    onCaptions = { captions = true }, onMinimize = { minimized = true },
                    serverCount = 3, onServers = { servers = true })
            }
        } }
        compose.onNodeWithContentDescription("Автопереход").performClick()
        compose.onNodeWithContentDescription("Субтитры").performClick()
        compose.onNodeWithContentDescription("Выбрать сервер").performClick()
        compose.onNodeWithContentDescription("Свернуть плеер").performClick()
        compose.runOnIdle { assertFalse(autoplay); assertTrue(captions && servers && minimized) }
        screenshot("quick-controls")
    }

    @Test fun verticalGesturesChooseCenterOrEdgeWithoutSeeking() {
        var opened = 0
        var collapsed = 0
        var seek = 0L
        val sides = mutableSetOf<Boolean>()
        compose.setContent { TestScene {
            PlayerGestureSurface(true, onTap = {}, onSkip = { seek += it }, onHoldSpeed = {},
                modifier = Modifier.fillMaxSize(), fullscreen = true,
                onSwipeUp = { opened++ }, onSwipeDown = { collapsed++ },
                onLevel = { left, _ -> sides.add(left); .5f })
        } }
        val surface = compose.onNodeWithTag("player-gesture-surface")
        surface.performTouchInput { swipeUp() }
        surface.performTouchInput { swipeDown() }
        surface.performTouchInput { swipe(Offset(width * .15f, height * .7f), Offset(width * .15f, height * .3f)) }
        surface.performTouchInput { swipe(Offset(width * .85f, height * .7f), Offset(width * .85f, height * .3f)) }
        compose.runOnIdle {
            assertEquals(1, opened)
            assertEquals(1, collapsed)
            assertEquals(setOf(true, false), sides)
            assertEquals(0L, seek)
        }
    }

    @Test fun horizontalDragSeeksOnceOnRelease() {
        val seeks = mutableListOf<Long>()
        compose.setContent { TestScene {
            PlayerGestureSurface(true, onTap = {}, onSkip = { seeks += it }, onHoldSpeed = {},
                modifier = Modifier.fillMaxSize())
        } }
        compose.onNodeWithTag("player-gesture-surface").performTouchInput { swipeRight() }
        compose.runOnIdle { assertTrue(seeks.single() in 1_000L..120_000L) }
    }

    @Test fun miniPlayerNeverOffersAGapAndCanExpandAndClose() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as dev.animeflow.AnimeFlowApplication
        val container = app.container
        runBlocking { container.store.awaitReady() }
        var expanded = false
        var closed = false
        val provider = androidx.lifecycle.ViewModelStore()
        val model = compose.runOnUiThread {
            androidx.lifecycle.ViewModelProvider(provider, object : androidx.lifecycle.ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T =
                    PlayerViewModel(app, container.sources, container.store, container.metrics) as T
            })[PlayerViewModel::class.java]
        }
        val state = PlaybackState(ended = true, episodes = listOf(Episode(1,"a",""), Episode(3,"c","")))
        compose.setContent { TestScene {
            MiniPlayer(Modifier.statusBarsPadding(), model, state, "Offline", 1,
                { expanded = true }, { closed = true }, { error("Missing episode") })
        } }
        compose.onNodeWithContentDescription("Следующая серия").assertDoesNotExist()
        compose.onNodeWithText("Offline").performClick()
        compose.onNodeWithContentDescription("Закрыть плеер").performClick()
        compose.runOnIdle { assertTrue(expanded && closed); provider.clear() }
    }
}
