package com.kmab.duplete

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun GroupRow(group: SongGroup, open: () -> Unit) {
    ListItem(
        headlineContent = { Text(group.title) },
        supportingContent = { Text(group.files.mapNotNull { it.name.artist }.distinct().take(3).joinToString(" · ")
            .ifBlank { group.reasons.values.first() }) },
        trailingContent = { Text("${group.files.size} versions", color = MaterialTheme.colorScheme.primary) },
        modifier = Modifier.clickable(onClickLabel = "Review versions", onClick = open),
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.background),
    )
    HorizontalDivider()
}

@Composable
internal fun GroupReview(group: SongGroup, inspect: (AudioFile) -> Unit, separate: (String) -> Unit,
                         edit: () -> Unit, dismiss: () -> Unit) {
    var comparing by rememberSaveable { mutableStateOf(false) }
    val versionsList = androidx.compose.foundation.lazy.rememberLazyListState()
    ReviewPage({ if (comparing) comparing = false else dismiss() }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (comparing) comparing = false else dismiss() }) { ActionIcon(R.drawable.ic_prev, "Back") }
            Text(if (comparing) "Compare versions" else group.title, Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            TextButton(onClick = dismiss) { Text("Done") }
        }
        HorizontalDivider()
        androidx.compose.animation.Crossfade(comparing, label = "Group comparison") { compare ->
            if (compare) Column { VersionComparison(group) } else Column {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Button({ comparing = true }) { Text("Compare versions") }
                    OutlinedButton(onClick = edit) { Text("Edit group") }
                }
                LazyColumn(state = versionsList, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item { Text("${group.files.size} versions", style = MaterialTheme.typography.labelLarge) }
                    items(group.files, key = { it.identity }) { file ->
                        Surface(shape = MaterialTheme.shapes.medium) {
                            Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(file.filename, style = MaterialTheme.typography.titleMedium)
                                Text(listOfNotNull(file.name.artist, file.name.version).joinToString(" · ").ifBlank { file.title })
                                Text("Why it matched", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                                Text(group.reasons.getValue(file.identity))
                                Text(listOfNotNull(file.folder.takeIf { it.isNotBlank() }, file.source).joinToString(" · "),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton({ inspect(file) }) { Text("File details") }
                                    TextButton({ separate(file.identity) }) { Text("Separate file") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionComparison(group: SongGroup) {
    var firstId by rememberSaveable { mutableStateOf(group.files[0].identity) }
    var secondId by rememberSaveable { mutableStateOf(group.files[1].identity) }
    var differences by rememberSaveable { mutableStateOf(false) }
    val first = group.files.find { it.identity == firstId } ?: group.files.first()
    val second = group.files.find { it.identity == secondId && it != first } ?: group.files.first { it != first }
    val a = remember(first) { first.comparisonFields() }
    val b = remember(second) { second.comparisonFields() }
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { VersionPicker("A", first, group.files, second.identity) { firstId = it } }
        Box(Modifier.weight(1f)) { VersionPicker("B", second, group.files, first.identity) { secondId = it } }
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
        item {
            Surface(shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("Why these versions match", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Text(remember(first, second, group.manual) { pairEvidence(first, second, group.manual) })
                }
            }
        }
        item { FilterChip(differences, { differences = !differences }, { Text("Differences only") }) }
        val fields = (a.keys + b.keys).filter { !differences || a[it] != b[it] }
        if (fields.isEmpty()) item { Text("All displayed fields match.") }
        items(fields) { field ->
            Text(field, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(a[field] ?: "Unknown", Modifier.weight(1f))
                Text(b[field] ?: "Unknown", Modifier.weight(1f))
            }
            HorizontalDivider()
        }
    }
}

@Composable
private fun VersionPicker(label: String, current: AudioFile, files: List<AudioFile>, other: String, select: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
        Text("$label · ${current.filename}", maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, title = { Text("Choose version $label") }, text = {
        LazyColumn { items(files.filter { it.identity != other }, key = { it.identity }) { file ->
            ListItem(headlineContent = { Text(file.filename) }, supportingContent = { Text(file.folder) },
                modifier = Modifier.clickable { select(file.identity); expanded = false })
        } }
    }, confirmButton = { TextButton({ expanded = false }) { Text("Cancel") } })
}

@Composable
internal fun GroupEditor(files: List<AudioFile>, initial: Set<String>, save: (Set<String>, Set<String>) -> Unit, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(ArrayList(initial)) }
    val selected = remember(picked) { picked.toSet() }
    val shown = remember(files, query) {
        val term = query.trim()
        if (term.isEmpty()) files.sortedByDescending { it.identity in initial } else files.filter {
            listOf(it.title, it.filename, it.name.artist.orEmpty(), it.folder).any { value -> value.contains(term, true) }
        }
    }
    ReviewPage(dismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = dismiss) { ActionIcon(R.drawable.ic_prev, "Cancel group edits") }
            Text("Edit versions", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            Button(onClick = { save(selected, initial - selected) }, enabled = selected.size >= 2) { Text("Save group") }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Find a file or artist") },
            leadingIcon = { ActionIcon(R.drawable.ic_search) }, singleLine = true)
        Text("${selected.size} selected", Modifier.padding(vertical = 8.dp))
        LazyColumn {
            items(shown, key = { it.identity }) { file ->
                val checked = file.identity in selected
                Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) {
                    picked = ArrayList(if (checked) selected - file.identity else selected + file.identity)
                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked, null)
                    Spacer(Modifier.width(8.dp))
                    Column {
                        Text(file.title)
                        Text(file.folder + file.filename, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
