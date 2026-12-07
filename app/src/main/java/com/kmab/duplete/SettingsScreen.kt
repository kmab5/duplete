package com.kmab.duplete

import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SettingsPage(settings: LibrarySettings, change: (LibrarySettings) -> Unit, licenses: () -> Unit, back: () -> Unit) {
    Page("settings", back) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val scroll = Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)
            if (maxWidth >= 600.dp * LocalDensity.current.fontScale) {
                Row(scroll, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.section)) {
                        ScanOptions(settings, change)
                        About(licenses)
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.section)) { ListOptions(settings, change) }
                }
            } else {
                Column(scroll, verticalArrangement = Arrangement.spacedBy(Space.section)) {
                    ScanOptions(settings, change)
                    ListOptions(settings, change)
                    About(licenses)
                }
            }
        }
    }
}

@Composable
private fun ScanOptions(settings: LibrarySettings, change: (LibrarySettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.lead)) {
        SectionTitle("scanning")
        Panel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 6.dp)) {
        SwitchRow("include device audio", settings.deviceAudio, { change(settings.copy(deviceAudio = it)) },
            "Everything Android has indexed as music.")
        SwitchRow("include subfolders of selected folders", settings.nestedFolders, { change(settings.copy(nestedFolders = it)) })
        SwitchRow("scan when sources change", settings.autoScan, { change(settings.copy(autoScan = it)) })
        }
    }
}

@Composable
private fun ListOptions(settings: LibrarySettings, change: (LibrarySettings) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.section)) {
        Column(verticalArrangement = Arrangement.spacedBy(Space.lead)) {
            SectionTitle("appearance")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemeMode.entries.forEach { mode -> Choice(settings.theme == mode, mode.label) { change(settings.copy(theme = mode)) } }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(Space.lead)) {
            SectionTitle("file list")
            Panel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
            Text("sort by", Modifier.padding(bottom = 6.dp), style = Type.body)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LibraryOrder.entries.forEach { order -> Choice(settings.order == order, order.label.lowercase()) { change(settings.copy(order = order)) } }
            }
            SwitchRow("descending order", settings.descending, { change(settings.copy(descending = it)) })
            SwitchRow("show artist", settings.showArtist, { change(settings.copy(showArtist = it)) })
            SwitchRow("show folder paths", settings.showFolder, { change(settings.copy(showFolder = it)) })
            SwitchRow("compact rows", settings.compact, { change(settings.copy(compact = it)) })
            Text("results per page", Modifier.padding(top = 8.dp, bottom = 6.dp), style = Type.body)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(20, 40, 80).forEach { count -> Choice(settings.pageSize == count, count.toString()) { change(settings.copy(pageSize = count)) } }
            }
            }
        }
    }
}

@Composable
private fun About(licenses: () -> Unit) {
    val context = LocalContext.current
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SectionTitle("about")
        Text("duplete" + (version?.let { " $it" } ?: ""), style = Type.mono, color = colors.muted)
        QuietButton("open-source licenses", licenses, Modifier.offset(x = (-12).dp))
    }
}

@Composable
internal fun LicensesPage(back: () -> Unit) {
    val context = LocalContext.current
    val text by produceState("") {
        value = withContext(Dispatchers.IO) {
            listOf("SpaceGrotesk-OFL.txt", "SpaceMono-OFL.txt").joinToString("\n\n\n") { name ->
                runCatching { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } }.getOrDefault("")
            }
        }
    }
    Page("open-source licenses", back) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text("Duplete is set in Space Grotesk and Space Mono.", style = Type.body)
            Text(text, Modifier.padding(top = 16.dp), style = Type.small, color = colors.muted)
        }
    }
}

@Composable
internal fun SourcesPage(sources: List<ScanSource>, settings: LibrarySettings, granted: Boolean, settingsNeeded: Boolean,
                         onPermission: () -> Unit, onFolder: () -> Unit, onFiles: () -> Unit, onRemove: (ScanSource) -> Unit,
                         back: () -> Unit) {
    Page("sources", back) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text("Duplete scans the places listed here. Folders are read with their subfolders unless you turn that off in settings.",
                style = Type.small, color = colors.muted)
            SectionTitle("device audio", Modifier.padding(top = Space.section, bottom = Space.lead))
            Panel(Modifier.fillMaxWidth()) { FlowRow(Modifier.fillMaxWidth(), itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionIcon(R.drawable.ic_note, tint = if (granted && settings.deviceAudio) colors.keep else colors.muted)
                Text(when {
                    !settings.deviceAudio -> "Turned off in settings. Only the locations below are scanned."
                    granted -> "Included. Everything Android has indexed as music."
                    settingsNeeded -> "Audio access is off. Allow it in Android settings to include indexed music."
                    else -> "Not allowed yet."
                }, Modifier.weight(1f), style = Type.body)
                if (!granted && settings.deviceAudio) SecondaryButton(if (settingsNeeded) "open settings" else "allow audio access", onPermission)
            } }
            SectionTitle(if (sources.isEmpty()) "folders and files" else "folders and files (${sources.size})",
                Modifier.padding(top = Space.section, bottom = Space.lead))
            if (sources.isEmpty()) Notice("Add a folder for downloads that Android hasn’t indexed, or pick single files.")
            sources.forEach { source ->
                val tree = DocumentsContract.isTreeUri(source.uri)
                Panel(Modifier.fillMaxWidth().padding(bottom = Space.item), padding = PaddingValues(start = 16.dp, top = 8.dp, end = 6.dp, bottom = 8.dp)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ActionIcon(if (tree) R.drawable.ic_folder else R.drawable.ic_file, tint = colors.muted)
                    Column(Modifier.weight(1f)) {
                        Text(source.label, style = Type.body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(sourcePath(source.uri, tree), style = Type.small, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    androidx.compose.material3.IconButton({ onRemove(source) }) {
                        ActionIcon(R.drawable.ic_close, "Remove ${source.label} from scan sources", tint = colors.muted)
                    }
                } }
            }
        }
        FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryButton("add folder", onFolder, icon = R.drawable.ic_folder)
            SecondaryButton("add files", onFiles, icon = R.drawable.ic_file)
        }
    }
}

private fun sourcePath(uri: Uri, tree: Boolean): String {
    val id = runCatching { if (tree) DocumentsContract.getTreeDocumentId(uri) else DocumentsContract.getDocumentId(uri) }.getOrNull()
    val path = id?.substringAfter(':', "")?.takeIf { it.isNotBlank() }
    return (if (tree) "folder" else "file") + (path?.let { "  $it" } ?: "")
}
