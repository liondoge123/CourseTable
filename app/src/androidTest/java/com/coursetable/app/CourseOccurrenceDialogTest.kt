package com.coursetable.app

import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.OccurrenceTarget
import com.coursetable.app.ui.CourseDetailDialog
import com.coursetable.app.ui.CourseOccurrenceDialog
import com.coursetable.app.ui.liquid.LiquidAmbientBackground
import com.coursetable.app.ui.liquid.LiquidBackdropHost
import com.coursetable.app.ui.liquid.glassBackdropSource
import com.coursetable.app.ui.theme.CourseTableTheme
import com.coursetable.app.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate

class CourseOccurrenceDialogTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val course = Course(id = 1, courseId = 1, timetableId = 1, name = "数学", location = "A101",
        dayOfWeek = 1, startSection = 1, duration = 2, startWeek = 1, endWeek = 6)
    private val changes = mutableListOf<OccurrenceTarget?>()

    private fun show(source: Course = course, week: Int = 1, others: List<Course> = emptyList(),
                     totalWeeks: Int = 18, narrow: Boolean = false) {
        val snapshot = listOf(source) + others
        // This semester starts on a Tuesday. Week 1 Monday is in August.
        val settings = AppSettings(timetableId = 1, semesterStart = LocalDate.of(2026, 9, 1), totalWeeks = totalWeeks)
        compose.setContent {
            var adjusting by remember { mutableStateOf(false) }
            val density = LocalDensity.current
            val frame = if (narrow) Modifier.width(320.dp).fillMaxHeight() else Modifier.fillMaxSize()
            CompositionLocalProvider(LocalDensity provides if (narrow) Density(density.density, 1.5f) else density) {
                CourseTableTheme(themeMode = if (narrow) ThemeMode.DARK else ThemeMode.LIGHT) {
                    LiquidBackdropHost(frame) {
                        LiquidAmbientBackground(Modifier.fillMaxSize().glassBackdropSource())
                        CourseDetailDialog(source, isNonCurrentWeek = !source.visibleOnWeek(week),
                            onDismiss = {}, onEdit = {}, onDelete = {}, onAdjust = { adjusting = true })
                        if (adjusting) CourseOccurrenceDialog(source, week, settings,
                            snapshot, onDismiss = { adjusting = false }) { target, reviewed ->
                            assertEquals(snapshot, reviewed)
                            changes += target
                            adjusting = false
                        }
                    }
                }
            }
        }
    }

    private fun weekGrid() = compose.onNodeWithTag("occurrence-weeks", useUnmergedTree = true)
    private fun option(week: Int) = compose.onNodeWithTag("occurrence-week-$week", useUnmergedTree = true)

    private fun openWeeks() {
        compose.onNodeWithTag("occurrence-week-picker").performScrollTo().performClick()
        weekGrid().assertIsDisplayed()
    }

    private fun assertDate(week: Int, date: String) {
        compose.onNode(hasText(date) and hasAnyAncestor(hasTestTag("occurrence-week-$week")),
            useUnmergedTree = true).assertIsDisplayed()
    }

    private fun capture(name: String) {
        val directory = InstrumentationRegistry.getArguments().getString("uiScreenshotDir") ?: return
        require(directory.matches(Regex("^/data/local/tmp/coursetable-testing/[a-zA-Z0-9-]+$")))
        compose.waitForIdle()
        ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("screencap -p $directory/$name.png")).use { it.readBytes() }
    }

    @Test fun narrowLargeTextKeepsSelectedWeekAndTwoDigitDateReadable() {
        show(source = course.copy(endWeek = 60), week = 60, totalWeeks = 60, narrow = true)
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithTag("occurrence-week-picker").performScrollTo().assertHeightIsAtLeast(48.dp)
        capture("week-control-large")
        val control = textLayout("第60周", "occurrence-week-picker")
        openWeeks()
        option(60).assertIsSelected().assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        capture("week-grid-large")
        checkSingleLine(control)
        checkSingleLine(textLayout("10/18", "occurrence-week-60"))
        weekGrid().performScrollToIndex(0)
        option(2).performClick()
        weekGrid().assertDoesNotExist()
        compose.onNodeWithTag("occurrence-week-prev").assertIsEnabled()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    private fun textLayout(label: String, parent: String): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(label) and hasAnyAncestor(hasTestTag(parent)),
            useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        return layouts.single()
    }

    private fun checkSingleLine(result: TextLayoutResult) {
        val text = result.layoutInput.text.text
        assertEquals(1, result.lineCount)
        assertEquals(text.length, result.getLineEnd(0, visibleEnd = true))
        // Check the visible glyphs against the measured bounds, allowing pixel rounding.
        val right = result.getLineRight(0)
        val bottom = result.getLineBottom(0)
        assertTrue("$text right=$right bottom=$bottom size=${result.size}",
            !result.isLineEllipsized(0) && result.getLineLeft(0) >= -1f &&
                right <= result.size.width + 1f && bottom <= result.size.height + 1f)
    }

    @Test fun unscheduledDetailKeepsEditButDoesNotOfferAnAdjustment() {
        show(week = 7)
        compose.onNodeWithText("非本周").assertIsDisplayed()
        compose.onNodeWithTag("course-adjust-once").assertDoesNotExist()
        compose.onNodeWithText("编辑").assertIsEnabled()
    }

    @Test fun cancellationNeedsExplicitConfirmationAndExplainsLastOccurrence() {
        show(source = course.copy(endWeek = 1))
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithText("本次停课").performClick()
        compose.onNodeWithText("将删除整门课程", substring = true).assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithText("本次停课").performClick()
        compose.onNodeWithText("确认停课").performClick()
        compose.runOnIdle { assertEquals(listOf<OccurrenceTarget?>(null), changes) }
    }

    @Test fun locationOnlyChangeDoesNotConflictWithItself() {
        show()
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithTag("occurrence-apply").assertIsNotEnabled()
        compose.onNodeWithTag("occurrence-location").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString(" B302 "))
        }
        compose.onNodeWithTag("occurrence-apply").performClick()
        compose.runOnIdle { assertEquals(listOf(OccurrenceTarget(1, 1, 1, 2, "B302")), changes) }
    }

    @Test fun movingAcrossWeeksShowsTheConflictingClassAndPreservesTheDraft() {
        show(others = listOf(course.copy(id = 2, courseId = 2, name = "物理", dayOfWeek = 2, startWeek = 4)))
        compose.onNodeWithTag("course-adjust-once").performClick()
        openWeeks()
        option(1).assertIsSelected()
        assertDate(1, "8/31")
        weekGrid().performScrollToIndex(3)
        assertDate(4, "9/21")
        option(4).assertIsNotSelected().performClick()
        weekGrid().assertDoesNotExist()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithTag("occurrence-time").performScrollTo().performClick()
        compose.onNode(hasText("周二") and hasAnyAncestor(hasTestTag("course-time-day")),
            useUnmergedTree = true).performClick()
        compose.onNodeWithTag("course-time-confirm").performClick()
        openWeeks()
        option(4).assertIsSelected()
        assertDate(4, "9/22")
        capture("week-grid")
        compose.onNodeWithTag("occurrence-week-cancel").performClick()
        capture("week-control")
        compose.onNodeWithTag("occurrence-apply").performClick()
        compose.onNodeWithText("物理", substring = true).assertIsDisplayed()
        compose.onNodeWithText("返回修改").performClick()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithTag("occurrence-apply").performClick()
        compose.onNodeWithText("仍然调课").performClick()
        compose.runOnIdle { assertEquals(listOf(OccurrenceTarget(4, 2, 1, 2, "A101")), changes) }
    }

    @Test fun lastWeekIsVisibleOnOpenAndChoosingFirstWeekChangesOnlyTheDraft() {
        show(source = course.copy(startWeek = 60, endWeek = 60), week = 60, totalWeeks = 60)
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithTag("occurrence-week-next").assertIsNotEnabled()
        compose.onNodeWithTag("occurrence-week-prev").assertIsEnabled()
        openWeeks()
        // Do not scroll before verifying the grid positioned itself at the selected week.
        option(60).assertIsDisplayed().assertIsSelected()
        assertDate(60, "10/18")
        weekGrid().performScrollToIndex(0)
        option(1).assertIsDisplayed().assertIsNotSelected().performClick()
        weekGrid().assertDoesNotExist()
        compose.onNodeWithTag("occurrence-week-prev").assertIsNotEnabled()
        compose.onNodeWithTag("occurrence-week-next").assertIsEnabled()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithTag("occurrence-apply").performClick()
        compose.runOnIdle { assertEquals(listOf(OccurrenceTarget(1, 1, 1, 2, "A101")), changes) }
    }

    @Test fun adjacentWeekButtonsStopAtBothEndsAndReturningToOriginalDisablesSave() {
        show(source = course.copy(endWeek = 1), totalWeeks = 2)
        compose.onNodeWithTag("course-adjust-once").performClick()
        val prev = compose.onNodeWithTag("occurrence-week-prev")
        val next = compose.onNodeWithTag("occurrence-week-next")
        prev.assertIsNotEnabled()
        next.assertIsEnabled().performClick()
        next.assertIsNotEnabled()
        compose.onNodeWithTag("occurrence-apply").assertIsEnabled()
        prev.assertIsEnabled().performClick()
        prev.assertIsNotEnabled()
        next.assertIsEnabled()
        compose.onNodeWithTag("occurrence-apply").assertIsNotEnabled()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
    }

    @Test fun cancellingAndSystemBackAfterScrollingPreserveWeekAndLocationDraft() {
        show(source = course.copy(endWeek = 1), totalWeeks = 60)
        compose.onNodeWithTag("course-adjust-once").performClick()
        compose.onNodeWithTag("occurrence-location").performScrollTo().performSemanticsAction(SemanticsActions.SetText) {
            it(AnnotatedString("B410"))
        }
        compose.onNodeWithTag("occurrence-week-next").performScrollTo().performClick()
        openWeeks()
        option(2).assertIsSelected()
        weekGrid().performScrollToIndex(59)
        compose.onNodeWithTag("occurrence-week-cancel").performClick()
        weekGrid().assertDoesNotExist()
        openWeeks()
        option(2).assertIsDisplayed().assertIsSelected()
        weekGrid().performScrollToIndex(59)
        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        weekGrid().assertDoesNotExist()
        compose.runOnIdle { assertTrue(changes.isEmpty()) }
        compose.onNodeWithTag("occurrence-apply").assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf(OccurrenceTarget(2, 1, 1, 2, "B410")), changes) }
    }
}
