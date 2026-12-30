package com.coursetable.app

import android.app.Instrumentation
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.widget.WidgetStyle
import com.coursetable.app.widget.WidgetAgenda
import com.coursetable.app.widget.courseWidgetViews
import com.coursetable.app.widget.widgetAgenda
import com.coursetable.app.widget.widgetViewsForOptions
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import org.junit.Assert.*
import org.junit.Test

class WidgetStylesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val settings = AppSettings(timetableId = 1, timetableName = "秋季", semesterStart = LocalDate.of(2026, 9, 1))
    private val now = LocalDate.of(2026, 9, 16).atTime(7, 40).atZone(ZoneId.of("Asia/Shanghai"))
    private val palette = listOf(0xFF18AB93L, 0xFF9767E9L, 0xFF3882F4L, 0xFF8863DFL, 0xFF13AB8DL, 0xFFF18F43L, 0xFFDD5788L)
    private fun lesson(id: Long, day: Int, section: Int, name: String, room: String) =
        Course(id = id, timetableId = 1, name = name, dayOfWeek = day, startSection = section,
            duration = 2, location = room, startWeek = 1, endWeek = 18, color = palette[id.toInt() - 1])
    private val courses = listOf(
        lesson(1, 1, 1, "工程制图", "工科楼 B201"),
        lesson(2, 2, 3, "大学英语", "文科楼 501"),
        lesson(3, 3, 1, "高等数学", "教学楼 A302"),
        lesson(4, 3, 5, "数据结构", "计算机楼 206"),
        lesson(5, 3, 7, "羽毛球", "体育馆"),
        lesson(6, 4, 3, "大学物理", "理科楼 101"),
        lesson(7, 5, 5, "线性代数", "综合楼 201")
    )
    private val agenda = widgetAgenda(settings, courses, now)
    private val empty = widgetAgenda(settings, emptyList(), now)
    private fun View.label(id: Int) = findViewById<TextView>(id).text.toString()
    private fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    private fun render(style: WidgetStyle, width: Int, height: Int, data: WidgetAgenda = agenda): View {
        val view = courseWidgetViews(context, data, height, style).apply(context, FrameLayout(context))
        assertTrue(view.hasOnClickListeners())
        return measure(view, width, height)
    }

    private fun measure(view: View, width: Int, height: Int): View {
        view.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY))
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        return view
    }

    private fun View.boundsOf(id: Int): Rect {
        val child = findViewById<View>(id)
        return Rect(0, 0, child.width, child.height).also {
            (this as ViewGroup).offsetDescendantRectToMyCoords(child, it)
        }
    }

    @Test fun allStylesAreIndependentLauncherEntriesWithUsablePreviews() {
        val providers = AppWidgetManager.getInstance(context).installedProviders.associateBy { it.provider }
        val sizes = mapOf(WidgetStyle.SQUARE to (2 to 2), WidgetStyle.STRIP to (4 to 1),
            WidgetStyle.TODAY to (4 to 2), WidgetStyle.AGENDA to (4 to 3), WidgetStyle.WEEK to (4 to 4))
        val names = mutableSetOf<String>()
        val images = mutableSetOf<Int>()
        instrumentation.runOnMainSync {
            for ((style, size) in sizes) {
                val info = providers.getValue(ComponentName(context, style.provider))
                names.add(info.loadLabel(context.packageManager))
                assertEquals(0, info.updatePeriodMillis)
                assertTrue(info.previewImage != 0 && info.previewImage != info.icon && images.add(info.previewImage))
                val image = requireNotNull(info.loadPreviewImage(context, context.resources.displayMetrics.densityDpi))
                val ratio = size.first.toDouble() / size.second
                assertEquals(ratio, image.intrinsicWidth.toDouble() / image.intrinsicHeight, ratio * 0.25)
                if (Build.VERSION.SDK_INT >= 31) {
                    assertEquals(size, info.targetCellWidth to info.targetCellHeight)
                    assertTrue(info.previewLayout != 0)
                    RemoteViews(context.packageName, info.previewLayout).apply(context, FrameLayout(context))
                }
                val options = Bundle().apply {
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, style.defaultHeight)
                    putInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 370)
                }
                val view = widgetViewsForOptions(context, agenda, style, options).apply(context, FrameLayout(context))
                assertTrue(view.hasOnClickListeners())
            }
            assertEquals(5, names.size)
        }
    }

    @Test fun compactCardsKeepTheTimeVisibleAndClearOldData() {
        instrumentation.runOnMainSync {
            for (style in listOf(WidgetStyle.STRIP, WidgetStyle.SQUARE)) {
                val square = style == WidgetStyle.SQUARE
                val view = render(style, if (square) 110 else 250, if (square) 110 else 40)
                assertEquals("高等数学", view.label(R.id.widget_title))
                val time = view.findViewById<TextView>(R.id.compact_time)
                assertEquals("08:00–09:40", time.text.toString())
                assertEquals(0, time.layout.getEllipsisCount(0))
                val tomorrow = widgetAgenda(settings, listOf(courses[5].copy(location = "")), now)
                courseWidgetViews(context, tomorrow, style.defaultHeight, style).reapply(context, view)
                assertEquals("明天", view.label(R.id.widget_status))
                assertEquals(View.GONE, view.findViewById<View>(R.id.widget_detail).visibility)
                courseWidgetViews(context, empty, style.defaultHeight, style).reapply(context, view)
                assertEquals("暂无课程安排", view.label(R.id.widget_title))
                assertEquals("秋季", view.label(R.id.widget_detail))
                assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_detail).visibility)
            }
        }
    }

    @Test fun campusIllustrationLeavesRoomForScheduleAndHandlesMissingLocation() {
        val longName = courses[2].copy(name = "模拟电子技术基础与综合实验", location = "第三教学楼西区多媒体教室 A302")
        val long = widgetAgenda(settings, listOf(longName), now)
        instrumentation.runOnMainSync {
            val view = render(WidgetStyle.TODAY, 250, 110, long)
            val time = view.findViewById<TextView>(R.id.widget_detail)
            assertEquals(0, time.layout.getEllipsisCount(0))
            assertEquals("08:00–09:40", time.text.toString())
            assertTrue(view.boundsOf(R.id.widget_status).bottom <= view.boundsOf(R.id.widget_campus).top)
            assertTrue(view.findViewById<TextView>(R.id.widget_title).layout.lineCount == 1)
            assertEquals(longName.location, view.label(R.id.widget_room))
            val noLocation = render(WidgetStyle.TODAY, 250, 110, empty)
            assertTrue(noLocation.boundsOf(R.id.widget_status).bottom <= noLocation.boundsOf(R.id.widget_campus).top)
            courseWidgetViews(context, empty, 110).reapply(context, view)
            assertEquals(View.GONE, view.findViewById<View>(R.id.widget_clock).visibility)
            assertEquals(View.GONE, view.findViewById<View>(R.id.widget_room_line).visibility)
            courseWidgetViews(context, agenda, 110).reapply(context, view)
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_clock).visibility)
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.widget_room_line).visibility)
            assertEquals("教学楼 A302", view.label(R.id.widget_room))
        }
    }

    @Test fun todayUsesTheFullHeightEvenWhenOnlyTomorrowHasClass() {
        val practice = lesson(1, 4, 1, "实践", "计算机 106").copy(duration = 8)
        val tomorrow = widgetAgenda(settings, listOf(practice), now.withMonth(12).withDayOfMonth(30))
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(250 to 110, 280 to 124, 330 to 155, 360 to 170)) {
                val view = render(WidgetStyle.TODAY, width, height, tomorrow)
                assertEquals("今日无课", view.label(R.id.widget_status))
                assertEquals("明天 · 实践", view.label(R.id.widget_title))
                assertEquals("08:00–17:40", view.label(R.id.widget_detail))
                assertTrue(view.boundsOf(R.id.widget_status).top <= dp(18))
                assertTrue(view.height - view.boundsOf(R.id.widget_room).centerY() <= dp(26))
                assertTrue(view.boundsOf(R.id.widget_title).right <= view.boundsOf(R.id.widget_campus).left)
                assertEquals(0, view.findViewById<TextView>(R.id.widget_detail).layout.getEllipsisCount(0))
                if (width == 330 && InstrumentationRegistry.getArguments().getString("previews") == "true") {
                    streamPreview(view, "tomorrow")
                }
            }
        }
    }

    /** Export the picker artwork from the same sample layouts as Android 12+ launchers. */
    @Test fun renderPickerPreviews() {
        if (InstrumentationRegistry.getArguments().getString("previews") != "true") return
        val layouts = mapOf(
            "today" to Triple(R.layout.course_widget, 320, 150),
            "square" to Triple(R.layout.widget_square, 144, 144),
            "strip" to Triple(R.layout.widget_strip, 300, 62),
            "agenda" to Triple(R.layout.widget_agenda, 280, 188),
            "week" to Triple(R.layout.week_widget_preview, 300, 300)
        )
        instrumentation.runOnMainSync {
            for ((name, size) in layouts) {
                val (layout, width, height) = size
                val view = RemoteViews(context.packageName, layout).apply(context, FrameLayout(context))
                streamPreview(measure(view, width, height), name)
            }
        }
    }

    private fun streamPreview(view: View, name: String) {
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        streamBitmap(bitmap, "PREVIEW_$name")
        bitmap.recycle()
    }

    @Test fun timelineResizesAcrossDaysAndReplacesPreviewAndStaleRows() {
        instrumentation.runOnMainSync {
            val view = render(WidgetStyle.AGENDA, 250, 180)
            val list = view.findViewById<LinearLayout>(R.id.agenda_widget_lessons)
            assertEquals(3, list.childCount)
            assertEquals("高等数学", list.getChildAt(0).label(R.id.agenda_widget_title))
            assertEquals("今天", list.getChildAt(0).label(R.id.agenda_widget_date))
            assertTrue(list.getChildAt(2).height >= dp(43))
            assertEquals(list.height, list.getChildAt(2).bottom)
            val preview = RemoteViews(context.packageName, R.layout.widget_agenda).apply(context, FrameLayout(context))
            val tall = measure(preview, 360, 340)
            val rows = tall.findViewById<LinearLayout>(R.id.agenda_widget_lessons)
            assertTrue(rows.height >= dp(290))
            assertEquals(rows.height, rows.getChildAt(rows.childCount - 1).bottom)
            courseWidgetViews(context, agenda, 224, WidgetStyle.AGENDA).reapply(context, view)
            assertEquals(4, list.childCount)
            assertEquals("明天", list.getChildAt(3).label(R.id.agenda_widget_date))
            courseWidgetViews(context, agenda, 400, WidgetStyle.AGENDA).reapply(context, view)
            assertEquals(8, list.childCount)
            courseWidgetViews(context, empty, 180, WidgetStyle.AGENDA).reapply(context, view)
            assertEquals(0, list.childCount)
            assertEquals(View.VISIBLE, view.findViewById<View>(R.id.agenda_widget_empty).visibility)
        }
    }

    @Test fun weeklyOverviewHighlightsTodayAndKeepsAllSevenDaysWhenResized() {
        instrumentation.runOnMainSync {
            val view = render(WidgetStyle.WEEK, 250, 250)
            val days = view.findViewById<LinearLayout>(R.id.week_widget_days)
            assertEquals(7, days.childCount)
            assertEquals("工程制图", days.getChildAt(0).label(R.id.week_widget_title))
            assertEquals("无课", days.getChildAt(6).label(R.id.week_widget_title))
            assertTrue(days.getChildAt(6).height > 0)
            assertNotNull(days.getChildAt(2).background)
            assertEquals("+2", days.getChildAt(2).label(R.id.week_widget_more))
            courseWidgetViews(context, agenda, 340, WidgetStyle.WEEK).reapply(context, view)
            assertEquals(7, days.childCount)
            assertEquals("+1", days.getChildAt(2).label(R.id.week_widget_more))
            assertEquals("数据结构", days.getChildAt(2).label(R.id.week_widget_second_title))
            assertEquals("14:00", days.getChildAt(2).label(R.id.week_widget_second_time))
            courseWidgetViews(context, empty, 250, WidgetStyle.WEEK).reapply(context, view)
            assertEquals("无课", days.getChildAt(2).label(R.id.week_widget_title))
            assertEquals(View.GONE, days.getChildAt(2).findViewById<View>(R.id.week_widget_second).visibility)
        }
    }

    /** Optional visual regression output, streamed to the host without writing to device storage. */
    @Test fun renderWidgetGallery() {
        val bitmap = Bitmap.createBitmap(dp(624), dp(518), Bitmap.Config.ARGB_8888)
        instrumentation.runOnMainSync {
            val canvas = Canvas(bitmap)
            val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            canvas.drawColor(if (dark) 0xff0b1020.toInt() else 0xffdce6f5.toInt())
            val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                textSize = dp(13).toFloat()
                color = if (dark) 0xffc1cfe5.toInt() else 0xff35435c.toInt()
                isFakeBoldText = true
            }
            fun card(style: WidgetStyle, caption: String, x: Int, y: Int, w: Int, h: Int, data: WidgetAgenda = agenda) {
                val view = render(style, w, h, data)
                canvas.save()
                canvas.translate(dp(x).toFloat(), dp(y).toFloat())
                canvas.drawText(caption, dp(4).toFloat(), -dp(10).toFloat(), label)
                view.draw(canvas)
                canvas.restore()
            }
            card(WidgetStyle.STRIP, "4 × 1   课程横条", 22, 44, 280, 56)
            card(WidgetStyle.TODAY, "4 × 2   今日课程", 22, 142, 280, 124)
            card(WidgetStyle.AGENDA, "4 × 3   近期课程", 22, 308, 280, 188)
            card(WidgetStyle.SQUARE, "2 × 2   下一节课", 322, 44, 132, 132)
            card(WidgetStyle.SQUARE, "2 × 2   跨天显示", 470, 44, 132, 132,
                widgetAgenda(settings, courses, now.plusHours(12)))
            card(WidgetStyle.WEEK, "4 × 4   本周课表", 322, 218, 280, 278)
        }
        if (InstrumentationRegistry.getArguments().getString("gallery") == "true") {
            streamBitmap(bitmap, "WIDGET_PNG")
        }
        bitmap.recycle()
    }

    private fun streamBitmap(bitmap: Bitmap, tag: String) {
        val bytes = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, bytes)
        Base64.encodeToString(bytes.toByteArray(), Base64.NO_WRAP).chunked(4096).forEach { chunk ->
            instrumentation.sendStatus(0, Bundle().apply {
                putString(Instrumentation.REPORT_KEY_STREAMRESULT, "\n${tag}:$chunk\n")
            })
        }
    }
}
