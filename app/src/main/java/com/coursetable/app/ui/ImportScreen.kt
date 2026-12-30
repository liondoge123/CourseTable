package com.coursetable.app.ui

import android.net.Uri
import androidx.room.withTransaction
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import com.coursetable.app.CourseApp
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.TimetableRepository
import com.coursetable.app.data.WeekType
import com.coursetable.app.importer.CandidateCourse
import com.coursetable.app.importer.BackupData
import com.coursetable.app.importer.BackupManager
import com.coursetable.app.importer.ExcelTimetableImporter
import com.coursetable.app.importer.IcsImporter
import com.coursetable.app.importer.IcsParser
import com.coursetable.app.importer.PdfParseResult
import com.coursetable.app.importer.VisualTimetableImporter
import com.coursetable.app.importer.VisualImportSession
import com.coursetable.app.importer.PreparedImportImage
import com.coursetable.app.importer.ImageSelection
import com.coursetable.app.importer.ImageImportPreparation
import com.coursetable.app.importer.DetectedImportType
import com.coursetable.app.importer.ImportPolicy
import com.coursetable.app.importer.ImportRejectedException
import com.coursetable.app.importer.fieldErrors
import com.coursetable.app.importer.reviewIssues
import com.coursetable.app.importer.commitImport
import com.coursetable.app.importer.toCandidate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import com.coursetable.app.ui.icons.Icons
import com.coursetable.app.ui.liquid.*
import com.coursetable.app.ui.theme.CourseColorPalette
import com.coursetable.app.ui.theme.LiquidTheme as MaterialTheme
import com.coursetable.app.ui.theme.toArgbLong
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val WEEKDAY_NAMES2 = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** Close a completed result if cancellation prevents ownership reaching Compose. */
private suspend fun <T : java.io.Closeable> loadImportResource(producer: suspend () -> T): T {
    var resource: T? = null
    try {
        return withContext(Dispatchers.IO) { producer().also { resource = it } }
    } catch (e: Throwable) {
        resource?.close()
        throw e
    }
}

data class IncomingFile(val uri: Uri, val mimeType: String?) {
    companion object {
        fun fromIntent(intent: android.content.Intent?): IncomingFile? {
            if (intent == null) return null
            return when (intent.action) {
                android.content.Intent.ACTION_SEND -> {
                    @Suppress("DEPRECATION")
                    val uri = intent.getParcelableExtra<android.os.Parcelable>(android.content.Intent.EXTRA_STREAM) as? Uri
                    if (uri != null) IncomingFile(uri, intent.type) else null
                }
                android.content.Intent.ACTION_VIEW -> {
                    intent.data?.let { IncomingFile(it, intent.type) }
                }
                else -> null
            }
        }
    }
}

internal sealed class ImportPreview {
    val imports: List<com.coursetable.app.importer.ParsedImport> by lazy { when(this) {
        is Ics -> listOf(com.coursetable.app.importer.ParsedImport(courses.map { courseToCandidate(it) }, warnings))
        is Pdf -> listOf(com.coursetable.app.importer.ParsedImport(result.candidates, result.warnings))
        is Backup -> data.timetables.map { table -> com.coursetable.app.importer.ParsedImport(table.courses.map { c -> courseToCandidate(c).let { if(table.preserveCourseGroups) it else it.copy(groupKey = null) } }, data.warnings, table.timetable) }
    } }
    data class Ics(val courses: List<Course>, val warnings: List<String>) : ImportPreview()
    data class Backup(val data: BackupData) : ImportPreview() {
        val review = BackupReviewState(!data.canRestoreDirectly)
    }
    data class Pdf(val result: PdfParseResult, val sourceLabel: String = "PDF 课表") : ImportPreview()
}

internal class ImportFlowState : androidx.lifecycle.ViewModel() {
    val busy = mutableStateOf(false)
    val pendingPreview = mutableStateOf<ImportPreview?>(null)
    val overwriteMode = mutableStateOf(false)
    val previewPath = mutableStateOf<String?>(null)
    val reviewCandidates = mutableStateOf<List<CandidateCourse>>(emptyList())
    val candidatesEdited = mutableStateOf(false)
    val visualSession = mutableStateOf<VisualImportSession?>(null)
    val preparedImage = mutableStateOf<PreparedImportImage?>(null)
    val autoRecognizing = mutableStateOf(false)
    val choosingImage = mutableStateOf(false)
    val imageSelection = mutableStateOf(ImageSelection())
    val selectionError = mutableStateOf<String?>(null)
    val reviewDirty = mutableStateOf(false)
    val completed = mutableStateOf(false)
    var recognitionJob: Job? = null
    val progress = mutableStateOf("正在准备图片…")
    fun clearDraft() {
        visualSession.value?.close(); visualSession.value = null
        preparedImage.value?.close(); preparedImage.value = null
        pendingPreview.value = null
        reviewCandidates.value = emptyList()
        reviewDirty.value = false
    }
    override fun onCleared() {
        visualSession.value?.close()
        preparedImage.value?.close()
    }
}

@Composable
fun ImportScreen(
    incoming: IncomingFile? = null,
    onConsumed: () -> Unit = {},
    initialEntry: ImportEntry = ImportEntry.HUB,
    onBack: (() -> Unit)? = null,
    bottomContentPadding: Dp = 0.dp,
    onSubpageChanged: (Boolean) -> Unit = {},
    onImported: () -> Unit = {},
    flowKey: String = "root-import",
    recognizeImage: (suspend (android.content.Context, PreparedImportImage, ImageSelection, AppSettings) -> VisualImportSession)? = null
) {
    val context = LocalContext.current
    val app = remember(context) { context.applicationContext as CourseApp }
    val repo = remember { app.courseRepository }
    val settingsRepo = remember { app.settingsRepository }
    val timetableRepo = remember { app.timetableRepository }
    // The retained hub and an external-file page can coexist under the same Activity.
    val flowState: ImportFlowState = androidx.lifecycle.viewmodel.compose.viewModel(key = flowKey)
    val scope = flowState.viewModelScope

    val settingsState = remember(settingsRepo) {
        settingsRepo.settings.stateIn(scope, SharingStarted.WhileSubscribed(5000), AppSettings())
    }
    val settings by settingsState.collectAsState()

    val importPageActive = LocalBackLayerActive.current
    LaunchedEffect(flowState.completed.value, importPageActive) {
        if (importPageActive && flowState.completed.value) { flowState.completed.value = false; onImported() }
    }
    var busy by flowState.busy
    var pendingPreview by flowState.pendingPreview
    var overwriteMode by flowState.overwriteMode
    var previewPath by flowState.previewPath
    var reviewCandidates by flowState.reviewCandidates
    var candidatesEdited by flowState.candidatesEdited
    var visualSession by flowState.visualSession
    var preparedImage by flowState.preparedImage
    var autoRecognizing by flowState.autoRecognizing
    var choosingImage by flowState.choosingImage
    var imageSelection by flowState.imageSelection
    var selectionError by flowState.selectionError
    var reviewDirty by flowState.reviewDirty
    var showEduImport by androidx.compose.runtime.saveable.rememberSaveable(initialEntry) { mutableStateOf(initialEntry == ImportEntry.EDU) }
    var showPasteImport by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var displayedPasteImport by remember { mutableStateOf(false) }
    if (showPasteImport || showEduImport) displayedPasteImport = showPasteImport
    val subpageScrollVisit = rememberPageScrollVisit(when {
        showPasteImport -> "paste"
        showEduImport -> "edu"
        else -> null
    })
    var entryHandled by androidx.compose.runtime.saveable.rememberSaveable(initialEntry) { mutableStateOf(false) }

    val reviewPageOpen = (pendingPreview as? ImportPreview.Backup)?.review?.reviewing ?: (pendingPreview != null)
    var subpageMounted by remember { mutableStateOf(false) }
    LaunchedEffect(subpageMounted, reviewPageOpen, importPageActive) {
        if (importPageActive) onSubpageChanged(subpageMounted || reviewPageOpen)
    }

    fun toast(msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    suspend fun refineVisual(result: PdfParseResult): PdfParseResult {
        val history = repo.byTimetableOnce(settings.timetableId)
        return withContext(Dispatchers.Default) { com.coursetable.app.importer.TimetablePostProcessor.apply(result, history) }
    }

    suspend fun handleUri(uri: Uri, mimeType: String?) {
        if (busy || autoRecognizing || choosingImage || pendingPreview != null) {
            toast("请先完成或取消当前导入")
            return
        }
        reviewDirty = false
        flowState.recognitionJob = currentCoroutineContext().job
        flowState.progress.value = "正在读取课表文件…"
        busy = true
        try {
            ImportPolicy.requireExternalContentUri(uri)
            val detected = withContext(Dispatchers.IO) { ImportPolicy.sniff(context, uri, mimeType) }
            when (detected) {
                DetectedImportType.ICS -> {
                    val content = withContext(Dispatchers.IO) { ImportPolicy.readText(context, uri, detected) }
                    if (content.isNullOrBlank()) {
                        toast("文件为空")
                    } else {
                        val importSettings = settings
                        val (parsed, outcome) = withContext(Dispatchers.Default) {
                            val parsed = IcsParser.parse(content)
                            parsed to IcsImporter.convert(parsed.events, importSettings)
                        }
                        if (parsed.events.isEmpty()) {
                            toast("没有找到可导入的课程日程（${parsed.warnings.joinToString("；").ifBlank { "格式不受支持" }}）")
                        } else {
                            pendingPreview = ImportPreview.Ics(outcome.courses, parsed.warnings + outcome.warnings)
                            reviewCandidates = pendingPreview!!.imports.single().candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                            overwriteMode = false
                        }
                    }
                }
                DetectedImportType.JSON -> {
                    val content = withContext(Dispatchers.IO) { ImportPolicy.readText(context, uri, detected) }
                    if (content.isNullOrBlank()) {
                        toast("文件为空")
                    } else {
                        val data = withContext(Dispatchers.Default) { BackupManager.parse(content) }
                        if (data.timetables.isEmpty()) {
                            toast(data.warnings.joinToString("\n").ifBlank { "备份文件无效" })
                        } else {
                            pendingPreview = ImportPreview.Backup(data)
                            overwriteMode = false
                        }
                    }
                }
                DetectedImportType.PDF -> {
                    val session = loadImportResource {
                        VisualTimetableImporter.open(context, uri, true, settings) { flowState.progress.value = it }
                    }
                    visualSession = session
                    val refined = refineVisual(session.result)
                    reviewCandidates = refined.candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                    candidatesEdited = true
                    pendingPreview = ImportPreview.Pdf(refined)
                    previewPath = session.path
                    overwriteMode = false
                }
                DetectedImportType.IMAGE -> {
                    preparedImage = loadImportResource { ImageImportPreparation.prepare(context, uri) }
                    imageSelection = ImageSelection()
                    selectionError = null
                    autoRecognizing = true
                    reviewDirty = false
                    overwriteMode = false
                }
                DetectedImportType.CSV, DetectedImportType.XLSX -> {
                    val bytes = withContext(Dispatchers.IO) { ImportPolicy.readBytes(context, uri, detected) }
                    val result = withContext(Dispatchers.IO) {
                        if (detected == DetectedImportType.XLSX) ExcelTimetableImporter.parseXlsx(bytes)
                        else ExcelTimetableImporter.parseCsv(bytes.toString(Charsets.UTF_8))
                    }
                    if (result.candidates.isEmpty()) {
                        toast(result.warnings.joinToString("\n").ifBlank { "未能从表格中识别出课程" })
                    } else {
                        candidatesEdited = false
                        pendingPreview = ImportPreview.Pdf(result, "Excel/CSV 表格")
                        reviewCandidates = pendingPreview!!.imports.single().candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                        previewPath = "表格解析"
                        overwriteMode = false
                    }
                }
            }
        } catch (t: CancellationException) {
            throw t
        } catch (t: ImportRejectedException) {
            toast(t.message ?: "文件不符合安全导入要求")
        } catch (t: Throwable) {
            android.util.Log.e("CourseTableImport", "Import failed", t)
            toast("读取失败，文件可能已损坏或格式不受支持")
        } finally {
            busy = false
            flowState.recognitionJob = null
        }
    }

    suspend fun recognizePrepared(image: PreparedImportImage) {
        flowState.recognitionJob = currentCoroutineContext().job
        busy = true
        selectionError = null
        try {
            val session = loadImportResource { recognizeImage?.invoke(context, image, imageSelection, settings) ?: ImageImportPreparation.recognizeWithProgress(context, image, imageSelection, settings) { flowState.progress.value = it } }
            if (session.result.candidates.isEmpty()) {
                session.close()
                selectionError = "未识别到课程，请重试或调整范围，保留星期和节次表头"
            } else {
                visualSession?.takeIf { it.directory != session.directory }?.close()
                visualSession = session
                val refined = refineVisual(session.result)
                reviewCandidates = refined.candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                candidatesEdited = true
                reviewDirty = false
                pendingPreview = ImportPreview.Pdf(refined, "图片课表")
                previewPath = session.path
                choosingImage = false
            }
        } catch (e: CancellationException) { selectionError = "识别已取消，可重新识别或调整范围"; throw e }
        catch (e: Exception) { selectionError = "识别失败：${e.message ?: "请重试"}" }
        finally { busy = false; autoRecognizing = false; flowState.recognitionJob = null }
    }

    LaunchedEffect(preparedImage, autoRecognizing, importPageActive) {
        if (importPageActive && autoRecognizing) preparedImage?.let { recognizePrepared(it) }
    }

    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch { handleUri(uri, null) }
    }

    LaunchedEffect(initialEntry, importPageActive) {
        if (importPageActive && !entryHandled) {
            entryHandled = true
            when (initialEntry) {
                ImportEntry.EDU -> showEduImport = true
                ImportEntry.FILE, ImportEntry.BACKUP -> openFile.launch("*/*")
                else -> Unit
            }
        }
    }

    LaunchedEffect(incoming, importPageActive) {
        if (!importPageActive) return@LaunchedEffect
        val inc = incoming ?: return@LaunchedEffect
        handleUri(inc.uri, inc.mimeType)
        onConsumed()
        if (initialEntry == ImportEntry.INCOMING && pendingPreview == null && preparedImage == null) {
            onBack?.invoke()
        }
    }

    CompositionLocalProvider(
        LocalBackLayerActive provides (LocalBackLayerActive.current && !reviewPageOpen),
        LocalPageScrollKey provides subpageScrollVisit
    ) {
    PredictivePageTransition(
        targetState = showPasteImport || showEduImport,
        onBack = {
            if (showPasteImport) showPasteImport = false
            else if (initialEntry == ImportEntry.EDU && onBack != null) onBack()
            else showEduImport = false
        },
        onMountedChanged = { subpageMounted = it }
    ) { isSubpage ->
        if (isSubpage && displayedPasteImport) {
            PasteImportScreen(settings = settings, onParsed = { result ->
                reviewCandidates = result.candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                candidatesEdited = false
                pendingPreview = ImportPreview.Pdf(result, "粘贴课表")
                previewPath = "粘贴导入"
                overwriteMode = false
            }, onBack = { showPasteImport = false })
        } else if (isSubpage) {
            EduImportScreen(
                semesterStart = settings.semesterStart,
                onPaste = { showPasteImport = true; showEduImport = false },
                onDone = { result, sourceLabel ->
                    reviewCandidates = result.candidates.map { it.copy(draftId = java.util.UUID.randomUUID().toString()) }
                    candidatesEdited = false
                    pendingPreview = ImportPreview.Pdf(result, sourceLabel)
                    previewPath = "教务系统"
                    overwriteMode = false
                    showEduImport = false
                },
                onCancel = {
                    if (initialEntry == ImportEntry.EDU && onBack != null) onBack()
                    else showEduImport = false
                }
            )
        } else {
            LiquidScrollablePage { pageInsets ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(pageInsets.pagePadding(extraBottom = bottomContentPadding)),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                        }
                    }
                    Column {
                        Text(
                            "课程数据导入",
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                ImportCard(
                    icon = Icons.Filled.School,
                    title = "从教务系统导入",
                    subtitle = "登录学校教务系统并自动获取课表",
                    enabled = !busy,
                    onClick = {
                        overwriteMode = false
                        showEduImport = true
                    }
                )

                ImportCard(
                    icon = Icons.Filled.FileImport,
                    title = "从文件导入",
                    subtitle = "支持 ICS、Excel、CSV、PDF 与图片",
                    enabled = !busy,
                    onClick = {
                        overwriteMode = false
                        openFile.launch("*/*")
                    }
                )

                ImportCard(
                    icon = Icons.Filled.FileImport,
                    title = "粘贴导入",
                    subtitle = "教务文本、AI JSON 与课表分享；可复制 AI 提示词",
                    enabled = !busy,
                    onClick = { showPasteImport = true }
                )

                ImportCard(
                    icon = Icons.Filled.Restore,
                    title = "从备份恢复",
                    subtitle = "恢复本应用导出的 JSON 课表备份",
                    enabled = !busy,
                    onClick = {
                        overwriteMode = false
                        openFile.launch("*/*")
                    }
                )

            }
            }
        }
    }

    if (preparedImage != null && !choosingImage && pendingPreview == null && (autoRecognizing || selectionError != null)) {
        if (busy || autoRecognizing) {
            GlassProgressDialog(
                title = "正在识别课表…",
                message = flowState.progress.value,
                modifier = Modifier.testTag("image-recognition-progress"),
                onCancel = { flowState.recognitionJob?.cancel() }
            )
        } else AlertDialog(
            onDismissRequest = { if (!busy) { preparedImage = null; selectionError = null } },
            title = { Text(if (busy || autoRecognizing) "正在识别课表…" else "未能识别课表") },
            text = { Text(selectionError ?: "识别完成后将直接显示导入确认清单") },
            confirmButton = { if (!busy && !autoRecognizing) TextButton(onClick = { autoRecognizing = true }) { Text("重试") } },
            additionalActions = listOf(
                DialogAction("粘贴导入", { preparedImage = null; selectionError = null; showPasteImport = true }, enabled = !busy && !autoRecognizing),
                DialogAction("调整范围", { choosingImage = true }, enabled = !busy && !autoRecognizing),
                DialogAction("换图", { preparedImage = null; selectionError = null; openFile.launch("image/*") }, enabled = !busy && !autoRecognizing)
            )
        )
    }

    } // Retain the import hub below the review page.

    if (busy && preparedImage == null && pendingPreview == null) GlassProgressDialog("正在读取课表…", flowState.progress.value,
        onCancel = { flowState.recognitionJob?.cancel() })

    if (importPageActive) {
    pendingPreview?.let { preview ->
        val session = visualSession
        if (preview !is ImportPreview.Backup) UnifiedImportReview(
            session = session, settings = settings, candidates = reviewCandidates,
            sourceLabel = if (preview is ImportPreview.Pdf) preview.sourceLabel else "ICS 日历",
            warnings = when (preview) { is ImportPreview.Pdf -> preview.result.warnings; is ImportPreview.Ics -> preview.warnings; else -> emptyList() },
            onCandidates = { reviewCandidates = it; candidatesEdited = true; reviewDirty = true },
            onDismiss = { flowState.clearDraft(); if (initialEntry == ImportEntry.INCOMING) onBack?.invoke() },
            onConfirm = {}, saving = busy,
            hasEdits = reviewDirty,
            onReselect = if (preparedImage != null) { { choosingImage = true; selectionError = null } } else null
            , onRequest = { request -> scope.launch {
                if (busy) return@launch
                busy = true
                try {
                    require(request.candidates.size <= ImportPolicy.MAX_OUTPUT_COURSES)
                    val summary = app.database.commitImport(request, settings)
                    if (request.mode == com.coursetable.app.importer.ImportMode.OVERWRITE) {
                        app.timetableScrollResets.onOverwriteCommitted(summary.timetableId)
                    }
                    if (summary.timetableId != settings.timetableId) settingsRepo.setActiveTimetable(summary.timetableId)
                    toast("新增 ${summary.courses} 门课程、${summary.sessions} 个时段；更新 ${summary.updated}、跳过 ${summary.skipped}")
                    flowState.clearDraft(); flowState.completed.value = true
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { toast(e.message ?: "导入失败，草稿已保留") }
                finally { busy = false }
            } }
        ) else {
            val imported = preview.data.timetables
            fun restore(writeTables: suspend () -> List<Long>) {
                scope.launch {
                    if (busy) return@launch
                    busy = true
                    try {
                        val createdIds = writeTables()
                        // The database commit succeeded even if switching the active table fails.
                        pendingPreview = null
                        if (!preview.data.canReview) {
                            toast("已恢复 ${createdIds.size} 个课表，请手动选择要使用的课表")
                        } else try {
                            settingsRepo.setActiveTimetable(createdIds.first())
                            toast("已恢复 ${createdIds.size} 个课表")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            toast("课表已恢复，请手动切换到新课表")
                        }
                        flowState.completed.value = true
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { toast("恢复失败：${e.message}") }
                    finally { busy = false }
                }
            }
            BackupImportReview(
                preview = preview, saving = busy,
                onDismiss = { if (!busy) { pendingPreview = null; if (initialEntry == ImportEntry.INCOMING) onBack?.invoke() } },
                onRestoreAll = {
                    restore {
                        check(preview.data.canRestoreDirectly)
                        timetableRepo.importTimetables(imported.map { it.timetable to it.courses })
                    }
                },
                onConfirm = { drafts ->
                    restore {
                        app.database.withTransaction {
                            require(drafts.size == imported.size)
                            drafts.map { draft ->
                                require(draft.mode == com.coursetable.app.importer.ImportMode.NEW && draft.timetable != null)
                                app.database.commitImport(draft, settings).timetableId
                            }
                        }
                    }
                }
            )
        }
    }

    if (choosingImage) preparedImage?.let { image ->
        ImportImageSelection(
            image = image, selection = imageSelection, onSelection = { imageSelection = it },
            busy = busy, error = selectionError,
            onDismiss = {
                choosingImage = false
                selectionError = null
                if (pendingPreview == null) {
                    preparedImage = null
                    if (initialEntry == ImportEntry.INCOMING) onBack?.invoke()
                }
            },
            onConfirm = {
                if (!busy) scope.launch { recognizePrepared(image) }
            }
        )
    }

    }
}

@Composable
private fun ImportCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    ListItemSurface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(ListItemDefaults.Shape)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ListItemIcon(icon, size = 40.dp)
            Column(
                Modifier
                    .padding(start = ListItemDefaults.IconGap, end = 8.dp)
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            ListItemChevron()
        }
    }
}

@Composable
internal fun ImportPreviewDialog(preview: ImportPreview.Backup, saving: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit, onReview: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, canDismiss = { !saving }) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SheetHeader("确认恢复备份", "包含 ${preview.data.timetables.size} 个课表 · ${preview.data.timetables.sumOf { it.courses.size }} 条记录")
            Text("将新建独立课表，保留原有课表和课程。", style = MaterialTheme.typography.bodyMedium)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                items(preview.data.timetables) { table ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(table.timetable.name, Modifier.weight(1f), maxLines = 2)
                        Text(if (table.courses.isEmpty()) "空课表" else "${table.courses.size} 条记录",
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Button(onClick = onConfirm, enabled = !saving, modifier = Modifier.fillMaxWidth()) {
                Text(if (saving) "正在恢复…" else "恢复全部课表")
            }
            if (preview.data.canReview) {
                TextButton(onClick = onReview, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("逐个校对后恢复") }
            }
        }
    }
}

/** 候选课程 → 编辑用 Course（用于课程编辑对话框） */
internal fun candidateToCourse(c: CandidateCourse, timetableId: Long = 0): Course {
    return Course(
        id = 0,
        timetableId = timetableId,
        name = c.name,
        teacher = c.teacher,
        location = c.location,
        dayOfWeek = c.dayOfWeek.coerceIn(1, 7),
        startSection = c.startSection,
        duration = c.duration,
        startWeek = c.startWeek,
        endWeek = c.endWeek,
        weekType = c.weekType,
        selectedWeeksCsv = c.selectedWeeksCsv,
        color = CourseColorPalette[
            (c.name.hashCode() and Int.MAX_VALUE) % CourseColorPalette.size
        ].toArgbLong()
    )
}

/** 编辑后的 Course → 候选课程（更新校对列表） */
internal fun courseToCandidate(c: Course): CandidateCourse = c.toCandidate()
