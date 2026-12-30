package com.coursetable.app.widget

import android.content.Context
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import com.coursetable.app.R
import com.coursetable.app.data.PeriodTime
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter
import java.util.Locale

private val weekDate = DateTimeFormatter.ofPattern("MM/dd", Locale.CHINA)

internal fun weekWidgetViews(context: Context, agenda: WidgetAgenda, heightDp: Int): RemoteViews {
    val monday = agenda.today.with(DayOfWeek.MONDAY)
    // After the header, a 340 dp widget affords two 20 dp lines per day.
    val expanded = heightDp >= 340
    return RemoteViews(context.packageName, R.layout.widget_week).apply {
        val status = when {
            agenda.week < 1 -> context.getString(R.string.week_widget_before)
            agenda.week > agenda.totalWeeks -> context.getString(R.string.week_widget_after)
            else -> context.getString(R.string.week_widget_number, agenda.week)
        }
        setTextViewText(R.id.week_widget_status, status)
        removeAllViews(R.id.week_widget_days)
        repeat(7) { index ->
            val date = monday.plusDays(index.toLong())
            val lessons = agenda.weekLessons[date].orEmpty()
            val first = lessons.firstOrNull()
            val second = if (expanded) lessons.getOrNull(1) else null
            val more = lessons.size - if (second == null) 1 else 2
            val row = RemoteViews(context.packageName, R.layout.week_widget_day)
            val day = "周${"一二三四五六日"[index]}"
            val label = day + (if (expanded) "\n" else "  ") + date.format(weekDate)
            row.setTextViewText(R.id.week_widget_day, label)
            val today = date == agenda.today
            if (today) {
                row.setInt(R.id.week_widget_row, "setBackgroundResource", R.drawable.week_widget_today)
                row.setContentDescription(R.id.week_widget_day, context.getString(R.string.week_widget_today, label))
                for (id in intArrayOf(R.id.week_widget_day, R.id.week_widget_title, R.id.week_widget_more,
                    R.id.week_widget_time, R.id.week_widget_second_title, R.id.week_widget_second_time)) {
                    row.setTextColor(id, Color.WHITE)
                }
            }
            row.setTextViewText(R.id.week_widget_title, first?.course?.name ?: context.getString(R.string.week_widget_free))
            row.setTextViewText(R.id.week_widget_time, first?.start?.format(PeriodTime.TIME_FMT).orEmpty())
            if (first == null) {
                row.setViewVisibility(R.id.week_widget_mark, View.INVISIBLE)
                if (!today) row.setTextColor(R.id.week_widget_title, context.getColor(R.color.widget_secondary))
            } else {
                row.setInt(R.id.week_widget_mark, "setColorFilter", if (today) Color.WHITE else first.markerColor)
            }
            if (more > 0) {
                row.setViewVisibility(R.id.week_widget_more, View.VISIBLE)
                row.setTextViewText(R.id.week_widget_more, "+$more")
            }
            if (second != null) {
                row.setInt(R.id.week_widget_second_mark, "setColorFilter", if (today) Color.WHITE else second.markerColor)
                row.setViewVisibility(R.id.week_widget_second, View.VISIBLE)
                row.setTextViewText(R.id.week_widget_second_title, second.course.name)
                row.setTextViewText(R.id.week_widget_second_time, second.start.format(PeriodTime.TIME_FMT))
            }
            addView(R.id.week_widget_days, row)
        }
    }
}
