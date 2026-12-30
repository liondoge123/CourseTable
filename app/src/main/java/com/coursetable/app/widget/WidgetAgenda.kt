package com.coursetable.app.widget

import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.PeriodTime
import com.coursetable.app.data.scheduledWeeks
import com.coursetable.app.util.WeekUtils
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.PriorityQueue

internal data class WidgetLesson(
    val course: Course,
    val date: LocalDate,
    val start: LocalTime,
    val end: LocalTime
) {
    val timeLabel get() = "${start.format(PeriodTime.TIME_FMT)}–${end.format(PeriodTime.TIME_FMT)}"
    // Some older course colors store RGB only. Markers should always be opaque.
    val markerColor get() = course.color.toInt() or 0xff000000.toInt()
}

internal data class WidgetAgenda(
    val heading: String,
    val status: String,
    val title: String,
    val detail: String,
    val laterToday: List<WidgetLesson>,
    val refreshAt: Instant,
    val today: LocalDate,
    val week: Int,
    val totalWeeks: Int,
    val weekLessons: Map<LocalDate, List<WidgetLesson>>,
    val upcoming: List<WidgetLesson>
) {
    val focus: WidgetLesson? get() = upcoming.firstOrNull()
}

private val dayLabel = DateTimeFormatter.ofPattern("M月d日 E", Locale.CHINA)
private val lessonOrder = compareBy<WidgetLesson>({ it.date }, { it.start }, { it.end }, { it.course.id })

private const val UPCOMING_LIMIT = 8

/** Retain this week's complete schedule and only the next few occurrences beyond it. */
internal fun widgetAgenda(settings: AppSettings, courses: List<Course>, now: ZonedDateTime): WidgetAgenda {
    val today = now.toLocalDate()
    val time = now.toLocalTime()
    val week = WeekUtils.weekOf(settings.semesterStart, today)
    val currentWeek = mutableListOf<WidgetLesson>()
    val nearest = PriorityQueue(UPCOMING_LIMIT, lessonOrder.reversed())
    for (course in courses) {
        if (course.timetableId != settings.timetableId || course.dayOfWeek !in 1..7 || course.duration < 1) continue
        val start = settings.periods.getOrNull(course.startSection - 1)?.start ?: continue
        val end = settings.periods.getOrNull(course.startSection + course.duration - 2)?.end ?: continue
        if (end <= start) continue
        for (w in course.scheduledWeeks()) {
            if (w < week || w !in 1..settings.totalWeeks) continue
            val date = WeekUtils.dateOfWeek(settings.semesterStart, w, course.dayOfWeek)
            val lesson = WidgetLesson(course, date, start, end)
            if (w == week) currentWeek += lesson
            if (date < today || date == today && end <= time) continue
            // Weeks within a single session are sorted. Once this occurrence is
            // too late to display, every later occurrence of it can be skipped.
            if (nearest.size == UPCOMING_LIMIT) {
                if (lessonOrder.compare(lesson, nearest.element()) >= 0) break
                nearest.remove()
            }
            nearest.add(lesson)
        }
    }
    val weekLessons = currentWeek.sortedWith(lessonOrder).groupBy { it.date }
    val todayLessons = weekLessons[today].orEmpty()
    val remaining = todayLessons.filter { it.end > time }
    val hadClass = todayLessons.isNotEmpty()
    val upcoming = nearest.sortedWith(lessonOrder)
    val focus = upcoming.firstOrNull()
    val underway = remaining.count { it.start <= time }
    val status = when {
        underway > 1 -> "上课中 · ${underway}门"
        underway == 1 -> "正在上课"
        remaining.isNotEmpty() -> "下一节课"
        hadClass -> "今日已结束"
        else -> "今日无课"
    }
    val title = when {
        focus == null -> when {
            week > settings.totalWeeks -> "本学期已结束"
            hadClass -> "今天的课都上完了"
            else -> "暂无课程安排"
        }
        focus.date == today -> focus.course.name
        focus.date == today.plusDays(1) -> "明天 · ${focus.course.name}"
        else -> "${dayLabel.format(focus.date)} · ${focus.course.name}"
    }
    val detail = if (focus != null) {
        listOf(focus.timeLabel, focus.course.location).filter { it.isNotBlank() }.joinToString("   ·   ")
    } else settings.timetableName
    val heading = if (week in 1..settings.totalWeeks) "${dayLabel.format(today)}  ·  第 ${week} 周"
        else dayLabel.format(today)
    // A second class may start during a longer one, or finish before it.
    val nextChange = remaining.minOfOrNull { if (it.start > time) it.start else it.end }
    val refreshAt = nextChange?.let { now.with(it) } ?: today.plusDays(1).atStartOfDay(now.zone)
    return WidgetAgenda(
        heading, status, title, detail, remaining.drop(1), refreshAt.toInstant(),
        today, week, settings.totalWeeks, weekLessons, upcoming
    )
}
