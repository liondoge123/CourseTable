package com.coursetable.app.widget

import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.PeriodTime
import com.coursetable.app.data.WeekType
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetAgendaTest {
    private val settings = AppSettings(
        timetableId = 5, timetableName = "秋季", semesterStart = LocalDate.of(2026, 9, 1), totalWeeks = 18
    )
    private val lecture = Course(
        id = 1, timetableId = 5, name = "英语", location = "A203", dayOfWeek = 1, startSection = 1,
        duration = 2, startWeek = 1, endWeek = 18
    )
    private val monday = ZonedDateTime.of(2026, 8, 31, 8, 0, 0, 0, ZoneId.of("Asia/Shanghai"))

    @Test fun transitionsAtRealPeriodBoundariesAndNeverShowsPastClassesAsCurrent() {
        val later = lecture.copy(id = 2, name = "数学", startSection = 3)
        val courses = listOf(later, lecture)
        val before = widgetAgenda(settings, courses, monday.minusMinutes(1))
        assertEquals("下一节课", before.status)
        assertEquals("英语", before.title)
        assertEquals("08:00–09:40   ·   A203", before.detail)
        assertEquals(listOf(later), before.laterToday.map { it.course })
        assertEquals(monday.toInstant(), before.refreshAt)
        assertTrue(before.heading.contains("第 1 周"))
        val current = widgetAgenda(settings, courses, monday)
        assertEquals("正在上课", current.status)
        assertEquals(monday.plusMinutes(100).toInstant(), current.refreshAt)
        val after = widgetAgenda(settings, courses, monday.plusMinutes(100))
        assertEquals("下一节课", after.status)
        assertEquals("数学", after.title)
        assertTrue(after.laterToday.isEmpty())
        assertEquals(monday.plusHours(2).toInstant(), after.refreshAt)
    }

    @Test fun overlappingCoursesRefreshAtEveryVisibleChange() {
        val courses = listOf(lecture.copy(duration = 4), lecture.copy(id = 2, startSection = 2, duration = 1))
        assertEquals(monday.plusMinutes(55).toInstant(), widgetAgenda(settings, courses, monday).refreshAt)
        val overlap = widgetAgenda(settings, courses, monday.plusMinutes(55))
        assertTrue(overlap.status.contains("2"))
        assertEquals(monday.plusMinutes(100).toInstant(), overlap.refreshAt)
    }

    @Test fun emptyDaysAndCompletedDaysPreviewTheNextLessonAndRefreshAtLocalMidnight() {
        val tomorrow = lecture.copy(dayOfWeek = 2, name = "物理")
        val done = widgetAgenda(settings, listOf(lecture, tomorrow), monday.plusHours(3))
        assertEquals("今日已结束", done.status)
        assertEquals("明天 · 物理", done.title)
        val dayOff = widgetAgenda(settings, listOf(tomorrow), monday)
        assertEquals("今日无课", dayOff.status)
        assertEquals(done.title, dayOff.title)
        assertEquals(monday.plusHours(16).toInstant(), dayOff.refreshAt)
        assertEquals("下一节课", widgetAgenda(settings, listOf(tomorrow), monday.plusHours(16)).status)
    }

    @Test fun honorsParitySelectedWeeksActiveTimetableAndChangedPeriods() {
        val odd = lecture.copy(weekType = WeekType.ODD.code)
        val moved = lecture.copy(name = "调课", selectedWeeksCsv = "2,4,7", duration = 1)
        val courses = listOf(lecture.copy(timetableId = 6), odd, moved)
        val weekTwo = monday.plusWeeks(1)
        val result = widgetAgenda(settings, courses, weekTwo)
        assertEquals("调课", result.title)
        assertTrue(result.laterToday.isEmpty())
        val changed = settings.copy(periods = listOf(PeriodTime(LocalTime.of(12, 0), LocalTime.of(12, 35))))
        assertEquals(weekTwo.plusHours(4).toInstant(), widgetAgenda(changed, courses, weekTwo).refreshAt)
        val cancelled = widgetAgenda(settings, listOf(odd), weekTwo)
        assertEquals("今日无课", cancelled.status)
        assertTrue(cancelled.title.startsWith("9月14日"))
    }

    @Test fun ignoresMissingSectionsAndShowsSemesterEndWithoutClampingDates() {
        val sessions = listOf(lecture.copy(duration = 0), lecture.copy(startSection = 99), lecture.copy(dayOfWeek = 8))
        val empty = widgetAgenda(settings, sessions, monday)
        assertEquals("暂无课程安排", empty.title)
        assertEquals("秋季", empty.detail)
        assertEquals("本学期已结束", widgetAgenda(settings, listOf(lecture), monday.plusWeeks(18)).title)
    }

    @Test fun weeklyOverviewKeepsEarlierDaysAndPastLessonsButAgendaOnlyShowsUpcoming() {
        val tuesday = monday.plusDays(1).plusHours(2)
        val morning = lecture.copy(id = 2, dayOfWeek = 2)
        val current = lecture.copy(id = 3, dayOfWeek = 2, startSection = 3)
        val sunday = lecture.copy(id = 4, dayOfWeek = 7, selectedWeeksCsv = "1,4")
        val result = widgetAgenda(settings, listOf(sunday, current, morning, lecture), tuesday)
        assertEquals(listOf(lecture), result.weekLessons[monday.toLocalDate()]!!.map { it.course })
        assertEquals(listOf(morning, current), result.weekLessons[tuesday.toLocalDate()]!!.map { it.course })
        assertEquals(listOf(current, sunday, lecture), result.upcoming.take(3).map { it.course })
        assertEquals(current, result.focus!!.course)
        assertEquals(8, result.upcoming.size)
    }

    @Test fun upcomingUsesEarliestEightAcrossSessionsAndWeeksEvenWhenInputIsReversed() {
        val courses = (1..7).map { day -> lecture.copy(dayOfWeek = day, id = day.toLong()) }
        val result = widgetAgenda(settings, courses.reversed(), monday)
        assertEquals((0L..7L).map { monday.plusDays(it).toLocalDate() }, result.upcoming.map { it.date })
        assertEquals(7, result.weekLessons.size)
        val repeated = widgetAgenda(settings, listOf(lecture.copy(weekType = WeekType.EVEN.code)), monday)
        assertEquals((1L..15L step 2).map { monday.plusWeeks(it).toLocalDate() }, repeated.upcoming.map { it.date })
    }

    @Test fun singleWeekMoveDoesNotCreateAPhantomClassAndOnlyActiveTableAppears() {
        val cancelled = lecture.copy(selectedWeeksCsv = "1,3,4")
        val makeup = lecture.copy(id = 2, dayOfWeek = 4, startWeek = 2, endWeek = 2)
        val courses = listOf(lecture.copy(timetableId = 8), cancelled, makeup)
        val result = widgetAgenda(settings, courses, monday.plusWeeks(1))
        assertEquals(2, result.week)
        assertEquals(listOf(makeup), result.weekLessons.values.flatten().map { it.course })
        assertEquals(listOf(makeup, cancelled, cancelled), result.upcoming.map { it.course })
        val before = widgetAgenda(settings, courses, monday.minusDays(1))
        assertTrue(before.weekLessons.isEmpty())
        assertEquals(cancelled, before.focus!!.course)
        val after = widgetAgenda(settings, courses, monday.plusWeeks(18))
        assertTrue(after.weekLessons.isEmpty())
        assertTrue(after.upcoming.isEmpty())
    }
}
