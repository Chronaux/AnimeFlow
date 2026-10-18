package dev.animeflow.player

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.data.Episode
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

    private fun screenshot(name: String) {
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val folder = File(instrumentation.targetContext.getExternalFilesDir(null), "player-ui")
        folder.mkdirs()
        compose.onRoot().captureToImage().asAndroidBitmap().let { bitmap ->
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
                    PlayerChrome(PlayerChromeState(60_000,1_512_000,playing=playing,canSeek=true),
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
        compose.onNodeWithTag("player-episode-search").performTextInput("17")
        compose.onNodeWithText("Серия 17", useUnmergedTree=true).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(17,current.number) }
        compose.onAllNodesWithText("Серия 17", useUnmergedTree=true).assertCountEquals(2)
        compose.onNodeWithTag("player-episode-search").assertIsNotFocused()
        screenshot("episode-search")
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
}
