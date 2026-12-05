package com.kmab.duplete

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun ActionIcon(drawable: Int, description: String? = null) {
    Icon(painterResource(drawable), description, Modifier.size(20.dp))
}

@Composable
internal fun SettingsDialog(settings: LibrarySettings, change: (LibrarySettings) -> Unit, dismiss: () -> Unit) {
    ReviewPage(dismiss) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionIcon(R.drawable.ic_settings)
            Text("Library settings", Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = dismiss) { Text("Done") }
        }
        HorizontalDivider()
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Scanning", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            Option("Include device audio", settings.deviceAudio) { change(settings.copy(deviceAudio = it)) }
            Option("Include subfolders of selected folders", settings.nestedFolders) { change(settings.copy(nestedFolders = it)) }
            Option("Scan when sources change", settings.autoScan) { change(settings.copy(autoScan = it)) }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text("Sort by", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                LibraryOrder.entries.forEach { order ->
                    FilterChip(settings.order == order, { change(settings.copy(order = order)) }, { Text(order.label) })
                }
            }
            Option("Descending order", settings.descending) { change(settings.copy(descending = it)) }
            HorizontalDivider(Modifier.padding(vertical = 10.dp))
            Text("File list", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium)
            Option("Show artist", settings.showArtist) { change(settings.copy(showArtist = it)) }
            Option("Show folder paths", settings.showFolder) { change(settings.copy(showFolder = it)) }
            Option("Compact rows", settings.compact) { change(settings.copy(compact = it)) }
            Text("Results per page", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(20, 40, 80).forEach { count ->
                    FilterChip(settings.pageSize == count, { change(settings.copy(pageSize = count)) }, { Text(count.toString()) })
                }
            }
        }
    }
}

@Composable
private fun Option(label: String, enabled: Boolean, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = enabled, role = Role.Switch, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 8.dp))
        Switch(checked = enabled, onCheckedChange = null)
    }
}
