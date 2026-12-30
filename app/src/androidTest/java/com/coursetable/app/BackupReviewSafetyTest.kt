package com.coursetable.app

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.Timetable
import com.coursetable.app.importer.*
import com.coursetable.app.ui.BackupImportReview
import com.coursetable.app.ui.ImportPreview
import com.coursetable.app.ui.UnifiedImportReview
import com.coursetable.app.ui.liquid.LiquidAmbientBackground
import com.coursetable.app.ui.liquid.LiquidBackdropHost
import com.coursetable.app.ui.liquid.glassBackdropSource
import com.coursetable.app.ui.theme.CourseTableTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class BackupReviewSafetyTest {
    @get:Rule val compose = createComposeRule()
    private val course = Course(name = "高等数学", courseId = 8, dayOfWeek = 1, startSection = 1,
        duration = 2, startWeek = 1, endWeek = 16)
    private var directRestores = 0
    private val submissions = mutableListOf<List<ImportRequest>>()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            CourseTableTheme {
                LiquidBackdropHost(Modifier.fillMaxSize()) {
                    LiquidAmbientBackground(Modifier.fillMaxSize().glassBackdropSource())
                    content()
                }
            }
        }
    }

    private fun showBackup(mounted: () -> Boolean = { true }) {
        val tables = listOf(
            TimetableBackup(Timetable(name = "暑期", totalWeeks = 4), emptyList()),
            TimetableBackup(Timetable(name = "秋季", totalWeeks = 18), listOf(course))
        )
        val preview = ImportPreview.Backup(BackupManager.parse(BackupManager.export(tables)))
        assertTrue(preview.data.canRestoreDirectly)
        show {
            if (mounted()) BackupImportReview(preview, saving = false, onDismiss = {},
                onRestoreAll = { directRestores++ }, onConfirm = { submissions.add(it) })
        }
    }

    @Test fun directRestoreShowsAndIncludesTheEmptyTableWithoutOpeningReview() {
        showBackup()
        compose.onNodeWithText("包含 2 个课表 · 1 条记录").assertIsDisplayed()
        compose.onNodeWithText("暑期").assertIsDisplayed()
        compose.onNodeWithText("空课表").assertIsDisplayed()
        compose.onNodeWithText("秋季").assertIsDisplayed()
        compose.onNodeWithText("恢复全部课表").assertIsEnabled().performClick()
        compose.onNodeWithTag("import-review-page").assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, directRestores)
            assertTrue(submissions.isEmpty())
        }
    }

    @Test fun manualReviewCanAdvancePastAnEmptyTableAndSubmitBothInOrder() {
        var mounted by mutableStateOf(true)
        showBackup { mounted }
        compose.onNodeWithText("逐个校对后恢复").performClick()
        compose.onNodeWithText("备份 1/2 · 暑期").assertIsDisplayed()
        compose.onNodeWithText("恢复空课表").assertIsEnabled().performClick()
        compose.onAllNodesWithText("确认导入").onLast().assertIsEnabled().performClick()
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }
        compose.onNodeWithText("备份 2/2 · 秋季").assertIsDisplayed()
        compose.onNodeWithText("已选").performClick()
        compose.runOnIdle { mounted = false }
        compose.onNodeWithTag("import-review-page").assertDoesNotExist()
        compose.runOnIdle { mounted = true }
        compose.onNodeWithText("备份 2/2 · 秋季").assertIsDisplayed()
        compose.onNodeWithText("跳过").performClick()
        compose.onNodeWithText("导入 1 条记录").assertIsEnabled().performClick()
        compose.onAllNodesWithText("确认导入").onLast().assertIsEnabled().performClick()
        compose.runOnIdle {
            assertEquals(0, directRestores)
            val requests = submissions.single()
            assertEquals(listOf("暑期", "秋季"), requests.map { it.timetable?.name })
            assertEquals(listOf(4, 18), requests.map { it.timetable?.totalWeeks })
            assertTrue(requests.all { it.mode == ImportMode.NEW })
            assertTrue(requests.first().candidates.isEmpty())
            assertEquals(course.name, requests.last().candidates.single().name)
        }
    }

    @Test fun skippingEveryRowBlocksOverwriteEvenIfTheConfirmationWasAlreadyOpen() {
        var rows by mutableStateOf(listOf(course.toCandidate().copy(draftId = "math")))
        show {
            UnifiedImportReview(null, AppSettings(), rows, "测试导入", emptyList(), { rows = it },
                onDismiss = {}, onConfirm = { fail("不应提交覆盖导入") }, saving = false,
                hasEdits = false, onReselect = null, initialMode = ImportMode.OVERWRITE,
                onRequest = { submissions.add(listOf(it)) })
        }
        compose.onNodeWithText("导入 1 条记录").assertIsEnabled()
        compose.onNodeWithText("已选").performClick()
        compose.onNodeWithText("请至少选择一条记录").assertIsNotEnabled().performTouchInput { click() }
        compose.onNodeWithText("覆盖并导入").assertDoesNotExist()
        compose.onNodeWithText("跳过").performClick()
        compose.onNodeWithText("导入 1 条记录").assertIsEnabled().performClick()
        compose.onNodeWithText("覆盖并导入").assertIsEnabled()
        compose.runOnIdle { rows = rows.map { it.copy(included = false) } }
        compose.onNodeWithText("覆盖并导入").assertIsNotEnabled().performTouchInput { click() }
        compose.runOnIdle { assertTrue(submissions.isEmpty()) }
    }
}
