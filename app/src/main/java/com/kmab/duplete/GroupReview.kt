package com.kmab.duplete

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
internal fun GroupRow(group: SongGroup, open: () -> Unit) {
    ListItem(
        headlineContent = { Text(group.title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(group.files.mapNotNull { it.name.artist }.distinct().take(3).joinToString(" · ")
            .ifBlank { group.reasons.values.first() }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        trailingContent = { Text("${group.files.size} versions", color = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable(onClickLabel = "Review versions", onClick = open),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
    )
    HorizontalDivider()
}

@Composable
internal fun GroupReview(group: SongGroup, player: ReviewPlayer, selection: ReviewSelection, cleanup: () -> Unit, inspect: (AudioFile) -> Unit, separate: (String) -> Unit,
                         edit: () -> Unit, dismiss: () -> Unit) {
    var comparing by rememberSaveable { mutableStateOf(false) }
    val versionsList = rememberLazyListState()
    val back = { if (comparing) comparing = false else dismiss() }
    ReviewPage(back) {
        ReviewHeader(if (comparing) "Compare versions" else group.title, back) {
            if (comparing) TextButton(onClick = dismiss) { Text("Done") }
        }
        Crossfade(comparing, label = "Group comparison") { compare ->
            if (compare) Column { VersionComparison(group, player, selection) } else {
                val playback = rememberListPlayback(player, group.files)
                LazyColumn(state = versionsList, contentPadding = PaddingValues(vertical = 12.dp)) {
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button({ comparing = true }) { Text("Compare versions") }
                            TextButton(onClick = edit) { Text("Edit group") }
                        }
                        GroupSelectionPanel(group, selection)
                        if (group.files.any { it.identity in selection.draft.selected }) {
                            OutlinedButton(cleanup) { Text("Preview cleanup for this group") }
                        }
                        ReviewSectionTitle("${group.files.size} versions")
                    }
                    items(group.files, key = { it.identity }) { file ->
                        Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 4.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ListPlayButton(playback, file)
                                Text(file.filename, style = MaterialTheme.typography.titleMedium)
                            }
                            ListPlaybackError(playback, file)
                            val credit = listOfNotNull(file.name.artist, file.name.version).joinToString(" · ")
                            if (credit.isNotBlank()) Text(credit, style = MaterialTheme.typography.bodyMedium)
                            val encoding = remember(file) {
                                listOfNotNull(file.tags["Codec"] ?: file.tags["Media type"],
                                    file.tags["Bitrate (bps)"]?.toLongOrNull()?.let { "${it / 1000} kb/s" },
                                    file.tags["Sample rate (Hz)"]?.let { "$it Hz" },
                                    file.size?.let { "%,d bytes".format(it) }).joinToString(" · ")
                            }
                            if (encoding.isNotBlank()) Text(encoding, style = MaterialTheme.typography.bodySmall)
                            Text(listOfNotNull(file.folder.takeIf { it.isNotBlank() }, file.source).joinToString(" · "),
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(10.dp))
                            Text("Why it matched", style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(group.reasons.getValue(file.identity), style = MaterialTheme.typography.bodyMedium)
                            FileSelectionRow(file, selection)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton({ inspect(file) }) { Text("File details") }
                                TextButton({ separate(file.identity) }, colors = ButtonDefaults.textButtonColors(
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant)) { Text("Separate file") }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionComparison(group: SongGroup, player: ReviewPlayer, selection: ReviewSelection) {
    var firstId by rememberSaveable { mutableStateOf(group.files[0].identity) }
    var secondId by rememberSaveable { mutableStateOf(group.files[1].identity) }
    var differences by rememberSaveable { mutableStateOf(false) }
    val first = group.files.find { it.identity == firstId } ?: group.files.first()
    val second = group.files.find { it.identity == secondId && it != first } ?: group.files.first { it != first }
    BindListeningFiles(player, first, second)
    val a = remember(first) { first.comparisonFields() }
    val b = remember(second) { second.comparisonFields() }
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { VersionPicker("A", first, group.files, second.identity) { firstId = it } }
        Box(Modifier.weight(1f)) { VersionPicker("B", second, group.files, first.identity) { secondId = it } }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Surface(shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    ReviewSectionTitle("Why these versions match")
                    Spacer(Modifier.height(4.dp))
                    Text(remember(first, second, group.manual) { pairEvidence(first, second, group.manual) },
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        item { FilterChip(differences, { differences = !differences }, { Text("Differences only") }) }
        item("listening") { ListeningControls(player, first, second) }
        item("choices") {
            ReviewSectionTitle("Cleanup selection")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) { Text("Version A"); FileSelectionRow(first, selection) }
                Column(Modifier.weight(1f)) { Text("Version B"); FileSelectionRow(second, selection) }
            }
        }
        val fields = (a.keys + b.keys).filter { !differences || a[it] != b[it] }
        if (fields.isEmpty()) item { Text("All displayed fields match.") }
        items(fields, key = { it }) { field ->
            Text(field, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(a[field] ?: "Unknown", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                Text(b[field] ?: "Unknown", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun VersionPicker(label: String, current: AudioFile, files: List<AudioFile>, other: String, select: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(onClick = { expanded = true }, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Version $label", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary)
                Icon(painterResource(R.drawable.ic_next), null, Modifier.size(16.dp))
            }
            Text(current.filename, style = MaterialTheme.typography.bodySmall, minLines = 2, maxLines = 2,
                overflow = TextOverflow.Ellipsis)
        }
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, title = { Text("Choose version $label") }, text = {
        LazyColumn { items(files.filter { it.identity != other }, key = { it.identity }) { file ->
            ListItem(headlineContent = { Text(file.filename) }, supportingContent = { Text(file.folder) },
                leadingContent = { RadioButton(file.identity == current.identity, onClick = null) },
                modifier = Modifier.selectable(file.identity == current.identity, role = Role.RadioButton) {
                    select(file.identity)
                    expanded = false
                })
        } }
    }, confirmButton = { TextButton({ expanded = false }) { Text("Cancel") } })
}

@Composable
internal fun GroupEditor(files: List<AudioFile>, initial: Set<String>, save: (Set<String>, Set<String>) -> Unit, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(ArrayList(initial)) }
    val selected = remember(picked) { picked.toSet() }
    val shown = remember(files, initial, query) {
        val term = query.trim()
        if (term.isEmpty()) files.sortedByDescending { it.identity in initial } else files.filter {
            listOf(it.title, it.filename, it.name.artist.orEmpty(), it.folder).any { value -> value.contains(term, true) }
        }
    }
    ReviewPage(dismiss) {
        ReviewHeader("Edit versions", dismiss, "Cancel group edits") {
            Button(onClick = { save(selected, initial - selected) }, enabled = selected.size >= 2) { Text("Save group") }
        }
        LazyColumn(contentPadding = PaddingValues(vertical = 12.dp)) {
            item(key = "editor-search") {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Find a file or artist") },
                    leadingIcon = { ActionIcon(R.drawable.ic_search) }, singleLine = true)
                Spacer(Modifier.height(12.dp))
                ReviewSectionTitle("${selected.size} selected")
            }
            if (shown.isEmpty()) item { Text("No matching files", Modifier.padding(vertical = 16.dp)) }
            items(shown, key = { it.identity }) { file ->
                val checked = file.identity in selected
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Checkbox) {
                    picked = ArrayList(if (checked) selected - file.identity else selected + file.identity)
                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, null)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(file.title, style = MaterialTheme.typography.bodyLarge)
                        Text(file.folder + file.filename, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
