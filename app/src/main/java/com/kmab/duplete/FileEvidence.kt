package com.kmab.duplete

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun FilePage(file: AudioFile, player: ReviewPlayer, selection: ReviewSelection, edit: () -> Unit,
                      reset: (() -> Unit)?, back: () -> Unit) {
    BindListeningFiles(player, file)
    val identity = remember(file) {
        buildMap {
            put("title taken from", file.name.origin.lowercase())
            file.name.artist?.let { put("recognized artist", it) }
            file.name.version?.let { put("version", it) }
        }
    }
    val location = remember(file) {
        buildMap {
            put("filename", file.filename)
            if (file.folder.isNotBlank()) put("folder", file.folder)
            put("scan source", file.source)
            file.size?.let { put("size", exactSize(it)) }
            file.codec?.let { put("format", it) }
            file.bitrate?.let { put("bitrate", it) }
            file.rate?.let { put("sample rate", it) }
            file.depth?.let { put("bit depth", it) }
            file.length?.let { put("duration", it) }
        }
    }
    val hidden = setOf("Title", "Artist", "Codec", "Media type", "Bitrate (bps)", "Sample rate (Hz)", "Bit depth", "Duration (ms)")
    val tags = remember(file) {
        buildMap {
            file.tagTitle?.let { put("original title", it) }
            file.artist?.let { put("original artist", it) }
            file.tags.filterKeys { it !in hidden }.forEach { (key, value) -> put(key.lowercase(), value) }
        }
    }
    val grouped = selection.groups.any { group -> group.files.any { it.identity == file.identity } }
    Page("file details", back) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Space.section)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(file.title, style = Type.display)
                ListeningControls(player, file)
            }
            if (grouped) Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("cleanup selection")
                FileChoice(file, selection)
            }
            Facts("identification", identity)
            Facts("file", location)
            if (tags.isNotEmpty()) Facts("embedded tags", tags)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionTitle("grouping")
                Text(if (reset != null) "You placed this file yourself. Automatic matching leaves it alone."
                    else "Group this file with other versions of the same song when the matcher missed them.",
                    style = Type.small, color = colors.muted)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SecondaryButton("group together", edit)
                    if (reset != null) QuietButton("restore automatic grouping", reset)
                }
            }
        }
    }
}

@Composable
private fun Facts(title: String, fields: Map<String, String>) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.lead)) {
        SectionTitle(title)
        Panel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)) {
            fields.forEach { (label, value) ->
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(label, Modifier.weight(.8f), style = Type.small, color = colors.muted)
                    Text(value, Modifier.weight(1.5f), style = Type.body)
                }
            }
        }
    }
}
