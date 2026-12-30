package com.coursetable.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.coursetable.app.ui.icons.Icons
import com.coursetable.app.ui.liquid.AlertDialog
import com.coursetable.app.ui.liquid.ListItemIcon
import com.coursetable.app.ui.liquid.LocalDialogDismissController
import com.coursetable.app.ui.liquid.LocalGlassOverlayController
import com.coursetable.app.ui.liquid.Text
import com.coursetable.app.ui.liquid.TextButton
import com.coursetable.app.ui.theme.LiquidTheme
import com.coursetable.app.update.GithubReleaseCheck
import com.coursetable.app.update.UpdateRepository

// Keep this version and the offline copy together. Never show old notes for a new APK.
internal const val HIGHLIGHTS_VERSION = "1.9.3"

@Composable
internal fun ReleaseHighlights(updates: UpdateRepository, installedOverPrevious: Boolean, eligible: Boolean) {
    if (!eligible || updates.version != HIGHLIGHTS_VERSION) return
    var visibleVersion by rememberSaveable { mutableStateOf<String?>(null) }
    val overlays = LocalGlassOverlayController.current
    LaunchedEffect(updates) {
        if (overlays?.entries.isNullOrEmpty() && updates.claimHighlights(installedOverPrevious)) {
            visibleVersion = updates.version
        }
    }
    if (visibleVersion != updates.version) return

    val openUrl = rememberUrlOpener()
    val close = { visibleVersion = null }
    AlertDialog(
        onDismissRequest = close,
        title = {
            Text("已更新至 v${updates.version}", style = LiquidTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                Highlight(Icons.Filled.ViewWeek, "桌面小组件", "新增 5 款小组件，在桌面就能查看下一节课和本周课表。")
                Highlight(Icons.Filled.EventNote, "临时调课与停课", "点开课程，选择「调整本次」，只改这一周的安排。")
                Highlight(Icons.Filled.Refresh, "自动检查更新", "在「设置 → 关于 CourseTable」选择每天、每周、每月检查，或关闭自动检查。")
            }
        },
        confirmButton = {
            val controller = LocalDialogDismissController.current
            TextButton(onClick = { controller?.dismiss() ?: close() }) { Text("开始使用") }
        },
        dismissButton = {
            val controller = LocalDialogDismissController.current
            val viewLog = {
                close()
                openUrl("${GithubReleaseCheck.RELEASES_URL}/tag/v${updates.version}", "完整日志")
            }
            TextButton(onClick = { controller?.dismiss(viewLog) ?: viewLog() }) { Text("查看完整日志") }
        }
    )
}

@Composable
private fun Highlight(icon: ImageVector, title: String, description: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ListItemIcon(icon)
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = LiquidTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold,
                color = LiquidTheme.colorScheme.onSurface)
            Text(description, style = LiquidTheme.typography.bodyMedium)
        }
    }
}
