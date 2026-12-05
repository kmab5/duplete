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
    AlertDialog(onDismissRequest = dismiss, title = { Text(group.title) }, text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(group.files, key = { it.identity }) { file ->
                Column(Modifier.fillMaxWidth().clickable(onClickLabel = "View metadata") { inspect(file) }.padding(vertical = 8.dp)) {
                    Text(file.name.version ?: file.title, style = MaterialTheme.typography.titleMedium)
                    file.name.artist?.let { Text(it) }
                    Text(file.folder + file.filename, style = MaterialTheme.typography.bodySmall)
                    Text(group.reasons.getValue(file.identity), color = MaterialTheme.colorScheme.primary)
                }
                TextButton(onClick = { separate(file.identity) }) { Text("Separate this file") }
                HorizontalDivider()
            }
        }
    }, confirmButton = { Button(onClick = dismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = edit) { Text("Edit group") } })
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
    AlertDialog(onDismissRequest = dismiss, title = { Text("Group together") }, text = {
        Column {
            OutlinedTextField(query, { query = it }, label = { Text("Find a file or artist") }, singleLine = true)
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
    }, confirmButton = { Button(onClick = { save(selected, initial - selected) }, enabled = selected.size >= 2) { Text("Save group") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
