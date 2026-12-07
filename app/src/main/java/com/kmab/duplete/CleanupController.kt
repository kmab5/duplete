package com.kmab.duplete

import android.app.PendingIntent
import androidx.compose.runtime.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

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
    private val journal: CleanupJournal? = null,
    private val verifyInterruptedTrash: suspend (CleanupRecord) -> CleanupOutcome = {
        CleanupOutcome(it.item, CleanupStatus.Unverified, "Interrupted before verification.")
    },
    private val refresh: suspend (List<CleanupOutcome>) -> Unit,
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
    /** Songs that would lose every version, because each file in the group is marked. */
    var emptied by mutableStateOf(emptyList<String>())
        private set
    private var pending: TrashBatch? = null
    private var operation: Job? = null
    private var recoveryStarted = false
    private var recovering = false

    fun recover() {
        val store = journal ?: return
        if (recoveryStarted) return
        recoveryStarted = true
        recovering = true
        scope.launch {
            try {
                val entries = withContext(Dispatchers.IO) { store.load() }
                if (entries.isEmpty()) return@launch
                stage = CleanupStage.Working
                val result = entries.map { row ->
                    when {
                        row.status != null -> CleanupOutcome(row.item, row.status, row.detail)
                        row.mediaUri != null -> verifyInterruptedTrash(row)
                        else -> CleanupOutcome(row.item, CleanupStatus.Unverified,
                            "Deletion was interrupted. Check the provider before making a new selection.")
                    }
                }
                finish(result)
            } catch (_: IOException) {
                message = "The previous cleanup report could not be read. Check the original locations."
                stage = CleanupStage.Report
            } finally { recovering = false }
        }
    }

    private suspend fun checkpoint(pending: List<CleanupRecord>) {
        val store = journal ?: return
        val rows = outcomes.map { CleanupRecord(it.item, status = it.status, detail = it.detail) } + pending
        withContext(Dispatchers.IO) { store.save(rows) }
    }
    val available: List<CleanupCheck>
        get() {
            val attempted = outcomes.mapTo(hashSetOf()) { it.item.file.identity }
            return checks.filter { it.item.file.identity !in attempted }
        }

    fun open(groups: List<SongGroup>, draft: SelectionDraft) {
        if (stage != CleanupStage.Idle || recovering) return
        val items = cleanupItems(groups, draft)
        if (items.isEmpty()) return
        keepers = groups.filter { group -> group.files.any { it.identity in draft.selected } }
            .flatMap { group -> group.files.filterNot { it.identity in draft.selected } }
        emptied = groups.filter { group -> group.files.all { it.identity in draft.selected } }.map { it.title }
        checks = emptyList()
        outcomes = emptyList()
        message = ""
        stage = CleanupStage.Checking
        operation = scope.launch {
            try {
                checks = backend.preview(items)
                stage = CleanupStage.Preview
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                // Nothing was attempted, so there is no outcome to record or journal.
                message = "Android couldn’t check these files. Nothing was changed. Rescan the library and try again."
                stage = CleanupStage.Report
            }
        }
    }

    fun dismiss() {
        if (stage == CleanupStage.Working) return
        if (stage == CleanupStage.Checking) {
            operation?.cancel()
            reset()
            return
        }
        if (stage == CleanupStage.ConfirmPermanent) { stage = CleanupStage.Preview; return }
        if (journal != null && (outcomes.isNotEmpty() || stage == CleanupStage.Report)) {
            stage = CleanupStage.Working
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { journal?.clear() }
                    reset()
                } catch (_: IOException) {
                    message = "Android couldn’t dismiss the saved report. Try again."
                    stage = CleanupStage.Report
                }
            }
        } else reset()
    }

    private fun reset() {
        stage = CleanupStage.Idle
        checks = emptyList()
        outcomes = emptyList()
        message = ""
        keepers = emptyList()
        emptied = emptyList()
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
        runOperation(items) {
            checkpoint(items.map { CleanupRecord(it) })
            finish(backend.deleteConfirmed(items))
        }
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
                checkpoint(batch.items.map { CleanupRecord(it, batch.mediaUris[it.file.identity], batch.generations[it.file.identity]) } +
                    batch.outcomes.map { CleanupRecord(it.item, status = it.status, detail = it.detail) })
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
        operation = scope.launch {
            try { work() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                message = "Android couldn’t finish the request. Check the file locations before retrying."
                finish(items.map { CleanupOutcome(it, CleanupStatus.Unverified, message) })
            }
        }
    }

    private suspend fun finish(result: List<CleanupOutcome>) {
        val skipped = checks.filter { it.route == CleanupRoute.Skip }.map {
            CleanupOutcome(it.item, CleanupStatus.Skipped, it.detail)
        }
        outcomes = (outcomes + result + skipped).distinctBy { it.item.file.identity }
        try { checkpoint(emptyList()) } catch (_: IOException) {
            message = "Android couldn’t save this report for the next launch."
        }
        try { refresh(result) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) {
            message = "Cleanup results are available. Scan the library again to refresh its contents."
        }
        stage = CleanupStage.Report
    }
}
