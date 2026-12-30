package com.coursetable.app

import android.app.Instrumentation
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.coursetable.app.ui.AboutScreen
import com.coursetable.app.ui.HIGHLIGHTS_VERSION
import com.coursetable.app.ui.ReleaseHighlights
import com.coursetable.app.ui.TimetableScreen
import com.coursetable.app.ui.TimetableViewModel
import com.coursetable.app.ui.liquid.LiquidAmbientBackground
import com.coursetable.app.ui.liquid.LiquidBackdropHost
import com.coursetable.app.ui.theme.CourseTableTheme
import com.coursetable.app.update.GithubReleaseCheck
import com.coursetable.app.update.UpdateCheckResult
import com.coursetable.app.update.UpdateRepository
import com.coursetable.app.update.UpdateFrequency
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.plus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class UpdateUiTest {
    @get:Rule val compose = createComposeRule()

    private fun capture(name: String) {
        if (InstrumentationRegistry.getArguments().getString("updateScreenshots") != "true") return
        compose.waitForIdle()
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        // The system screenshot can otherwise precede the overlay's first displayed frame.
        instrumentation.uiAutomation.waitForIdle(400, 5000)
        val bitmap = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        bitmap.recycle()
        Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP).chunked(4096).forEach { chunk ->
            instrumentation.sendStatus(0, Bundle().apply {
                putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\nUPDATE_${name}:$chunk\n")
            })
        }
    }

    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (Preferences) -> Preferences) =
            transform(data.value).also { data.value = it }
    }

    @Test fun highlightsWaitForNormalLaunchAndStartOnlyOnce() = checkHighlights("开始使用")
    @Test fun highlightsOpenTheInstalledVersionsLog() = checkHighlights("查看完整日志")
    @Test fun backDismissesHighlightsWithoutOpeningTheLog() = checkHighlights(null)

    private fun checkHighlights(action: String?) = runBlocking {
        assertFalse(Intent(Intent.ACTION_SEND).allowsReleaseHighlights(0))
        assertFalse(Intent(Intent.ACTION_MAIN).allowsReleaseHighlights(ApplicationInfo.FLAG_DEBUGGABLE))
        val eligible = mutableStateOf(Intent(Intent.ACTION_VIEW).allowsReleaseHighlights(0))
        lateinit var activity: ComponentActivity
        var opened: String? = null
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened = uri }
        }
        val updates = UpdateRepository(store, this, HIGHLIGHTS_VERSION, { error("Highlights must work offline") })
        compose.setContent {
            activity = LocalActivity.current as ComponentActivity
            CompositionLocalProvider(LocalUriHandler provides handler) {
                CourseTableTheme {
                    LiquidBackdropHost(Modifier.fillMaxSize()) {
                        LiquidAmbientBackground(Modifier.fillMaxSize())
                        val app = LocalContext.current.applicationContext as CourseApp
                        val vm = androidx.lifecycle.viewmodel.compose.viewModel { TimetableViewModel(app) }
                        TimetableScreen(vm)
                        ReleaseHighlights(updates, installedOverPrevious = true, eligible = eligible.value)
                    }
                }
            }
        }
        val titleText = "已更新至 v$HIGHLIGHTS_VERSION"
        val title = compose.onNodeWithText(titleText)
        title.assertDoesNotExist()
        compose.runOnIdle { eligible.value = Intent(Intent.ACTION_MAIN).allowsReleaseHighlights(0) }
        compose.waitUntil(5000) { title.isDisplayed() }
        if (action == "开始使用") capture("highlights")
        if (action == null) compose.runOnIdle { activity.onBackPressedDispatcher.onBackPressed() }
        else compose.onNodeWithText(action).performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText(titleText).fetchSemanticsNodes().isEmpty() }
        assertEquals(if (action == "查看完整日志") GithubReleaseCheck.RELEASES_URL + "/tag/v$HIGHLIGHTS_VERSION" else null, opened)
        compose.runOnIdle { eligible.value = false }
        compose.runOnIdle { eligible.value = true }
        compose.waitForIdle()
        title.assertDoesNotExist()
        Unit
    }

    @Test fun automaticReminderIsQuietAndManualUpdateOpensOnlyThisRelease() = runBlocking {
        val url = GithubReleaseCheck.RELEASES_URL + "/tag/v1.9.3"
        val notes = "• 桌面组件现在可以预览课程内容。\n• 今日课程卡片会随桌面尺寸调整间距。\n• 支持自选自动检查更新的频率。"
        val updates = UpdateRepository(store, this + Dispatchers.Default, "1.9.3-preview", {
            UpdateCheckResult.UpdateAvailable("1.9.3", url, notes)
        })
        updates.onForeground().join()
        var opened: String? = null
        val handler = object : UriHandler {
            override fun openUri(uri: String) { opened = uri }
        }
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides handler) {
                CourseTableTheme {
                    LiquidBackdropHost(Modifier.fillMaxSize()) {
                        AboutScreen("1.9.3-preview", {}, updates = updates)
                    }
                }
            }
        }
        val available = compose.onNodeWithText("发现新版本 v1.9.3")
        compose.onNodeWithText("立即更新").assertDoesNotExist()
        val frequency = compose.onNodeWithTag("settings-choice-auto-update")
        frequency.assertTextContains("每天").performScrollTo()
        compose.onNodeWithTag("settings-choice-value-auto-update", useUnmergedTree = true)
            .performTouchInput { click() }
        UpdateFrequency.entries.forEach {
            compose.onNodeWithTag("auto-update-${it.key}").assertIsDisplayed()
        }
        capture("frequency")
        compose.onNodeWithTag("auto-update-weekly").performClick()
        compose.waitForIdle()
        frequency.assertTextContains("每周")
        assertEquals(UpdateFrequency.WEEKLY, updates.state.first().frequency)
        available.performScrollTo().performClick()
        compose.onNodeWithText(notes).assertIsDisplayed()
        capture("dialog")
        compose.onNodeWithText("跳过此版本").performClick()
        compose.waitUntil(5000) { compose.onAllNodesWithText("发现新版本 v1.9.3").fetchSemanticsNodes().isEmpty() }
        assertNull(opened)
        frequency.performScrollTo().performClick()
        compose.onNodeWithTag("auto-update-off").performClick()
        compose.waitForIdle()
        assertEquals(UpdateFrequency.OFF, updates.state.first().frequency)
        compose.onNodeWithText("检查更新").performScrollTo().performClick()
        compose.waitUntil(5000) { compose.onNodeWithText("立即更新").isDisplayed() }
        compose.onNodeWithText("立即更新").performClick()
        compose.waitUntil(5000) { opened != null }
        assertEquals(url, opened)
        available.assertDoesNotExist()
        Unit
    }
}
