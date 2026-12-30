package com.coursetable.app.ui

import androidx.compose.runtime.*
import com.coursetable.app.importer.*
import com.coursetable.app.data.AppSettings

/** Owned by the retained import preview. Large drafts never enter the saved-state Bundle. */
internal class BackupReviewState(startInReview: Boolean) {
    var reviewing by mutableStateOf(startInReview)
    var requests by mutableStateOf(emptyList<ImportRequest>())
    var edited by mutableStateOf<List<CandidateCourse>?>(null)
}

@Composable
internal fun BackupImportReview(
    preview: ImportPreview.Backup,
    saving: Boolean,
    onDismiss: () -> Unit,
    onRestoreAll: () -> Unit,
    onConfirm: (List<ImportRequest>) -> Unit
) {
    val state = preview.review
    if (!state.reviewing) {
        ImportPreviewDialog(preview, saving, onDismiss, onRestoreAll) { state.reviewing = true }
        return
    }
    val index = state.requests.size
    val candidates = state.edited ?: remember(preview, index) {
        preview.imports[index].candidates.mapIndexed { row, candidate ->
            candidate.copy(draftId = "backup-$index-$row")
        }
    }
    val table = preview.data.timetables[index].timetable
    key(index) {
        UnifiedImportReview(
            session = null,
            settings = AppSettings(semesterStart = table.semesterStart(), totalWeeks = table.totalWeeks, periods = table.periods()),
            candidates = candidates,
            sourceLabel = "备份 ${index + 1}/${preview.data.timetables.size} · ${table.name}",
            warnings = preview.data.warnings,
            onCandidates = { state.edited = it },
            onDismiss = onDismiss, onConfirm = {}, saving = saving, onReselect = null,
            hasEdits = state.edited != null || index > 0,
            initialMode = ImportMode.NEW, initialTimetable = table, fixedNew = true,
            onRequest = { request ->
                val next = state.requests + request.copy(reviewedExisting = emptyList())
                if (index == preview.data.timetables.lastIndex) onConfirm(next) else {
                    state.requests = next
                    state.edited = null
                }
            }
        )
    }
}
