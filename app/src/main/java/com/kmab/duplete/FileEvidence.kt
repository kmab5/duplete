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
    androidx.compose.ui.window.Dialog(onDismissRequest = dismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.safeDrawingPadding().fillMaxSize().padding(horizontal = 16.dp)) {
            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                IconButton(onClick = dismiss) { ActionIcon(R.drawable.ic_prev, "Back") }
                Text("File details", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = dismiss) { Text("Done") }
            }
            HorizontalDivider()
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(file.title, style = MaterialTheme.typography.headlineMedium)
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
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(label, Modifier.weight(.8f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(value, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
            }
            if (reset != null) TextButton(onClick = reset) { Text("Restore automatic grouping") }
        }
            Button(onClick = edit, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                ActionIcon(R.drawable.ic_groups); Spacer(Modifier.width(8.dp)); Text("Group together")
            }
        }
        }
    }
}
