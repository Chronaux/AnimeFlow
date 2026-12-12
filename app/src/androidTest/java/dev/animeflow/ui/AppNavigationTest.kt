package dev.animeflow.ui

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.animeflow.MainActivity
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Exercise the actual app navigation; no substitute navigation fixture. */
@RunWith(AndroidJUnit4::class)
class AppNavigationTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun screenshot(name: String, fullWindow: Boolean = false) {
        compose.waitForIdle()
        val dir = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null),"player-ui")
        dir.mkdirs()
        val bitmap = if (fullWindow) InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            else compose.onRoot().captureToImage().asAndroidBitmap()
        File(dir,"$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
        bitmap.recycle()
    }

    @Test fun searchBackAndLibraryTabsWorkInTheRealApp() {
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("Поиск").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Поиск").performClick()
        compose.onNodeWithText("Поиск аниме").assertExists()
        screenshot("app-search")
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("AnimeFlow").assertExists()
        compose.onNodeWithText("Библиотека").performClick()
        compose.onNodeWithText("Избранное").assertIsDisplayed()
        compose.onNodeWithText("История").performClick()
        compose.onNodeWithText("История пока пуста").assertExists()
        screenshot("app-library")
        compose.onNodeWithContentDescription("Данные и настройки").performClick()
        compose.onNodeWithText("Разделы главной").assertExists()
        screenshot("library-settings", fullWindow = true)
        compose.onNodeWithText("Готово").performClick()
        compose.onNodeWithText("Главная").performClick()
        compose.onNodeWithText("AnimeFlow").assertExists()
        compose.onNodeWithContentDescription("Показать сетку").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("Показать ленту").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot("app-grid")
        compose.onNodeWithContentDescription("Показать ленту").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodesWithContentDescription("Показать сетку").fetchSemanticsNodes().isNotEmpty()
        }
        screenshot("home-restored", fullWindow = true)
        compose.onNodeWithContentDescription("Фильтры").performClick()
        compose.onNodeWithText("Показать результаты").assertIsDisplayed()
        screenshot("catalog-filters", fullWindow = true)
        compose.onNodeWithText("Показать результаты").performClick()
    }
    @Test fun searchQueryAndLibraryTabSurviveActivityRecreation() {
        compose.waitUntil(timeoutMillis = 15_000) {
            compose.onAllNodesWithText("Поиск").fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Поиск").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Frieren")
        compose.activityRule.scenario.recreate()
        compose.onNode(hasSetTextAction()).assertTextContains("Frieren")
        compose.onNodeWithText("Библиотека").performClick()
        compose.onNodeWithText("История").performClick()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("История пока пуста").assertExists()
    }


    @Test fun searchSurvivesLandscapeAndBack() {
        compose.waitUntil(timeoutMillis = 15_000) { compose.onAllNodesWithText("Поиск").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Поиск").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Monster")
        val activity = compose.activity
        val previous = activity.requestedOrientation
        try {
            compose.runOnIdle { activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(timeoutMillis = 10_000) {
                activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            compose.onNode(hasSetTextAction()).assertTextContains("Monster")
        } finally {
            compose.runOnIdle { activity.requestedOrientation = previous }
        }
        compose.waitUntil(timeoutMillis = 10_000) {
            activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        }
        compose.onNode(hasSetTextAction()).assertTextContains("Monster")
    }
}
