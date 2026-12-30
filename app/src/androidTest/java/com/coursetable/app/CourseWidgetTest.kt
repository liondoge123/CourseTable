package com.coursetable.app

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.widget.CourseWidget
import com.coursetable.app.widget.courseWidgetViews
import com.coursetable.app.widget.widgetAgenda
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CourseWidgetTest {
    @Test fun providerRegisteredAndRemoteViewsReapplyAcrossResizeAndEmptyState() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val provider = ComponentName(context, CourseWidget::class.java)
        assertTrue(AppWidgetManager.getInstance(context).installedProviders.any { it.provider == provider })
        val settings = AppSettings(timetableId = 1, semesterStart = LocalDate.of(2026, 8, 31))
        val courses = (1..3).map {
            Course(id = it.toLong(), timetableId = 1, name = "课程$it", location = "教室$it",
                dayOfWeek = 1, startSection = it, duration = 1, startWeek = 1, endWeek = 1)
        }
        val now = settings.semesterStart.atStartOfDay(ZoneId.of("Asia/Shanghai"))
        val agenda = widgetAgenda(settings, courses, now)
        instrumentation.runOnMainSync {
            val view = courseWidgetViews(context, agenda, 110).apply(context, FrameLayout(context))
            val later = view.findViewById<LinearLayout>(R.id.widget_later)
            assertTrue(view.hasOnClickListeners())
            assertEquals("课程1", view.findViewById<TextView>(R.id.widget_title).text.toString())
            assertEquals(View.GONE, later.visibility)
            courseWidgetViews(context, agenda, 210).reapply(context, view)
            assertEquals(View.VISIBLE, later.visibility)
            assertEquals(2, later.childCount)
            assertEquals("课程2", later.getChildAt(0).findViewById<TextView>(R.id.widget_lesson_title).text.toString())
            val empty = widgetAgenda(settings, emptyList(), now)
            courseWidgetViews(context, empty, 210).reapply(context, view)
            assertEquals(0, later.childCount)
            assertEquals(View.GONE, later.visibility)
            assertEquals("今日无课", view.findViewById<TextView>(R.id.widget_status).text.toString())
        }
    }
}
