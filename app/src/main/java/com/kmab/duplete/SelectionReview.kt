package com.kmab.duplete

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ReviewSelection(private val scope: CoroutineScope, private val save: (SelectionDraft) -> Unit) {
    var groups by mutableStateOf(emptyList<SongGroup>())
        private set
    var draft by mutableStateOf(SelectionDraft())
        private set
    private var reasons by mutableStateOf(emptyMap<String, String>())
    private var proposedForCleanup = emptySet<String>()
    private var tiedPools by mutableStateOf(emptyMap<String, List<AudioFile>>())
    var saveFailed by mutableStateOf(false)
    var applying by mutableStateOf(false)
        private set
    private var calculation: Job? = null

    private fun change(next: SelectionDraft) {
        if (draft !== next) { draft = next; save(next) }
    }

    fun hideGroups() {
        tiedPools = emptyMap()
        calculation?.cancel()
        applying = false
        groups = emptyList()
        reasons = emptyMap()
        proposedForCleanup = emptySet()
    }

    fun updateGroups(current: List<SongGroup>) {
        tiedPools = emptyMap()
        if (current !== groups) calculation?.cancel()
        applying = false
        groups = current
        change(draft.reconcile(current.flatMap { it.files }, current))
        reasons = emptyMap()
        proposedForCleanup = emptySet()
    }

    fun restoreDraft(saved: SelectionDraft) {
        draft = saved
    }

    fun apply(targets: List<SongGroup>, mode: KeeperMode) {
        calculation?.cancel()
        applying = true
        calculation = scope.launch {
            val choices = withContext(Dispatchers.Default) { targets.map {
                ensureActive()
                it to suggestKeepers(it, mode)
            } }
            val nextReasons = reasons.toMutableMap()
            val nextPools = tiedPools.toMutableMap()
            val nextProposed = proposedForCleanup.toMutableSet()
            for ((_, suggestion) in choices) {
                nextProposed.removeAll(suggestion.reasons.keys)
                suggestion.reasons.keys.forEach(nextPools::remove)
                nextReasons.putAll(suggestion.reasons)
                nextPools.putAll(suggestion.tiedPools)
                nextProposed.addAll(suggestion.selected)
            }
            reasons = nextReasons
            tiedPools = nextPools
            proposedForCleanup = nextProposed
            change(draft.applySuggestions(choices))
            applying = false
        }
    }

    fun toggle(file: AudioFile) { change(draft.toggle(file)) }

    fun isTied(file: AudioFile) = file.identity in tiedPools

    fun resolve(file: AudioFile) {
        val pool = tiedPools[file.identity] ?: return
        change(draft.resolveTie(file, pool))
        val ids = pool.mapTo(hashSetOf()) { it.identity }
        tiedPools = tiedPools - ids
        reasons = reasons - ids
    }

    fun clear(targets: List<SongGroup>) {
        calculation?.cancel()
        applying = false
        change(if (targets === groups) SelectionDraft() else targets.fold(draft) { next, group -> next.clear(group) })
        val ids = targets.flatMap { group -> group.files.map { it.identity } }.toSet()
        reasons = reasons - ids
        tiedPools = tiedPools - ids
        proposedForCleanup = proposedForCleanup - ids
    }

    fun reason(file: AudioFile): String? {
        draft.savedReason(file)?.let { return it }
        val evidence = reasons[file.identity] ?: return null
        if (file.identity in proposedForCleanup) return "Kept because another keeper is needed."
        return evidence
    }
}


internal data class SelectionTotals(val marked: Int, val remaining: Int, val bytes: Long, val unknown: Int)

internal class SelectionSizes(groups: List<SongGroup>) {
    private val sizes = buildMap {
        for (group in groups) for (file in group.files) put(file.identity, file.size ?: -1L)
    }

    fun count(selected: Set<String>): SelectionTotals {
        var marked = 0
        var bytes = 0L
        var unknown = 0
        fun add(size: Long) {
            marked++
            if (size < 0) unknown++ else bytes += size
        }
        if (selected.size < sizes.size) {
            for (id in selected) sizes[id]?.let(::add)
        } else {
            for ((id, size) in sizes) if (id in selected) add(size)
        }
        return SelectionTotals(marked, sizes.size - marked, bytes, unknown)
    }
}

@Composable
private fun Figure(value: String, label: String, modifier: Modifier = Modifier, tone: androidx.compose.ui.graphics.Color = colors.text) {
    Column(modifier) {
        Text(value, style = Type.stat, color = tone, maxLines = 1)
        Text(label, style = Type.small, color = colors.muted)
    }
}

/**
 * What is marked, what it frees and what stays, with the two ways of choosing keepers.
 * The filled button is always the next step: choose keepers first, then preview the cleanup.
 */
@Composable
internal fun ChoicePanel(groups: List<SongGroup>, selection: ReviewSelection, cleanup: () -> Unit,
                         modifier: Modifier = Modifier, explain: Boolean = false, review: (() -> Unit)? = null) {
    val sizes = remember(groups) { SelectionSizes(groups) }
    val selected = selection.draft.selected
    val totals = remember(sizes, selected) { sizes.count(selected) }
    Column(modifier.fillMaxWidth().animateContentSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Figure("%,d".format(totals.marked), "marked", Modifier.weight(1f), if (totals.marked > 0) colors.remove else colors.text)
            Figure(if (totals.marked == 0) "0" else if (totals.unknown == totals.marked) "?" else fileSize(totals.bytes),
                if (totals.unknown in 1 until totals.marked) "freed, ${totals.unknown} unknown" else "freed", Modifier.weight(1.3f))
            Figure("%,d".format(totals.remaining), "stay", Modifier.weight(1f), colors.keep)
        }
        if (selection.applying) LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = colors.accent, trackColor = colors.line)
        if (selection.saveFailed) Notice("Android couldn’t save these choices for the next launch.", icon = R.drawable.ic_alert, tone = colors.open)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (totals.marked > 0) {
                PrimaryButton("preview cleanup", cleanup, icon = R.drawable.ic_trash)
                SecondaryButton("keep best per take", { selection.apply(groups, KeeperMode.PER_TAKE) })
            } else PrimaryButton("keep best per take", { selection.apply(groups, KeeperMode.PER_TAKE) })
            SecondaryButton("keep one per song", { selection.apply(groups, KeeperMode.PER_SONG) })
        }
        if (explain) Text("Best per take keeps the strongest copy of each recording and leaves live takes, covers and remasters alone. " +
            "One per song keeps a single file for the whole group.", style = Type.small, color = colors.muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (review != null) QuietButton("review choices", review)
            if (totals.marked > 0 || selection.draft.overrides.isNotEmpty()) QuietButton("reset selection", { selection.clear(groups) }, muted = true)
        }
    }
}

/** One file's fate, the reason behind it, and the tie-break when the evidence can't decide. */
@Composable
internal fun FileChoice(file: AudioFile, selection: ReviewSelection, modifier: Modifier = Modifier) {
    val marked = file.identity in selection.draft.selected
    val tied = selection.isTied(file)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
            itemVerticalAlignment = Alignment.CenterVertically) {
            KeepSwitch(marked, { selection.toggle(file) })
            if (tied) SecondaryButton("keep this one", { selection.resolve(file) })
        }
        if (tied) VerdictTag(Verdict.Choose)
        selection.reason(file)?.let { Evidence(it, style = Type.small, color = colors.muted) }
    }
}

@Composable
internal fun ChoicesPage(selection: ReviewSelection, cleanup: () -> Unit, back: () -> Unit) {
    var showMarked by rememberSaveable { mutableStateOf(true) }
    val files = remember(selection.groups) { selection.groups.flatMap { it.files } }
    val selected = selection.draft.selected
    val shown = remember(files, selected, showMarked) { files.filter { (it.identity in selected) == showMarked } }
    Page("review choices", back) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Choice(showMarked, "marked (${selected.size})") { showMarked = true }
            Choice(!showMarked, "keeping (${files.size - selected.size})") { showMarked = false }
        }
        if (shown.isEmpty()) Notice(if (showMarked) "Nothing is marked for cleanup yet. Choose keepers from the library or inside a group."
            else "Every grouped file is marked for cleanup.")
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = Space.lead, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(Space.item)) {
            items(shown, key = { it.identity }) { file ->
                Panel(Modifier.fillMaxWidth().animateItem()) { Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(file.filename, style = Type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Text(file.location(), style = Type.small, color = colors.muted)
                    Measurements(file.measurements())
                    FileChoice(file, selection, Modifier.padding(top = 10.dp))
                } }
            }
        }
        if (selected.isNotEmpty()) PrimaryButton("preview cleanup", cleanup, Modifier.fillMaxWidth().padding(vertical = 12.dp), icon = R.drawable.ic_trash)
    }
}
