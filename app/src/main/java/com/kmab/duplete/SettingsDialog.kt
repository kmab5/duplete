package com.kmab.duplete

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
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
        ReviewHeader("Library settings", dismiss) {
            TextButton(onClick = dismiss) { Text("Done") }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scroll = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)
            if (maxWidth >= 600.dp * LocalDensity.current.fontScale) {
                Row(scroll, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    Column(Modifier.weight(1f)) { ScanOptions(settings, change) }
                    Column(Modifier.weight(1f)) { ListOptions(settings, change) }
                }
            } else {
                Column(scroll, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    ScanOptions(settings, change)
                    HorizontalDivider()
                    ListOptions(settings, change)
                }
            }
        }
    }
}

@Composable
private fun ScanOptions(settings: LibrarySettings, change: (LibrarySettings) -> Unit) {
    Column {
        ReviewSectionTitle("Scanning")
        Option("Include device audio", settings.deviceAudio) { change(settings.copy(deviceAudio = it)) }
        Option("Include subfolders of selected folders", settings.nestedFolders) { change(settings.copy(nestedFolders = it)) }
        Option("Scan when sources change", settings.autoScan) { change(settings.copy(autoScan = it)) }
    }
}

@Composable
private fun ListOptions(settings: LibrarySettings, change: (LibrarySettings) -> Unit) {
    Column {
        ReviewSectionTitle("Sort by")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            LibraryOrder.entries.forEach { order ->
                FilterChip(settings.order == order, { change(settings.copy(order = order)) }, { Text(order.label) })
            }
        }
        Option("Descending order", settings.descending) { change(settings.copy(descending = it)) }
        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        ReviewSectionTitle("File list")
        Option("Show artist", settings.showArtist) { change(settings.copy(showArtist = it)) }
        Option("Show folder paths", settings.showFolder) { change(settings.copy(showFolder = it)) }
        Option("Compact rows", settings.compact) { change(settings.copy(compact = it)) }
        Spacer(Modifier.height(12.dp))
        Text("Results per page", style = MaterialTheme.typography.bodyMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(20, 40, 80).forEach { count ->
                FilterChip(settings.pageSize == count, { change(settings.copy(pageSize = count)) }, { Text(count.toString()) })
            }
        }
    }
}

@Composable
private fun Option(label: String, enabled: Boolean, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).toggleable(value = enabled, role = Role.Switch, onValueChange = toggle),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f).padding(end = 16.dp), style = MaterialTheme.typography.bodyLarge)
        Switch(checked = enabled, onCheckedChange = null)
    }
}
