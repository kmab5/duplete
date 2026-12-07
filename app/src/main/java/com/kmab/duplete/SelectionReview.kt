package com.kmab.duplete

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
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

@Composable
internal fun BatchSelectionPanel(selection: ReviewSelection, cleanup: () -> Unit) {
    if (selection.groups.isEmpty()) return
    var reviewing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    Column {
        SelectionPanel("Selection across all groups", selection.groups, selection)
        if (selection.draft.selected.isNotEmpty()) Button(onClick = cleanup) { Text("Preview cleanup") }
        TextButton({ reviewing = true }) { Text("Review choices") }
    }
    if (reviewing) ReviewChoices(selection, { reviewing = false; cleanup() }) { reviewing = false }
}

@Composable
private fun ReviewChoices(selection: ReviewSelection, cleanup: () -> Unit, dismiss: () -> Unit) {
    var showMarked by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }
    val files = remember(selection.groups) { selection.groups.flatMap { it.files } }
    val selected = selection.draft.selected
    val shown = remember(files, selected, showMarked) { files.filter { (it.identity in selected) == showMarked } }
    ReviewPage(dismiss) {
        ReviewHeader("Review choices", dismiss) {
            if (selected.isNotEmpty()) TextButton(cleanup) { Text("Preview cleanup") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(showMarked, { showMarked = true }, { Text("Marked (${selected.size})") })
            FilterChip(!showMarked, { showMarked = false }, { Text("Keeping (${files.size - selected.size})") })
        }
        if (shown.isEmpty()) Text(if (showMarked) "No files marked for cleanup." else "No grouped files remain.")
        LazyColumn {
            items(shown, key = { it.identity }) { file ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    Text(file.filename, style = MaterialTheme.typography.titleMedium)
                    Text(file.folder.ifBlank { file.source }, style = MaterialTheme.typography.bodySmall)
                    FileSelectionRow(file, selection)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
internal fun GroupSelectionPanel(group: SongGroup, selection: ReviewSelection) {
    SelectionPanel("Selection in this group", remember(group) { listOf(group) }, selection)
}

@Composable
private fun SelectionPanel(title: String, groups: List<SongGroup>, selection: ReviewSelection) {
    val sizes = remember(groups) { SelectionSizes(groups) }
    val selected = selection.draft.selected
    val summary = remember(sizes, selected) {
        val (marked, remaining, bytes, unknown) = sizes.count(selected)
        buildString {
            append("$marked marked for cleanup · $remaining remain")
            if (marked > 0) {
                append("\n")
                if (unknown < marked) append("%,d bytes".format(bytes))
                if (unknown in 1 until marked) append(" + ")
                if (unknown > 0) append("$unknown with unknown size")
            }
        }
    }
    Column(Modifier.fillMaxWidth().animateContentSize().padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        ReviewSectionTitle(title)
        Text(summary, style = MaterialTheme.typography.bodyMedium)
        if (selection.applying) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        if (selection.saveFailed) Text("Android couldn’t save these choices for the next launch.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ selection.apply(groups, KeeperMode.PER_TAKE) }) { Text("Keep best per take") }
            OutlinedButton({ selection.apply(groups, KeeperMode.PER_SONG) }) { Text("Keep one per song") }
            TextButton({ selection.clear(groups) }) { Text("Reset selection") }
        }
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
internal fun FileSelectionRow(file: AudioFile, selection: ReviewSelection) {
    val marked = file.identity in selection.draft.selected
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(marked, role = Role.Checkbox) { selection.toggle(file) },
        verticalAlignment = Alignment.CenterVertically) {
        Checkbox(marked, onCheckedChange = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(if (marked) "Marked for cleanup" else "Keep file", style = MaterialTheme.typography.labelLarge)
            selection.reason(file)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (selection.isTied(file)) TextButton({ selection.resolve(file) }) { Text("Use as keeper for this tie") }
}
