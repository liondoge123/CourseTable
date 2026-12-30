package com.coursetable.app.widget

import android.content.Context
import android.view.View
import android.widget.RemoteViews
import com.coursetable.app.R
import java.time.format.DateTimeFormatter
import java.util.Locale

private val agendaDate = DateTimeFormatter.ofPattern("M/d E", Locale.CHINA)

internal fun agendaWidgetViews(context: Context, agenda: WidgetAgenda, heightDp: Int): RemoteViews {
    // Reserve the header and insets, then add a full 44 dp row for each lesson.
    val capacity = (((heightDp.takeIf { it > 0 } ?: 180) - 44) / 44).coerceIn(1, 8)
    val lessons = agenda.upcoming.take(capacity)
    return RemoteViews(context.packageName, R.layout.widget_agenda).apply {
        setTextViewText(R.id.agenda_widget_heading, agenda.heading)
        // The XML holds a three-lesson launcher preview. Replace it on every update or resize.
        removeAllViews(R.id.agenda_widget_lessons)
        setViewVisibility(R.id.agenda_widget_lessons, if (lessons.isEmpty()) View.GONE else View.VISIBLE)
        setViewVisibility(R.id.agenda_widget_empty, if (lessons.isEmpty()) View.VISIBLE else View.GONE)
        if (lessons.isEmpty()) {
            setTextViewText(R.id.agenda_widget_empty_title, agenda.title)
            setTextViewText(R.id.agenda_widget_empty_detail, agenda.detail)
        }
        lessons.forEachIndexed { index, lesson ->
            val date = when (lesson.date) {
                agenda.today -> context.getString(R.string.agenda_widget_today)
                agenda.today.plusDays(1) -> context.getString(R.string.agenda_widget_tomorrow)
                else -> lesson.date.format(agendaDate)
            }
            val row = RemoteViews(context.packageName, R.layout.agenda_widget_lesson).apply {
                setTextViewText(R.id.agenda_widget_date, date)
                setTextViewText(R.id.agenda_widget_time, lesson.timeLabel)
                setTextViewText(R.id.agenda_widget_title, lesson.course.name)
                setTextViewText(R.id.agenda_widget_location, lesson.course.location)
                setViewVisibility(R.id.agenda_widget_location,
                    if (lesson.course.location.isBlank()) View.GONE else View.VISIBLE)
                setViewVisibility(R.id.agenda_widget_before, if (index == 0) View.INVISIBLE else View.VISIBLE)
                setViewVisibility(R.id.agenda_widget_after, if (index == lessons.lastIndex) View.INVISIBLE else View.VISIBLE)
                setImageViewResource(R.id.agenda_widget_dot,
                    if (index == 0) R.drawable.agenda_widget_focus else R.drawable.agenda_widget_dot)
                setInt(R.id.agenda_widget_dot, "setColorFilter", lesson.markerColor)
            }
            addView(R.id.agenda_widget_lessons, row)
        }
    }
}
