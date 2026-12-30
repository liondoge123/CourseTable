package com.coursetable.app.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.coursetable.app.ui.icons.Icons
import com.coursetable.app.ui.liquid.*
import com.coursetable.app.ui.theme.LiquidTheme
import com.coursetable.app.ui.theme.tabularNumbers
import com.coursetable.app.util.WeekUtils
import java.time.LocalDate

@Composable
internal fun OccurrenceWeekControl(
    week: Int, totalWeeks: Int, enabled: Boolean, onStep: (Int) -> Unit, onOpen: () -> Unit
) {
    val colors = LiquidTheme.colorScheme
    val canGoBack = enabled && week > 1
    val canGoForward = enabled && week < totalWeeks
    Row(
        Modifier.fillMaxWidth().listItemSurface(ListItemMaterial.Inset),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton({ onStep(-1) }, Modifier.testTag("occurrence-week-prev"), enabled = canGoBack) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上一周", Modifier.size(20.dp),
                tint = if (canGoBack) colors.primary else colors.onSurface.copy(alpha = 0.3f))
        }
        BoxWithConstraints(
            Modifier.weight(1f).heightIn(min = 48.dp).testTag("occurrence-week-picker")
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = "选择调课周次", onClick = onOpen),
            contentAlignment = Alignment.Center
        ) {
            val compact = maxWidth < 108.dp * LocalDensity.current.fontScale
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!compact) {
                    Text("调至", color = colors.onSurfaceVariant, style = LiquidTheme.typography.bodyMedium)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (compact) "第${week}周" else "第 $week 周", color = colors.primary,
                    fontWeight = FontWeight.SemiBold, style = LiquidTheme.typography.titleSmall.tabularNumbers())
                Text(" ▾", color = colors.primary)
            }
        }
        IconButton({ onStep(1) }, Modifier.testTag("occurrence-week-next"), enabled = canGoForward) {
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下一周", Modifier.size(20.dp),
                tint = if (canGoForward) colors.primary else colors.onSurface.copy(alpha = 0.3f))
        }
    }
}

@Composable
internal fun OccurrenceWeekPicker(
    semesterStart: LocalDate, totalWeeks: Int, sourceWeek: Int, selectedWeek: Int, day: Int,
    onSelect: (Int) -> Unit, onDismiss: () -> Unit
) {
    val colors = LiquidTheme.colorScheme
    val weekday = "周${"一二三四五六日"[day - 1]}"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("选择调课周次", style = LiquidTheme.typography.titleMedium)
                Text("原定第 $sourceWeek 周 · 调至$weekday", textAlign = TextAlign.Center,
                    style = LiquidTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
        },
        text = {
            val dismiss = LocalDialogDismissController.current
            BoxWithConstraints(Modifier.fillMaxWidth().heightIn(max = 408.dp)) {
                val gap = 6.dp
                // Scale the full label width. Large sp values use Android's nonlinear
                // heading curve and underestimate the width of five small date glyphs.
                val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
                val minWidth = 46.dp * scale + 8.dp
                val cellHeight = 38.dp * scale + 20.dp
                val columns = ((maxWidth + gap) / (minWidth + gap)).toInt().coerceIn(1, 6)
                // Locate the draft selection on first layout, including the last partial row.
                val visibleRows = ((maxHeight + gap) / (cellHeight + gap)).toInt().coerceAtLeast(1)
                val selectedRow = (selectedWeek - 1) / columns
                val firstRow = (selectedRow - (visibleRows - 1) / 2).coerceAtLeast(0)
                val state = rememberLazyGridState(initialFirstVisibleItemIndex = firstRow * columns)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns), state = state,
                    modifier = Modifier.fillMaxWidth().testTag("occurrence-weeks").selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    verticalArrangement = Arrangement.spacedBy(gap)
                ) {
                    items(totalWeeks, key = { it + 1 }) { index ->
                        val week = index + 1
                        val date = WeekUtils.dateOfWeek(semesterStart, week, day)
                        val selected = week == selectedWeek
                        val shape = RoundedCornerShape(14.dp)
                        val background = if (selected) colors.primary else colors.surfaceContainerHigh.copy(alpha = 0.5f)
                        val foreground = if (selected) colors.onPrimary else colors.onSurface
                        val origin = week == sourceWeek
                        Column(
                            Modifier.fillMaxWidth().height(cellHeight).testTag("occurrence-week-$week")
                                .clip(shape).background(background)
                                .then(if (origin && !selected) Modifier.border(1.dp, colors.primary, shape) else Modifier)
                                .semantics {
                                    contentDescription = "第 $week 周，${date.monthValue} 月 ${date.dayOfMonth} 日，$weekday" +
                                        if (origin) "，原上课周" else ""
                                }
                                .selectable(selected, role = Role.RadioButton) {
                                    val commit = { onSelect(week); onDismiss() }
                                    dismiss?.dismiss(commit) ?: commit()
                                },
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center
                        ) {
                            Text(week.toString(), style = LiquidTheme.typography.titleSmall.tabularNumbers(),
                                color = foreground, fontWeight = FontWeight.SemiBold, maxLines = 1)
                            Text("${date.monthValue}/${date.dayOfMonth}", style = LiquidTheme.typography.bodySmall.tabularNumbers(),
                                color = if (selected) colors.onPrimary else colors.onSurfaceVariant, maxLines = 1)
                        }
                    }
                }
            }
        },
        confirmButton = {
            val dismiss = LocalDialogDismissController.current
            TextButton(onClick = { dismiss?.dismiss() ?: onDismiss() }, modifier = Modifier.testTag("occurrence-week-cancel")) {
                Text("取消")
            }
        }
    )
}
