package com.coursetable.app.importer

import com.coursetable.app.data.Course
import com.coursetable.app.data.Timetable
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class BackupSafetyTest {
    private fun table(count: Int, name: String = "课表") = TimetableBackup(
        Timetable(name = name),
        List(count) { index ->
            Course(name = "课程$index", location = "教室$index", dayOfWeek = 1, startSection = 1,
                duration = 2, startWeek = 1, endWeek = 18, courseId = index + 1L)
        }
    )

    private fun roundTrip(vararg tables: TimetableBackup): BackupData {
        val parsed = BackupManager.parse(BackupManager.export(tables.toList()))
        assertEquals(emptyList<String>(), parsed.warnings)
        assertTrue(parsed.canRestoreDirectly)
        assertEquals(tables.map { it.timetable.name }, parsed.timetables.map { it.timetable.name })
        assertEquals(tables.map { it.courses }, parsed.timetables.map { it.courses })
        return parsed
    }

    @Test fun completeBackupCanCrossBothOldLimitsWithoutTruncatingAnyTable() {
        val tables = List(21) { table(if (it == 0) 1500 else if (it == 20) 501 else 0, "学期$it") }
        assertTrue(roundTrip(*tables.toTypedArray()).canReview)
        assertTrue(roundTrip(table(2000)).canReview)
        assertFalse(roundTrip(table(2001)).canReview)
    }

    @Test fun singleGroupCanSpanOldLimitAndRetainHiddenWeeksAndRooms() {
        val source = table(2001)
        val grouped = source.copy(timetable = source.timetable.copy(totalWeeks = 16),
            courses = source.courses.map { it.copy(name = "数学", courseId = 1, selectedWeeksCsv = "1,4,18") })
        val parsed = roundTrip(table(0), grouped)
        assertEquals(16, parsed.timetables.last().timetable.totalWeeks)
    }

    @Test fun overLimitExportAndImportFailAsAWhole() {
        val empty = table(0)
        assertThrows(IllegalArgumentException::class.java) {
            BackupManager.export(List(BackupManager.MAX_BACKUP_TABLES + 1) { empty })
        }
        assertThrows(IllegalArgumentException::class.java) {
            BackupManager.export(listOf(table(BackupManager.MAX_BACKUP_SESSIONS), table(1)))
        }
        val one = JSONObject(BackupManager.export(listOf(table(1)))).getJSONArray("timetables").getJSONObject(0)
        val tables = JSONArray().put(one).put(JSONObject().put("courseGroups", JSONArray().put(
            JSONObject().put("sessions", JSONArray(List(BackupManager.MAX_BACKUP_SESSIONS) { JSONObject() }))
        )))
        val parsed = BackupManager.parse(JSONObject().put("timetables", tables).toString())
        assertTrue(parsed.timetables.isEmpty())
        assertTrue(parsed.warnings.single().contains(BackupManager.MAX_BACKUP_SESSIONS.toString()))
        val tooMany = JSONArray(List(BackupManager.MAX_BACKUP_TABLES + 1) { one })
        assertTrue(BackupManager.parse(JSONObject().put("timetables", tooMany).toString()).timetables.isEmpty())
    }

    @Test fun invalidGroupOrSessionNeverLooksLikeAnEmptyTable() {
        for (broken in listOf("""{"courseGroups":[null]}""", """{"courseGroups":[{"sessions":[]}]}""",
            """{"courseGroups":[{"sessions":[null]}]}""", """{"courses":[null]}""")) {
            val parsed = BackupManager.parse("""{"timetables":[{"courseGroups":[]},$broken]}""")
            assertTrue(parsed.timetables.isEmpty())
            assertTrue(parsed.warnings.isNotEmpty())
        }
        assertTrue(BackupManager.parse("{}").timetables.isEmpty())
    }

    @Test fun bytesAreCheckedEvenWhenChineseTextFitsTheCharacterLimit() {
        val content = """{"courses":[],"note":"${"课".repeat(1_800_000)}"}"""
        assertTrue(content.length < DetectedImportType.JSON.maxBytes)
        val data = BackupManager.parse(content)
        assertTrue(data.timetables.isEmpty())
        assertTrue(data.warnings.single().contains("5 MB"))
    }

    @Test fun invalidRowsStillRequireReviewAndCannotBypassItInLargeExports() {
        val damaged = table(1).let { it.copy(courses = listOf(it.courses.first().copy(dayOfWeek = 8))) }
        val parsed = BackupManager.parse(BackupManager.export(listOf(damaged)))
        assertFalse(parsed.canRestoreDirectly)
        assertTrue(parsed.canReview)
        assertThrows(IllegalArgumentException::class.java) {
            BackupManager.export(listOf(table(2001), damaged))
        }
    }
}
