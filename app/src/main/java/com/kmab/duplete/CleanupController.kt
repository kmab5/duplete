package com.kmab.duplete

import android.app.PendingIntent
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal enum class CleanupStage { Idle, Checking, Preview, ConfirmPermanent, Working, Report }

internal fun cleanupItems(groups: List<SongGroup>, draft: SelectionDraft): List<CleanupItem> = buildList {
    for (group in groups) {
        val (targets, kept) = group.files.partition { it.identity in draft.selected }
        targets.forEach { file ->
            val required = draft.requiredKeeper(file.identity)
            add(CleanupItem(file, if (required != null) listOf(required) else kept))
        }
    }
}

internal class CleanupController(
    private val backend: CleanupBackend,
    private val scope: CoroutineScope,
    private val refresh: (List<CleanupOutcome>) -> Unit,
) {
    var stage by mutableStateOf(CleanupStage.Idle)
        private set
    var checks by mutableStateOf(emptyList<CleanupCheck>())
        private set
    var keepers by mutableStateOf(emptyList<AudioFile>())
        private set
    var outcomes by mutableStateOf(emptyList<CleanupOutcome>())
        private set
    var message by mutableStateOf("")
        private set
    private var pending: TrashBatch? = null
    val available: List<CleanupCheck>
        get() {
            val attempted = outcomes.mapTo(hashSetOf()) { it.item.file.identity }
            return checks.filter { it.item.file.identity !in attempted }
        }

    fun open(groups: List<SongGroup>, draft: SelectionDraft) {
        if (stage != CleanupStage.Idle) return
        val items = cleanupItems(groups, draft)
        if (items.isEmpty()) return
        keepers = groups.filter { group -> group.files.any { it.identity in draft.selected } }
            .flatMap { group -> group.files.filterNot { it.identity in draft.selected } }
        checks = emptyList()
        outcomes = emptyList()
        stage = CleanupStage.Checking
        runOperation(items) {
            checks = backend.preview(items)
            stage = CleanupStage.Preview
        }
    }

    fun dismiss() {
        if (stage == CleanupStage.Checking || stage == CleanupStage.Working) return
        if (stage == CleanupStage.ConfirmPermanent) { stage = CleanupStage.Preview; return }
        stage = CleanupStage.Idle
        checks = emptyList()
        outcomes = emptyList()
        message = ""
        keepers = emptyList()
    }

    fun remaining() {
        if (stage == CleanupStage.Report) stage = CleanupStage.Preview
    }

    fun requestPermanent() {
        if (stage == CleanupStage.Preview && available.any { it.route == CleanupRoute.Permanent })
            stage = CleanupStage.ConfirmPermanent
    }

    fun deletePermanent() {
        if (stage != CleanupStage.ConfirmPermanent) return
        val items = available.filter { it.route == CleanupRoute.Permanent }.map { it.item }
        stage = CleanupStage.Working
        runOperation(items) { finish(backend.deleteConfirmed(items)) }
    }

    fun trash(launch: (PendingIntent) -> Unit) {
        if (stage != CleanupStage.Preview) return
        val items = available.filter { it.route == CleanupRoute.Trash }.take(200).map { it.item }
        if (items.isEmpty()) return
        stage = CleanupStage.Working
        runOperation(items) {
            val batch = backend.prepareTrash(items)
            val prompt = batch.request
            if (prompt == null) finish(batch.outcomes)
            else {
                pending = batch
                try { launch(prompt) } catch (e: Exception) { pending = null; throw e }
            }
        }
    }

    fun trashResult(approved: Boolean) {
        val batch = pending ?: return
        pending = null
        runOperation(batch.items) { finish(backend.finishTrash(batch, approved)) }
    }

    private fun runOperation(items: List<CleanupItem>, work: suspend () -> Unit) {
        scope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                message = "Android couldn’t finish the request. Check the file locations before retrying."
                finish(items.map { CleanupOutcome(it, CleanupStatus.Unverified, message) })
            }
        }
    }

    private fun finish(result: List<CleanupOutcome>) {
        val skipped = checks.filter { it.route == CleanupRoute.Skip }.map {
            CleanupOutcome(it.item, CleanupStatus.Skipped, it.detail)
        }
        outcomes = (outcomes + result + skipped).distinctBy { it.item.file.identity }
        stage = CleanupStage.Report
        refresh(result)
    }
}
