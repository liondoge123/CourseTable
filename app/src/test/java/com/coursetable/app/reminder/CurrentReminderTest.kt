package com.coursetable.app.reminder

import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.PeriodTime
import com.coursetable.app.data.WeekType
import com.coursetable.app.data.withScheduledWeeks
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class CurrentReminderTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val settings = AppSettings(timetableId = 2, semesterStart = LocalDate.of(2026, 9, 1), reminderMinutes = 15)
    private val course = Course(id = 7, timetableId = 2, name = "数学", location = "A101",
        dayOfWeek = 1, startSection = 1, duration = 2, startWeek = 1, endWeek = 18)
    private val date = LocalDate.of(2026, 9, 7) // week 2
    private val planned = date.atTime(7, 45).atZone(zone).toInstant().toEpochMilli()

    @Test fun deletedCancelledOrMovedOccurrenceDoesNotConsumeAnOldAlarm() {
        for (current in listOf(null, course.withScheduledWeeks(listOf(1, 3, 4, 6)),
            course.copy(weekType = WeekType.ODD.code), course.copy(dayOfWeek = 3),
            course.copy(startSection = 3), course.copy(timetableId = 9))) {
            assertNull(currentReminder(settings, current, date, planned, zone))
        }
    }

    @Test fun outdatedCalendarLeadTimeAndTimezoneInvalidateTheScheduledInstant() {
        assertNull(currentReminder(settings.copy(totalWeeks = 1), course, date, planned, zone))
        assertNull(currentReminder(settings.copy(reminderMinutes = 30), course, date, planned, zone))
        assertNull(currentReminder(settings.copy(periods = settings.periods.drop(1)), course, date, planned, zone))
        assertNull(currentReminder(settings, course, date, planned, ZoneId.of("UTC")))
    }

    @Test fun stillValidTriggerUsesCurrentNameAndRoom() {
        val updated = course.copy(name = "高等数学", location = "B202", weekType = WeekType.EVEN.code)
        assertEquals(CurrentReminder("高等数学", "B202", "08:00", 15),
            currentReminder(settings, updated, date, planned, zone))
    }

    @Test fun previousEveningTriggerChecksTheClassDateAndTeachingWeek() {
        val midnight = settings.copy(periods = listOf(PeriodTime(LocalTime.of(0, 5), LocalTime.of(0, 50))))
        val monday = course.copy(duration = 1, weekType = WeekType.EVEN.code)
        val sunday = date.minusDays(1).atTime(23, 50).atZone(zone).toInstant().toEpochMilli()
        assertEquals(CurrentReminder("数学", "A101", "00:05", 15),
            currentReminder(midnight, monday, date, sunday, zone))
    }
}
