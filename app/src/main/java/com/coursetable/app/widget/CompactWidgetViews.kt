package com.coursetable.app.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.coursetable.app.R
import java.time.format.DateTimeFormatter
import java.util.Locale

private val compactDay = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)

internal fun compactWidgetViews(context: Context, agenda: WidgetAgenda, square: Boolean): RemoteViews {
    val lesson = agenda.focus
    // Keep a future date visible even when the course name needs ellipsizing.
    val status = when {
        lesson == null || lesson.date == agenda.today -> agenda.status
        lesson.date == agenda.today.plusDays(1) -> "明天"
        else -> "${lesson.date.monthValue}月${lesson.date.dayOfMonth}日"
    }
    val detail = lesson?.course?.location ?: agenda.detail
    val layout = if (square) R.layout.widget_square else R.layout.widget_strip
    return RemoteViews(context.packageName, layout).apply {
        setTextViewText(R.id.widget_status, status)
        setTextViewText(R.id.compact_time, lesson?.timeLabel ?: compactDay.format(agenda.today))
        setTextViewText(R.id.widget_title, lesson?.course?.name ?: agenda.title)
        setTextViewText(R.id.widget_detail, detail)
        setViewVisibility(R.id.widget_detail, if (detail.isBlank()) View.GONE else View.VISIBLE)
    }
}
