package com.coursetable.app.ui

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.OccurrenceTarget
import com.coursetable.app.data.atOccurrence
import com.coursetable.app.data.planOccurrenceChange
import com.coursetable.app.data.scheduledWeeks
import com.coursetable.app.importer.ImportPolicy
import com.coursetable.app.importer.ScheduleConflict
import com.coursetable.app.importer.scheduleConflicts
import com.coursetable.app.ui.liquid.*
import com.coursetable.app.ui.theme.LiquidTheme
import com.coursetable.app.util.WeekUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun CourseOccurrenceDialog(
    source: Course,
    sourceWeek: Int,
    settings: AppSettings,
    reviewed: List<Course>,
    onDismiss: () -> Unit,
    onSave: suspend (OccurrenceTarget?, List<Course>) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LiquidTheme.colorScheme
    val largeText = LocalDensity.current.fontScale > 1.25f
    val original = OccurrenceTarget(sourceWeek, source.dayOfWeek, source.startSection, source.duration, source.location.trim())
    var cancelling by rememberSaveable { mutableStateOf(false) }
    var week by rememberSaveable { mutableIntStateOf(sourceWeek) }
    var day by rememberSaveable { mutableIntStateOf(source.dayOfWeek) }
    var start by rememberSaveable { mutableIntStateOf(source.startSection) }
    var duration by rememberSaveable { mutableIntStateOf(source.duration) }
    var location by rememberSaveable { mutableStateOf(source.location) }
    var pickingWeek by rememberSaveable { mutableStateOf(false) }
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    val target = if (cancelling) null else OccurrenceTarget(week, day, start, duration, location.trim())
    val invalidLocation = target != null && target.location.length > ImportPolicy.MAX_TEXT_FIELD
    // A changed schedule invalidates an earlier conflict confirmation.
    var conflicts by remember(target, settings, reviewed) { mutableStateOf(emptyList<ScheduleConflict>()) }
    fun dateLabel(week: Int, day: Int): String {
        val date = WeekUtils.dateOfWeek(settings.semesterStart, week, day)
        return "第 $week 周 · ${date.monthValue} 月 ${date.dayOfMonth} 日"
    }

    fun submit() {
        if (saving) return
        saving = true
        scope.launch {
            try {
                onSave(target, reviewed)
                val result = if (target == null) "${dateLabel(sourceWeek, source.dayOfWeek)} 已停课"
                    else "已调至${dateLabel(target.week, target.dayOfWeek)} · ${courseOccurrenceTime(source.atOccurrence(target))}"
                Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                saving = false
                conflicts = emptyList()
                Toast.makeText(context, error.message ?: "保存失败，请重试", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun review() {
        try {
            source.planOccurrenceChange(sourceWeek, target, settings, reviewed)
        } catch (error: IllegalArgumentException) {
            Toast.makeText(context, error.message, Toast.LENGTH_SHORT).show()
            return
        }
        if (target != null) {
            // Only the source date disappears. Other weeks of this same session can still overlap.
            val others = if (target.week == sourceWeek) reviewed.filterNot { it.id == source.id } else reviewed
            conflicts = scheduleConflicts(source.atOccurrence(target), others)
        }
        if (conflicts.isEmpty()) submit()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        onBackRequest = if (saving) ({}) else null,
        title = {
            Text(source.name, maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = LiquidTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("${dateLabel(sourceWeek, source.dayOfWeek)}\n${courseOccurrenceTime(source)}")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OptionChip(!cancelling, { if (!saving) cancelling = false }, if (largeText) "调课" else "临时调课",
                        Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = !cancelling }, large = true)
                    OptionChip(cancelling, { if (!saving) cancelling = true }, if (largeText) "停课" else "本次停课",
                        Modifier.weight(1f).heightIn(min = 48.dp).semantics { selected = cancelling }, large = true)
                }
                if (target == null) {
                    val message = when {
                        source.scheduledWeeks().size > 1 -> "仅取消这一次上课，其他周次和时段保持不变。"
                        reviewed.any { it.id != source.id && it.courseId == source.courseId } ->
                            "此时段只有一次上课。停课后将删除此时段，保留其他时段。"
                        else -> "这是这门课唯一一次上课。停课后将删除整门课程。"
                    }
                    Text(message, color = colors.error)
                } else {
                    OccurrenceWeekControl(
                        week = week, totalWeeks = settings.totalWeeks, enabled = !saving,
                        onStep = { week = (week + it).coerceIn(1, settings.totalWeeks) },
                        onOpen = { pickingWeek = true }
                    )
                    Row(Modifier.fillMaxWidth().listItemSurface(ListItemMaterial.Inset)
                        .testTag("occurrence-time")
                        .clickable(enabled = !saving, role = Role.Button) { pickingTime = true }
                        .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            val date = WeekUtils.dateOfWeek(settings.semesterStart, week, day)
                            Text("${date.monthValue} 月 ${date.dayOfMonth} 日", style = LiquidTheme.typography.bodySmall)
                            Text(courseOccurrenceTime(source.atOccurrence(target)), color = colors.onSurface)
                        }
                        ListItemChevron()
                    }
                    OutlinedTextField(location, {
                        if (it.length <= ImportPolicy.MAX_TEXT_FIELD || it.length < location.length) location = it
                        else Toast.makeText(context, "地点最多 ${ImportPolicy.MAX_TEXT_FIELD} 字", Toast.LENGTH_SHORT).show()
                    }, enabled = !saving, singleLine = true, label = {
                        if (invalidLocation) Text("请将地点缩短至 ${ImportPolicy.MAX_TEXT_FIELD} 字以内", color = colors.error)
                        else Text("本次上课地点")
                    }, modifier = Modifier.fillMaxWidth().testTag("occurrence-location"))
                }
            }
        },
        confirmButtonRole = if (cancelling) DialogActionRole.Destructive else DialogActionRole.Primary,
        confirmButton = {
            TextButton(onClick = ::review, enabled = !saving && !invalidLocation && target != original,
                modifier = Modifier.testTag("occurrence-apply")) {
                Text(when {
                    saving -> "保存中"
                    largeText -> "确定"
                    cancelling -> "确认停课"
                    else -> "确认调课"
                })
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } }
    )
    if (pickingWeek) OccurrenceWeekPicker(
        semesterStart = settings.semesterStart, totalWeeks = settings.totalWeeks,
        sourceWeek = sourceWeek, selectedWeek = week, day = day,
        onSelect = { week = it }, onDismiss = { pickingWeek = false }
    )
    if (pickingTime) CourseTimeDialog(day, start, start + duration - 1, settings.periods.size,
        onConfirm = { d, first, last ->
            day = d
            start = first
            duration = last - first + 1
        }, onDismiss = { pickingTime = false })
    if (conflicts.isNotEmpty()) AlertDialog(
        onDismissRequest = { conflicts = emptyList() },
        onBackRequest = if (saving) ({}) else null,
        title = { Text("调课后时间冲突", style = LiquidTheme.typography.titleMedium) },
        text = {
            Text(conflicts.joinToString("\n") { it.description() }, Modifier.verticalScroll(rememberScrollState()))
        },
        confirmButton = { TextButton(onClick = ::submit, enabled = !saving) { Text("仍然调课") } },
        dismissButton = { TextButton(onClick = { conflicts = emptyList() }, enabled = !saving) { Text("返回修改") } }
    )
}
