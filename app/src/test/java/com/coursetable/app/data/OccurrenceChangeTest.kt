package com.coursetable.app.data

import com.coursetable.app.importer.BackupManager
import com.coursetable.app.importer.IcsExporter
import com.coursetable.app.importer.TimetableBackup
import com.coursetable.app.reminder.calendarOccurrences
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class OccurrenceChangeTest {
    private val settings = AppSettings(timetableId = 4, semesterStart = LocalDate.of(2026, 9, 1))
    private val source = Course(
        id = 10, courseId = 7, timetableId = 4, name = "数学", teacher = "李老师", location = "A101",
        dayOfWeek = 1, startSection = 1, duration = 2, startWeek = 1, endWeek = 18
    )
    private val target = OccurrenceTarget(4, 3, 3, 1, " B202 ")

    @Test fun cancelOneOccurrencePreservesEveryOtherTeachingWeekAndSessionId() {
        val schedules = listOf(source, source.copy(weekType = WeekType.ODD.code),
            source.copy(weekType = WeekType.EVEN.code), source.withScheduledWeeks(listOf(2, 3, 7, 16)))
        for (course in schedules) {
            for (week in course.scheduledWeeks()) {
                val plan = course.planOccurrenceChange(week, null, settings, listOf(course))
                assertNull(plan.added)
                val retained = requireNotNull(plan.retained)
                assertEquals(course.id, retained.id)
                assertEquals(course.scheduledWeeks() - week, retained.scheduledWeeks())
            }
        }
    }

    @Test fun movingAcrossWeeksCreatesOnlyOneAdditionalSessionUnderTheSameParent() {
        val course = source.withScheduledWeeks(listOf(2, 3, 7, 16))
        val change = course.planOccurrenceChange(7, target, settings, listOf(course))
        assertEquals(course.withScheduledWeeks(listOf(2, 3, 16)), change.retained)
        assertEquals(source.copy(id = 0, location = "B202", dayOfWeek = 3, startSection = 3,
            duration = 1, startWeek = 4, endWeek = 4), change.added)
    }

    @Test fun oneOffSessionSupportsCancellationLocationOnlyChangeAndFreshSameDayReminder() {
        val only = source.withScheduledWeeks(listOf(4))
        val room = target.copy(dayOfWeek = 1, startSection = 1, duration = 2)
        assertEquals(OccurrenceChange(null, null), only.planOccurrenceChange(4, null, settings, listOf(only)))
        assertEquals(OccurrenceChange(only.copy(location = "B202"), null),
            only.planOccurrenceChange(4, room, settings, listOf(only)))
        val later = room.copy(startSection = 5)
        assertEquals(OccurrenceChange(null, only.atOccurrence(later)),
            only.planOccurrenceChange(4, later, settings, listOf(only)))
        assertEquals(OccurrenceChange(only.atOccurrence(target).copy(id = only.id), null),
            only.planOccurrenceChange(4, target, settings, listOf(only)))
    }

    @Test fun rejectStaleSourceMissingWeekInvalidDestinationsAndNoOp() {
        fun reject(course: Course, week: Int, to: OccurrenceTarget?, reviewed: List<Course> = listOf(course)) {
            assertThrows(IllegalArgumentException::class.java) {
                course.planOccurrenceChange(week, to, settings, reviewed)
            }
        }
        reject(source, 3, null, listOf(source.copy(name = "新名称")))
        reject(source.copy(timetableId = 5), 3, null)
        reject(source.copy(weekType = WeekType.ODD.code), 2, null)
        reject(source.withScheduledWeeks(listOf(1, 5)), 2, null)
        reject(source, 0, target)
        reject(source, 2, OccurrenceTarget(2, 1, 1, 2, " A101 "))
        for (to in listOf(target.copy(week = 0), target.copy(week = 19), target.copy(dayOfWeek = 8),
            target.copy(startSection = 0), target.copy(duration = 0), target.copy(duration = Int.MAX_VALUE),
            target.copy(startSection = settings.periods.size, duration = 2))) {
            reject(source, 2, to)
        }
    }

    @Test fun rejectDuplicateTimeInSourceRemainingWeeksOrSiblingButAllowReviewedOtherCourseConflict() {
        val sibling = source.atOccurrence(target).copy(id = 11, location = "另一教室")
        assertThrows(IllegalArgumentException::class.java) {
            source.planOccurrenceChange(2, target, settings, listOf(source, sibling))
        }
        assertThrows(IllegalArgumentException::class.java) {
            source.planOccurrenceChange(2, OccurrenceTarget(4, 1, 1, 2, "B202"), settings, listOf(source))
        }
        val other = sibling.copy(courseId = 8)
        assertNotNull(source.planOccurrenceChange(2, target, settings, listOf(source, other)).added)
    }

    @Test fun backupIcsAndCalendarAllUseOnlyTheAdjustedDates() {
        val course = source.withScheduledWeeks(listOf(1, 2, 3, 6))
        val change = course.planOccurrenceChange(2, target, settings, listOf(course))
        val sessions = listOf(change.retained!!, change.added!!.copy(id = 11))
        val backup = BackupManager.export(listOf(TimetableBackup(Timetable(name = "秋季"), sessions)))
        val restored = BackupManager.parse(backup).timetables.single().courses
        assertEquals(1, restored.map { it.courseId }.distinct().size)
        assertEquals(sessions.map { it.scheduledWeeks() }, restored.map { it.scheduledWeeks() })
        val ics = IcsExporter.export(settings, sessions)
        assertEquals(listOf("20260831T080000", "20260914T080000", "20260923T100000", "20261005T080000"),
            ics.lines().filter { it.startsWith("DTSTART") }.map { it.substringAfter(':') }.sorted())
        assertFalse(ics.contains("RRULE"))
        val zone = ZoneId.of("Asia/Shanghai")
        val events = calendarOccurrences(settings, sessions, Instant.EPOCH, zone)
        val starts = events.map { Instant.ofEpochMilli(it.startMillis).atZone(zone).toLocalDateTime() }
        assertEquals(listOf("2026-08-31T08:00", "2026-09-14T08:00", "2026-09-23T10:00", "2026-10-05T08:00"),
            starts.map { it.toString() })
        assertEquals("B202", events[2].location)
    }
}
