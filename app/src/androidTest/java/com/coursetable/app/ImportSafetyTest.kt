package com.coursetable.app

import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.coursetable.app.data.AppDatabase
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.Timetable
import com.coursetable.app.data.scheduledWeeks
import com.coursetable.app.importer.CandidateCourse
import com.coursetable.app.importer.BackupManager
import com.coursetable.app.importer.TimetableBackup
import com.coursetable.app.importer.ImportMode
import com.coursetable.app.importer.ImportRequest
import com.coursetable.app.importer.commitImport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class ImportSafetyTest {
    private val original = Timetable(id = 1, name = "已有课表")
    private val course = Course(timetableId = 1, name = "数学", location = "A101",
        dayOfWeek = 1, startSection = 1, duration = 2, startWeek = 1, endWeek = 18)

    private fun withDb(block: suspend AppDatabase.(Course) -> Unit) = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.timetableDao().upsert(original)
            val dao = db.courseDao()
            db.block(dao.byId(dao.upsert(course))!!)
        } finally {
            db.close()
        }
    }

    @Test fun emptyAndUncheckedOverwriteLeaveExistingSessionsUntouched() = withDb { existing ->
        val candidate = CandidateCourse("英语", dayOfWeek = 3, startSection = 3, duration = 2,
            startWeek = 1, endWeek = 9, weekType = 0, included = false)
        val settings = AppSettings(timetableId = original.id)
        val reviewed = listOf(existing)
        for (items in listOf(emptyList(), listOf(candidate, candidate.copy(dayOfWeek = 5)))) {
            try {
                commitImport(ImportRequest(ImportMode.OVERWRITE, items, reviewed), settings)
                fail("overwriting without a selection must fail")
            } catch (_: IllegalArgumentException) {
                assertEquals(reviewed, courseDao().allOnce())
            }
        }
        val selected = listOf(candidate, candidate.copy(dayOfWeek = 5, included = true))
        val summary = commitImport(ImportRequest(ImportMode.OVERWRITE, selected, reviewed), settings)
        assertEquals(1, summary.sessions)
        assertEquals(1, summary.skipped)
        val replacement = courseDao().allOnce().single()
        assertEquals("英语", replacement.name)
        assertEquals(5, replacement.dayOfWeek)
    }

    @Test fun legacyDaoRejectsEmptyOverwriteAndKeepsEmptyAppendHarmless() = withDb { existing ->
        val dao = courseDao()
        try {
            dao.importCourses(original.id, emptyList(), overwrite = true)
            fail("empty replacement must fail")
        } catch (_: IllegalArgumentException) {
            assertEquals(listOf(existing), dao.allOnce())
        }
        dao.importCourses(original.id, emptyList(), overwrite = false)
        assertEquals(listOf(existing), dao.allOnce())
    }

    @Test fun restoreEmptyAndPopulatedTablesKeepsGroupsLocalToEachTable() = withDb { existing ->
        val dao = courseDao()
        val empty = original.copy(name = "空课表", totalWeeks = 12)
        val spring = original.copy(name = "春季")
        val fall = original.copy(name = "秋季")
        // Deliberately reuse local IDs to check that restoration allocates fresh parents and sessions.
        val second = existing.copy(dayOfWeek = 3, location = "B202", selectedWeeksCsv = "1,3,6")
        val ids = dao.restoreTimetables(listOf(
            empty to emptyList(), spring to listOf(existing, second), fall to listOf(existing)
        ))
        assertEquals(3, ids.distinct().size)
        assertFalse(original.id in ids)
        assertEquals(listOf(original, empty.copy(id = ids[0]), spring.copy(id = ids[1]), fall.copy(id = ids[2])),
            timetableDao().allOnce())
        assertTrue(dao.byTimetableOnce(ids[0]).isEmpty())
        val springSessions = dao.byTimetableOnce(ids[1])
        assertEquals(2, springSessions.size)
        assertEquals(1, springSessions.map { it.courseId }.distinct().size)
        val restored = springSessions.single { it.dayOfWeek == 3 }
        assertEquals("B202", restored.location)
        assertEquals(listOf(1, 3, 6), restored.scheduledWeeks())
        val fallSession = dao.byTimetableOnce(ids[2]).single()
        assertEquals(3, setOf(existing.courseId, restored.courseId, fallSession.courseId).size)
        assertEquals(4, dao.allOnce().map { it.id }.distinct().size)
        assertEquals(listOf(existing), dao.byTimetableOnce(original.id))
    }

    @Test fun largeBackupRoundTripDoesNotDropOrDeduplicateRows() = withDb { existing ->
        val sessions = List(2001) { i -> existing.copy(location = "教室$i", courseId = 1L + i / 2) }
        val json = BackupManager.export(listOf(TimetableBackup(original, sessions)))
        val backup = BackupManager.parse(json)
        assertTrue(backup.canRestoreDirectly)
        val id = courseDao().restoreTimetables(backup.timetables.map { it.timetable to it.courses }).single()
        val restored = courseDao().byTimetableOnce(id)
        assertEquals(sessions.map { it.location }, restored.map { it.location })
        assertEquals(1001, restored.map { it.courseId }.distinct().size)
        assertEquals(listOf(existing), courseDao().byTimetableOnce(existing.timetableId))
    }

    @Test fun finalInsertFailureRollsBackAllRestoredTablesParentsAndSessions() = withDb { existing ->
        openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER reject_restore BEFORE INSERT ON course_sessions " +
                "WHEN NEW.dayOfWeek = 5 BEGIN SELECT RAISE(ABORT, 'test failure'); END"
        )
        try {
            courseDao().restoreTimetables(listOf(
                original.copy(name = "空课表") to emptyList(),
                original.copy(name = "春季") to listOf(existing),
                original.copy(name = "秋季") to listOf(existing, existing.copy(dayOfWeek = 5))
            ))
            fail("the last insert must fail")
        } catch (_: SQLiteException) {
            assertEquals(listOf(original), timetableDao().allOnce())
            assertEquals(listOf(existing), courseDao().allOnce())
            val count = openHelper.readableDatabase.query("SELECT COUNT(*) FROM courses").use {
                it.moveToFirst()
                it.getInt(0)
            }
            assertEquals(1, count)
        }
    }
}
