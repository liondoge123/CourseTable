package com.coursetable.app

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.coursetable.app.data.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class OccurrenceTransactionTest {
    private val settings = AppSettings(timetableId = 1)
    private val target = OccurrenceTarget(4, 3, 3, 2, "B202")

    private fun withDb(block: suspend AppDatabase.(Course) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.timetableDao().upsert(Timetable(id = 1, name = "秋季"))
            val id = db.courseDao().upsert(Course(timetableId = 1, name = "数学", teacher = "李老师",
                location = "A101", dayOfWeek = 1, startSection = 1, duration = 2, startWeek = 1, endWeek = 4))
            db.block(db.courseDao().byId(id)!!)
        } finally {
            db.close()
        }
    }

    @Test fun moveOneWeekThenCancelPreservesSiblingAndOtherTimetables() = withDb { source ->
        val dao = courseDao()
        val sibling = dao.byId(dao.upsert(source.copy(id = 0, dayOfWeek = 2)))!!
        timetableDao().upsert(Timetable(id = 2, name = "春季"))
        val other = dao.byId(dao.upsert(source.copy(id = 0, courseId = 0, timetableId = 2)))!!
        changeOccurrence(source, 2, target, settings, listOf(sibling, source))
        val sessions = dao.byTimetableOnce(1)
        val moved = sessions.single { it.dayOfWeek == 3 }
        assertEquals(source.atOccurrence(target).copy(id = moved.id), moved)
        assertEquals(source.withScheduledWeeks(listOf(1, 3, 4)), dao.byId(source.id))
        assertEquals(3, sessions.size)
        changeOccurrence(moved, 4, null, settings, sessions)
        assertNull(dao.byId(moved.id))
        assertEquals(sibling, dao.byId(sibling.id))
        assertEquals(listOf(other), dao.byTimetableOnce(2))
        assertNotNull(dao.courseRecord(source.courseId))
    }

    @Test fun changingStartTimeOnSameDayKeepsParentUntilLastCancellation() = withDb { source ->
        val dao = courseDao()
        val only = source.withScheduledWeeks(listOf(4))
        dao.upsert(only)
        changeOccurrence(only, 4, target.copy(dayOfWeek = 1), settings, listOf(only))
        val moved = dao.allOnce().single()
        assertNotEquals(only.id, moved.id)
        assertEquals(only.courseId, moved.courseId)
        changeOccurrence(moved, 4, null, settings, listOf(moved))
        assertTrue(dao.allOnce().isEmpty())
        assertNull(dao.courseRecord(only.courseId))
    }

    @Test fun staleSnapshotOrSemesterAndWrongTableAreRejectedBeforeWriting() = withDb { source ->
        val dao = courseDao()
        val sibling = dao.byId(dao.upsert(source.copy(id = 0, dayOfWeek = 2)))!!
        val all = dao.allOnce()
        suspend fun reject(reviewed: List<Course>, options: AppSettings) {
            try {
                changeOccurrence(source, 2, target, options, reviewed)
                fail("stale edit must fail")
            } catch (_: IllegalArgumentException) {
                assertEquals(all, dao.allOnce())
            }
        }
        reject(listOf(source), settings)
        reject(listOf(source, sibling.copy(location = "旧地址")), settings)
        reject(all, settings.copy(semesterStart = settings.semesterStart.plusWeeks(1)))
        reject(all, settings.copy(periods = settings.periods.drop(1)))
        timetableDao().upsert(Timetable(id = 2, name = "春季"))
        reject(emptyList(), settings.copy(timetableId = 2))
    }

    @Test fun failureToInsertMovedSessionRollsBackOriginalWeekRemoval() = withDb { source ->
        openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_move BEFORE INSERT ON course_sessions " +
                "WHEN NEW.dayOfWeek = 3 BEGIN SELECT RAISE(ABORT, 'test failure'); END"
        )
        try {
            changeOccurrence(source, 2, target, settings, listOf(source))
            fail("move must fail")
        } catch (_: SQLiteException) {
            assertEquals(listOf(source), courseDao().allOnce())
        }
    }
}
