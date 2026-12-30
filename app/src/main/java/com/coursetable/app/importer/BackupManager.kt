package com.coursetable.app.importer

import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.PeriodTime
import com.coursetable.app.data.PeriodUtils
import com.coursetable.app.data.Timetable
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

/** 一个课表及其课程 */
data class TimetableBackup(
    val timetable: Timetable,
    val courses: List<Course>,
    val preserveCourseGroups: Boolean = false
)

data class BackupData(
    val timetables: List<TimetableBackup>,
    val warnings: List<String>,
    val canRestoreDirectly: Boolean = false
) {
    val canReview get() = timetables.all { it.courses.size <= ImportPolicy.MAX_OUTPUT_COURSES }
}

object BackupManager {

    const val FORMAT_VERSION = 4
    // Exact restoration inserts existing groups directly, without building a conflict
    // matrix for the whole file. Interactive review retains its per-table limit.
    const val MAX_BACKUP_SESSIONS = 10_000
    const val MAX_BACKUP_TABLES = ImportPolicy.MAX_TIMETABLES
    private const val MAX_WEEK_TEXT = 240
    private const val TOO_MANY_SESSIONS = "备份超过 $MAX_BACKUP_SESSIONS 条上课记录，无法完整恢复"
    private const val TOO_MANY_TABLES = "备份超过 $MAX_BACKUP_TABLES 个课表，无法完整恢复"
    private const val TOO_LARGE = "备份超过 5 MB，无法完整恢复"

    private fun checkSize(content: String) {
        require(content.length <= DetectedImportType.JSON.maxBytes &&
            content.toByteArray(Charsets.UTF_8).size <= DetectedImportType.JSON.maxBytes) { TOO_LARGE }
    }

    fun export(timetables: List<TimetableBackup>): String {
        require(timetables.isNotEmpty()) { "没有可备份的课表" }
        require(timetables.size <= MAX_BACKUP_TABLES) { TOO_MANY_TABLES }
        require(timetables.sumOf { it.courses.size.toLong() } <= MAX_BACKUP_SESSIONS) { TOO_MANY_SESSIONS }
        val needsDirectRestore = timetables.any { it.courses.size > ImportPolicy.MAX_OUTPUT_COURSES }
        val root = JSONObject()
        root.put("app", "CourseTable")
        root.put("version", FORMAT_VERSION)
        root.put("exportedAt", LocalDateTime.now().toString())

        val tables = JSONArray()
        for (tb in timetables) {
            bounded(tb.timetable.name)
            require(tb.timetable.totalWeeks in 1..60 && tb.timetable.periodDurationMinutes in 20..90 &&
                PeriodUtils.validatePeriods(tb.timetable.periods()) == null) { "请检查「${tb.timetable.name}」的学期和节次设置" }
            require(!needsDirectRestore || tb.validForRestore()) { "请先修正「${tb.timetable.name}」的上课记录，再导出大容量备份" }
            val t = JSONObject()
            t.put("name", tb.timetable.name)
            t.put("semesterStart", tb.timetable.semesterStart().format(DateTimeFormatter.ISO_LOCAL_DATE))
            t.put("totalWeeks", tb.timetable.totalWeeks)
            t.put("periods", JSONArray(tb.timetable.periods().map { it.label() }))
            t.put("periodDuration", tb.timetable.periodDurationMinutes)

            val arr = JSONArray()
            for (c in tb.courses) {
                bounded(c.name)
                bounded(c.teacher)
                bounded(c.location)
                require(c.startWeek in 0..60 && c.endWeek in 0..60) { "课程周次超出范围，无法完整备份" }
                require(c.selectedWeeksCsv.length <= MAX_WEEK_TEXT) { "备份中的周次过长" }
                val o = JSONObject()
                o.put("name", c.name)
                o.put("teacher", c.teacher)
                o.put("location", c.location)
                o.put("dayOfWeek", c.dayOfWeek)
                o.put("startSection", c.startSection)
                o.put("duration", c.duration)
                o.put("startWeek", c.startWeek)
                o.put("endWeek", c.endWeek)
                o.put("weekType", c.weekType)
                o.put("selectedWeeksCsv", c.selectedWeeksCsv)
                o.put("color", c.color)
                o.put("courseKey", c.courseId.takeIf { it > 0 }?.toString() ?: "record-${arr.length()}")
                arr.put(o)
            }
            // Group relations are explicit; local database IDs are never restored verbatim.
            val groups = JSONArray()
            for ((key, sessions) in tb.courses.withIndex().groupBy { it.value.courseId.takeIf { id -> id > 0 }?.toString() ?: "record-${it.index}" }) {
                val first = sessions.first().value
                groups.put(JSONObject().put("key", key).put("name", first.name).put("teacher", first.teacher).put("color", first.color)
                    .put("sessions", JSONArray(sessions.map { arr.getJSONObject(it.index) })))
            }
            t.put("courseGroups", groups)
            tables.put(t)
        }
        root.put("timetables", tables)
        return root.toString().also(::checkSize)
    }

    fun parse(content: String): BackupData = try {
        checkSize(content)
        parseChecked(JSONObject(content))
    } catch (e: IllegalArgumentException) {
        BackupData(emptyList(), listOf(e.message ?: "备份数据无效"))
    } catch (_: org.json.JSONException) {
        BackupData(emptyList(), listOf("备份格式不完整或 JSON 无效"))
    }

    private fun parseChecked(root: JSONObject): BackupData {
        val warnings = mutableListOf<String>()
        if (root.optString("app").isNotEmpty() && root.optString("app") != "CourseTable") {
            return BackupData(emptyList(), warnings + "不是本应用的备份文件")
        }
        if (root.optInt("version", 1) > FORMAT_VERSION) return BackupData(emptyList(), listOf("此备份版本较新，请升级应用"))

        // v2 格式：timetables 数组
        if (root.has("timetables")) {
            val arr = root.getJSONArray("timetables")
            require(arr.length() <= MAX_BACKUP_TABLES) { TOO_MANY_TABLES }
            val result = mutableListOf<TimetableBackup>()
            var remainingCourses = MAX_BACKUP_SESSIONS
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = bounded(o.optString("name").ifBlank { "导入的课表" })
                val timetable = parseTimetableMeta(o, name, warnings)
                val groups = if (o.has("courseGroups")) o.getJSONArray("courseGroups") else null
                val flat = if (groups == null) o.getJSONArray("courses") else JSONArray().apply {
                    require(groups.length() <= remainingCourses) { TOO_MANY_SESSIONS }
                    for (groupIndex in 0 until groups.length()) {
                        val group = groups.getJSONObject(groupIndex)
                        val sessions = group.getJSONArray("sessions")
                        require(sessions.length() > 0) { "备份中有课程缺少上课记录" }
                        require(sessions.length() <= remainingCourses - length()) { TOO_MANY_SESSIONS }
                        for (sessionIndex in 0 until sessions.length()) {
                            val session = sessions.getJSONObject(sessionIndex)
                            put(session.put("courseKey", "group-$groupIndex").put("name", group.optString("name"))
                                .put("teacher", group.optString("teacher")).put("color", group.optLong("color", 0xFF0A84FF)))
                        }
                    }
                }
                require(flat.length() <= remainingCourses) { TOO_MANY_SESSIONS }
                val courses = parseCourses(flat, warnings)
                remainingCourses -= courses.size
                result.add(TimetableBackup(timetable, courses, preserveCourseGroups = groups != null))
            }
            if (result.isEmpty()) warnings.add("备份中没有课表数据")
            val direct = warnings.isEmpty() && result.all { it.preserveCourseGroups && it.validForRestore() }
            val data = BackupData(result, warnings, direct)
            require(direct || data.canReview) { "备份需要校对，单个课表最多可校对 ${ImportPolicy.MAX_OUTPUT_COURSES} 条记录，已停止恢复" }
            return data
        }

        // 兼容 v1 旧格式：settings + courses → 归入一个课表
        require(root.has("courses")) { "不是本应用的备份文件" }
        val legacy = parseLegacy(root, warnings)
        return BackupData(legacy, warnings)
    }

    private fun TimetableBackup.validForRestore(): Boolean {
        // Shortening the visible semester does not delete later occurrences. Keep
        // them intact when migrating a table, even while those weeks are hidden.
        val settings = AppSettings(semesterStart = timetable.semesterStart(), totalWeeks = 60,
            periods = timetable.periods())
        return PeriodUtils.validatePeriods(settings.periods) == null &&
            courses.all { it.toCandidate().fieldErrors(settings).isEmpty() }
    }

    private fun parseTimetableMeta(o: JSONObject, name: String, warnings: MutableList<String>): Timetable {
        val startStr = o.optString("semesterStart")
        val start = try {
            LocalDate.parse(startStr, DateTimeFormatter.ISO_LOCAL_DATE)
        } catch (_: Exception) {
            warnings.add("课表「$name」的学期开始日期无效，已使用默认值")
            AppSettings().semesterStart
        }
        val periods = parsePeriods(o.optJSONArray("periods"))
        require(o.optInt("totalWeeks", 18) in 1..60) { "课表「$name」的学期总周数无效" }
        require(o.optInt("periodDuration", 45) in 20..90) { "课表「$name」的课时长度无效" }
        return Timetable(
            id = 0,
            name = name,
            semesterStartEpochDay = start.toEpochDay(),
            totalWeeks = o.optInt("totalWeeks", 18),
            periodsCsv = Timetable.serializePeriods(
                if (periods.isNotEmpty()) periods else AppSettings.defaultPeriods()
            ),
            periodDurationMinutes = o.optInt("periodDuration", 45)
        )
    }

    private fun parseCourses(
        arr: JSONArray,
        warnings: MutableList<String>
    ): List<Course> {
        val courses = mutableListOf<Course>()
        val courseIds = mutableMapOf<String, Long>()
        var nextCourseId = 1L
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = bounded(o.optString("name"))
            if (name.isBlank()) warnings.add("第 ${i + 1} 条课程名称为空，请校对")
            val startWeek = o.optInt("startWeek", 0)
            val endWeek = o.optInt("endWeek", 0)
            require(startWeek in 0..60 && endWeek in 0..60) { "第 ${i + 1} 条课程周次超出范围" }
            val weeks = o.optString("selectedWeeksCsv")
            require(weeks.length <= MAX_WEEK_TEXT) { "备份中的周次过长" }
            courses.add(
                Course(
                    id = 0,
                    name = name,
                    teacher = bounded(o.optString("teacher")),
                    location = bounded(o.optString("location")),
                    dayOfWeek = o.optInt("dayOfWeek", 0),
                    startSection = o.optInt("startSection", 0),
                    duration = o.optInt("duration", 0),
                    startWeek = startWeek,
                    endWeek = endWeek,
                    weekType = o.optInt("weekType", 0),
                    color = o.optLong("color", 0xFF0A84FF),
                    selectedWeeksCsv = weeks,
                    courseId = o.optString("courseKey").takeIf { it.isNotBlank() }?.let { key ->
                        courseIds.getOrPut(key) { nextCourseId++ }
                    } ?: nextCourseId++
                )
            )
        }
        return courses
    }

    /** 兼容 v1：settings + courses */
    private fun parseLegacy(root: JSONObject, warnings: MutableList<String>): List<TimetableBackup> {
        val st = root.optJSONObject("settings")
        var start = AppSettings().semesterStart
        var totalWeeks = 18
        var periods = AppSettings.defaultPeriods()
        if (st != null) {
            val startStr = st.optString("semesterStart")
            try {
                start = LocalDate.parse(startStr, DateTimeFormatter.ISO_LOCAL_DATE)
            } catch (_: Exception) {
                warnings.add("学期开始日期无效：$startStr")
            }
            totalWeeks = st.optInt("totalWeeks", 18).coerceIn(1, 60)
            val parsed = parsePeriods(st.optJSONArray("periods"))
            if (parsed.isNotEmpty()) periods = parsed
        } else {
            warnings.add("备份中缺少学期设置，已使用默认值")
        }
        val rows = root.getJSONArray("courses")
        require(rows.length() <= ImportPolicy.MAX_OUTPUT_COURSES) { "旧版备份超过 ${ImportPolicy.MAX_OUTPUT_COURSES} 条记录，已停止恢复" }
        val courses = parseCourses(rows, warnings)
        val timetable = Timetable(
            id = 0,
            name = "导入的课表",
            semesterStartEpochDay = start.toEpochDay(),
            totalWeeks = totalWeeks,
            periodsCsv = Timetable.serializePeriods(periods),
            periodDurationMinutes = 45
        )
        return listOf(TimetableBackup(timetable, courses))
    }

    private fun parsePeriods(arr: JSONArray?): List<PeriodTime> {
        val result = mutableListOf<PeriodTime>()
        if (arr == null) return result
        require(arr.length() <= 1440) { "备份中的节次数量无效" }
        for (i in 0 until arr.length()) {
            val token = arr.optString(i).trim()
            val parts = token.split("-")
            require(parts.size == 2) { "备份中的节次时间无效" }
            try {
                val s = LocalTime.parse(parts[0].trim(), PeriodTime.TIME_FMT)
                val e = LocalTime.parse(parts[1].trim(), PeriodTime.TIME_FMT)
                result.add(PeriodTime(s, e))
            } catch (_: Exception) {
                throw ImportRejectedException("备份中的节次时间无效")
            }
        }
        if (result.isNotEmpty()) PeriodUtils.validatePeriods(result)?.let { throw ImportRejectedException(it) }
        return result
    }

    private fun bounded(value: String): String {
        require(value.length <= ImportPolicy.MAX_TEXT_FIELD) { "备份中有文字超过 ${ImportPolicy.MAX_TEXT_FIELD} 字，无法完整恢复" }
        return value
    }
}
