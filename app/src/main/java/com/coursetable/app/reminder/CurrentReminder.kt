package com.coursetable.app.reminder

import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.util.WeekUtils
import java.time.LocalDate
import java.time.ZoneId

internal data class CurrentReminder(
    val name: String, val location: String, val timeLabel: String, val minutes: Int
)

/** A cancelled alarm may already be queued. Check the planned instant, not the actual delivery time. */
internal fun currentReminder(
    settings: AppSettings,
    course: Course?,
    date: LocalDate,
    plannedMillis: Long,
    zone: ZoneId = ZoneId.systemDefault()
): CurrentReminder? {
    if (course == null || settings.timetableId <= 0 || course.timetableId != settings.timetableId ||
        course.dayOfWeek != date.dayOfWeek.value) return null
    val week = WeekUtils.weekOf(settings.semesterStart, date)
    if (week !in 1..settings.totalWeeks || !course.visibleOnWeek(week)) return null
    val start = settings.periods.getOrNull(course.startSection - 1)?.start ?: return null
    val trigger = date.atTime(start).minusMinutes(settings.reminderMinutes.toLong()).atZone(zone)
    if (trigger.toInstant().toEpochMilli() != plannedMillis) return null
    return CurrentReminder(course.name, course.location, start.toString().take(5), settings.reminderMinutes)
}
