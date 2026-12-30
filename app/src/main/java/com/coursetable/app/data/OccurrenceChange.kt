package com.coursetable.app.data

import androidx.room.withTransaction

data class OccurrenceTarget(
    val week: Int,
    val dayOfWeek: Int,
    val startSection: Int,
    val duration: Int,
    val location: String
)

/** A single occurrence for previewing conflicts or adding a new session to the same course. */
fun Course.atOccurrence(target: OccurrenceTarget): Course = copy(
    id = 0,
    dayOfWeek = target.dayOfWeek,
    startSection = target.startSection,
    duration = target.duration,
    location = target.location.trim(),
    startWeek = target.week,
    endWeek = target.week,
    weekType = WeekType.ALL.code,
    selectedWeeksCsv = ""
)

internal data class OccurrenceChange(val retained: Course?, val added: Course?)

/** Remove only the selected teaching week. A null destination cancels that occurrence. */
internal fun Course.planOccurrenceChange(
    week: Int,
    moveTo: OccurrenceTarget?,
    settings: AppSettings,
    sessions: List<Course>
): OccurrenceChange {
    require(id > 0 && courseId > 0 && timetableId == settings.timetableId && this in sessions) {
        "课程已变化，请重新选择"
    }
    require(settings.totalWeeks in 1..60 && week in 1..settings.totalWeeks && visibleOnWeek(week)) {
        "所选周没有这次课程"
    }
    val remaining = scheduledWeeks() - week
    val retained = if (remaining.isEmpty()) null else withScheduledWeeks(remaining)
    if (moveTo == null) return OccurrenceChange(retained, null)

    require(moveTo.week in 1..settings.totalWeeks && moveTo.dayOfWeek in 1..7) { "请选择学期内的上课日期" }
    require(moveTo.startSection in 1..settings.periods.size &&
        moveTo.duration in 1..(settings.periods.size - moveTo.startSection + 1)) { "请选择有效的上课节次" }
    val moved = atOccurrence(moveTo)
    val sameDate = week == moveTo.week && dayOfWeek == moved.dayOfWeek
    require(!sameDate || startSection != moved.startSection || duration != moved.duration ||
        location.trim() != moved.location) { "请先调整上课时间或地点" }
    require(sessions.none { other ->
        other.courseId == courseId && !(other.id == id && week == moveTo.week) &&
            other.dayOfWeek == moved.dayOfWeek && other.startSection == moved.startSection &&
            other.duration == moved.duration && other.visibleOnWeek(moveTo.week)
    }) { "该课程在目标日期已有相同节次" }

    // Reminders are deduplicated by session ID and date. Changing today's start time
    // must allow a reminder for the new time even if the earlier one already fired.
    if (retained == null && !(sameDate && startSection != moved.startSection)) {
        return OccurrenceChange(moved.copy(id = id), null)
    }
    return OccurrenceChange(retained, moved)
}

/** Commit against the same calendar, periods and courses used to preview the change. */
suspend fun AppDatabase.changeOccurrence(
    source: Course,
    week: Int,
    moveTo: OccurrenceTarget?,
    settings: AppSettings,
    reviewed: List<Course>
): Unit = withTransaction {
    val table = timetableDao().byId(settings.timetableId)
    require(table != null && table.semesterStart() == settings.semesterStart &&
        table.totalWeeks == settings.totalWeeks && table.periods() == settings.periods) {
        "课表设置已变化，请重新选择"
    }
    val dao = courseDao()
    val current = dao.byTimetableOnce(settings.timetableId)
    require(current.sortedBy { it.id } == reviewed.sortedBy { it.id }) { "课表已变化，请重新检查上课时间" }
    val change = source.planOccurrenceChange(week, moveTo, settings, current)
    // Insert a replacement before deleting a singleton so the parent is never orphaned.
    change.retained?.let { dao.upsert(it) }
    change.added?.let { dao.upsert(it) }
    if (change.retained == null) dao.deleteById(source.id)
}
