package com.kmab.duplete

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun FileEvidence(file: AudioFile, edit: () -> Unit, reset: (() -> Unit)?, dismiss: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text(file.title) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val values = buildMap {
                put("Title identified from", file.name.origin)
                file.name.artist?.let { put("Recognized artist", it) }
                file.name.version?.let { put("Version", it) }
                put("Filename", file.filename)
                if (file.folder.isNotBlank()) put("Folder", file.folder)
                put("Scan source", file.source)
                file.size?.let { put("File size", "%,d bytes".format(it)) }
                file.tagTitle?.let { put("Original title", it) }
                file.artist?.let { put("Original artist", it) }
                putAll(file.tags.filterKeys { it != "Title" && it != "Artist" })
            }
            values.forEach { (label, value) ->
                Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (reset != null) TextButton(onClick = reset) { Text("Restore automatic grouping") }
        }
    }, confirmButton = { Button(onClick = dismiss) { Text("Done") } },
        dismissButton = { TextButton(onClick = edit) { Text("Group together") } })
}
