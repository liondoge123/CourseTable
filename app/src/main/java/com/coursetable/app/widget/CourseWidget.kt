package com.coursetable.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.coursetable.app.CourseApp
import com.coursetable.app.MainActivity
import com.coursetable.app.R
import com.coursetable.app.data.PeriodTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

// A separate provider lets each size appear as its own choice in the launcher.
// Keep the original receiver name so existing 4×2 instances survive upgrades.
class SquareCourseWidget : CourseWidget()
class StripCourseWidget : CourseWidget()
class AgendaCourseWidget : CourseWidget()
class WeekCourseWidget : CourseWidget()

internal enum class WidgetStyle(val provider: Class<out CourseWidget>, val defaultHeight: Int) {
    SQUARE(SquareCourseWidget::class.java, 110),
    STRIP(StripCourseWidget::class.java, 48),
    TODAY(CourseWidget::class.java, 110),
    AGENDA(AgendaCourseWidget::class.java, 180),
    WEEK(WeekCourseWidget::class.java, 250)
}

open class CourseWidget : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            REFRESH, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED ->
                requestRefresh(context)
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = requestRefresh(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        requestRefresh(context)

    override fun onDisabled(context: Context) = requestRefresh(context)

    private fun requestRefresh(context: Context) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                refresh(app)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val REFRESH = "com.coursetable.app.widget.REFRESH"
        private val lock = Mutex()

        /** Read under the same lock as publication so a broadcast cannot publish an older snapshot. */
        internal suspend fun refresh(context: Context) = withContext(Dispatchers.IO) {
            lock.withLock {
                try {
                    val app = context.applicationContext as CourseApp
                    val manager = AppWidgetManager.getInstance(app)
                    val installed = WidgetStyle.entries.associateWith { style ->
                        manager.getAppWidgetIds(ComponentName(app, style.provider))
                    }
                    val alarm = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                    val intent = Intent(app, CourseWidget::class.java).setAction(REFRESH)
                    if (installed.values.all { it.isEmpty() }) {
                        PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
                            ?.let {
                                alarm.cancel(it)
                                it.cancel()
                            }
                        return@withLock
                    }

                    val refresh = PendingIntent.getBroadcast(app, 0, intent, PendingIntent.FLAG_IMMUTABLE)
                    // Keep a retry if a transient storage failure interrupts an alarm-triggered refresh.
                    var next = System.currentTimeMillis() + 30 * 60_000L
                    try {
                        val settings = app.settingsRepository.settings.first()
                        val courses = app.courseRepository.byTimetableOnce(settings.timetableId)
                        val agenda = widgetAgenda(settings, courses, ZonedDateTime.now())
                        next = agenda.refreshAt.toEpochMilli()
                        for ((style, ids) in installed) {
                            for (id in ids) {
                                try {
                                    val options = manager.getAppWidgetOptions(id)
                                    manager.updateAppWidget(id, widgetViewsForOptions(app, agenda, style, options))
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: RuntimeException) {
                                    // A removed or invalid widget must not prevent the rest from updating.
                                    Log.w("CourseWidget", "${style.name} update failed: ${e.javaClass.simpleName}")
                                    next = minOf(next, System.currentTimeMillis() + 30 * 60_000L)
                                }
                            }
                        }
                    } finally {
                        // One shared, inexact, non-wakeup alarm. Never require precise reminder access.
                        alarm.setWindow(AlarmManager.RTC, next, 10 * 60_000L, refresh)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("CourseWidget", "Refresh failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}

internal fun widgetViewsForOptions(
    context: Context, agenda: WidgetAgenda, style: WidgetStyle, options: Bundle
): RemoteViews {
    val min = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).takeIf { it > 0 } ?: style.defaultHeight
    val max = options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
    val landscape = courseWidgetViews(context, agenda, min, style)
    val expands = when (style) {
        WidgetStyle.SQUARE, WidgetStyle.STRIP -> false
        WidgetStyle.TODAY -> agenda.laterToday.isNotEmpty()
        WidgetStyle.AGENDA, WidgetStyle.WEEK -> true
    }
    return if (expands && max > min) {
        RemoteViews(landscape, courseWidgetViews(context, agenda, max, style))
    } else landscape
}

internal fun courseWidgetViews(
    context: Context, agenda: WidgetAgenda, heightDp: Int, style: WidgetStyle = WidgetStyle.TODAY
): RemoteViews {
    val open = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
        }, PendingIntent.FLAG_IMMUTABLE
    )
    val views = when (style) {
        WidgetStyle.SQUARE, WidgetStyle.STRIP -> compactWidgetViews(context, agenda, square = style == WidgetStyle.SQUARE)
        WidgetStyle.TODAY -> todayWidgetViews(context, agenda, heightDp)
        WidgetStyle.AGENDA -> agendaWidgetViews(context, agenda, heightDp)
        WidgetStyle.WEEK -> weekWidgetViews(context, agenda, heightDp)
    }
    views.setOnClickPendingIntent(R.id.widget_root, open)
    return views
}

private fun todayWidgetViews(context: Context, agenda: WidgetAgenda, heightDp: Int): RemoteViews =
    RemoteViews(context.packageName, R.layout.course_widget).apply {
        setTextViewText(R.id.widget_heading, agenda.heading)
        setTextViewText(R.id.widget_status, agenda.status)
        setTextViewText(R.id.widget_title, agenda.title)
        val lesson = agenda.focus
        setTextViewText(R.id.widget_detail, lesson?.timeLabel ?: agenda.detail)
        setViewVisibility(R.id.widget_clock, if (lesson == null) View.GONE else View.VISIBLE)
        val location = lesson?.course?.location.orEmpty()
        setTextViewText(R.id.widget_room, location)
        setViewVisibility(R.id.widget_room_line, if (location.isBlank()) View.GONE else View.VISIBLE)
        val capacity = ((heightDp - 120) / 30).coerceIn(0, 5)
        val later = agenda.laterToday.take(capacity)
        setViewVisibility(R.id.widget_later, if (later.isEmpty()) View.GONE else View.VISIBLE)
        removeAllViews(R.id.widget_later)
        for (lesson in later) {
            val row = RemoteViews(context.packageName, R.layout.course_widget_lesson)
            row.setTextViewText(R.id.widget_lesson_time, lesson.start.format(PeriodTime.TIME_FMT))
            row.setTextViewText(R.id.widget_lesson_title, lesson.course.name)
            row.setTextViewText(R.id.widget_lesson_location, lesson.course.location)
            addView(R.id.widget_later, row)
        }
    }
