package com.kmab.duplete

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun FileEvidence(file: AudioFile, player: ReviewPlayer, selection: ReviewSelection, edit: () -> Unit, reset: (() -> Unit)?, dismiss: () -> Unit) {
    BindListeningFiles(player, file)
    val identity = remember(file) {
        buildMap {
            put("Title identified from", file.name.origin)
            file.name.artist?.let { put("Recognized artist", it) }
            file.name.version?.let { put("Version", it) }
        }
    }
    val location = remember(file) {
        buildMap {
            put("Filename", file.filename)
            if (file.folder.isNotBlank()) put("Folder", file.folder)
            put("Scan source", file.source)
            file.size?.let { put("File size", "%,d bytes".format(it)) }
        }
    }
    val tags = remember(file) {
        buildMap {
            file.tagTitle?.let { put("Original title", it) }
            file.artist?.let { put("Original artist", it) }
            putAll(file.tags.filterKeys { it != "Title" && it != "Artist" })
        }
    }
    ReviewPage(dismiss) {
        ReviewHeader("File details", dismiss) {
            TextButton(edit) { Text("Group together") }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(file.title, style = MaterialTheme.typography.headlineSmall)
            ListeningControls(player, file)
            if (selection.groups.any { group -> group.files.any { it.identity == file.identity } }) FileSelectionRow(file, selection)
            EvidenceSection("Identification", identity)
            EvidenceSection("File information", location)
            if (tags.isNotEmpty()) EvidenceSection("Embedded metadata", tags)
            if (reset != null) OutlinedButton(onClick = reset) { Text("Restore automatic grouping") }
        }
    }
}

@Composable
private fun EvidenceSection(title: String, fields: Map<String, String>) {
    Column {
        ReviewSectionTitle(title)
        Spacer(Modifier.height(4.dp))
        fields.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(label, Modifier.weight(.85f), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, Modifier.weight(1.4f), style = MaterialTheme.typography.bodyMedium)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}
