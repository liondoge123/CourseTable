package com.coursetable.app

import android.app.Application
import com.coursetable.app.data.AppDatabase
import com.coursetable.app.data.CourseRepository
import com.coursetable.app.data.SettingsRepository
import com.coursetable.app.data.TimetableRepository
import com.coursetable.app.reminder.ReminderScheduler
import com.coursetable.app.widget.CourseWidget
import com.coursetable.app.update.UpdateRepository
import com.coursetable.app.update.updateStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

class CourseApp : Application() {
    internal val timetableScrollResets = com.coursetable.app.ui.TimetableScrollResets()

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val installInfo by lazy { packageManager.getPackageInfo(packageName, 0) }
    internal val versionName get() = installInfo.versionName.orEmpty()
    internal val installedOverPrevious get() = installInfo.lastUpdateTime > installInfo.firstInstallTime
    internal val updates by lazy { UpdateRepository(updateStore, applicationScope, versionName) }

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            try { wallpaperRepository.initialize() }
            catch (e: java.io.IOException) { android.util.Log.w("Wallpaper", "Wallpaper cleanup failed", e) }
        }
        com.coursetable.app.importer.TinyTextRecognizer.initialize(this)
        // pdfbox-android 需要从 assets 加载字体度量(.afm)等资源，必须在使用前初始化
        try {
            com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(this)
        } catch (_: Throwable) {
        }

        ReminderScheduler.ensureChannel(this)

        // 播种默认课表（含旧版本 DataStore 学期设置迁移），随后开启提醒自动重排
        applicationScope.launch {
            val legacy = settingsRepository.consumeLegacySemester()
            val activeId = timetableRepository.ensureSeeded(legacy)
            settingsRepository.ensureActiveTimetable(activeId)
            // 首次载入及后续变化都刷新，避免启动期间的变更落在首次重排和订阅之间。
            combine(
                settingsRepository.settings,
                courseRepository.observeAll()
            ) { s, c -> s to c }
                .distinctUntilChanged()
                .collect {
                    launch { CourseWidget.refresh(this@CourseApp) }
                    ReminderScheduler.reschedule(this@CourseApp)
                }
        }
    }

    val database: AppDatabase by lazy { AppDatabase.get(this) }
    val settingsRepository: SettingsRepository by lazy {
        SettingsRepository(this, database.timetableDao())
    }
    val wallpaperRepository: com.coursetable.app.data.WallpaperRepository by lazy {
        com.coursetable.app.data.WallpaperRepository(this, settingsRepository)
    }
    internal fun discardWallpaperDraft(id: String, repository: com.coursetable.app.data.WallpaperRepository = wallpaperRepository) {
        applicationScope.launch {
            try { repository.discard(id) }
            catch (e: java.io.IOException) { android.util.Log.w("Wallpaper", "Draft cleanup failed", e) }
        }
    }
    val timetableRepository: TimetableRepository by lazy {
        TimetableRepository(database.timetableDao(), database.courseDao())
    }
    val courseRepository: CourseRepository by lazy {
        CourseRepository(database.courseDao(), settingsRepository.activeTimetableId)
    }
}
