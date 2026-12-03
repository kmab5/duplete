package com.kmab.duplete

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val ink = Color(0xFF141217)
private val paper = Color(0xFFF1EEE8)
private val lavender = Color(0xFFCCA6FF)
private val quiet = Color(0xFFC0B9C6)
private val panel = Color(0xFF242029)

@Composable
fun LibraryScreen(
    state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean,
    sources: List<ScanSource>, onAction: () -> Unit, onCancel: () -> Unit,
    onFolder: () -> Unit, onFiles: () -> Unit, onRemove: (ScanSource) -> Unit, onPermission: () -> Unit,
) {
    var showSources by rememberSaveable { mutableStateOf(false) }
    val canScan = granted || sources.isNotEmpty()
    MaterialTheme(colorScheme = darkColorScheme(primary = lavender, background = ink, surface = panel)) {
        if (showSources) {
            AlertDialog(
                onDismissRequest = { showSources = false },
                title = { Text("scan sources") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()).animateContentSize()) {
                        Text(if (granted) "Device audio is included." else "Choose files or folders, or allow device audio access.")
                        if (!granted) TextButton(onClick = { showSources = false; onPermission() }) {
                            Text(if (settingsNeeded) "Open settings" else "Allow audio access")
                        }
                        sources.forEach { source ->
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(source.label)
                                    Text(if (android.provider.DocumentsContract.isTreeUri(source.uri)) "Folder" else "File",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                TextButton(onClick = { onRemove(source) },
                                    modifier = Modifier.semantics { contentDescription = "Remove ${source.label} from scan sources" }) {
                                    Text("Remove")
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        OutlinedButton(onClick = { showSources = false; onFolder() }, modifier = Modifier.fillMaxWidth()) { Text("Add folder") }
                        TextButton(onClick = { showSources = false; onFiles() }, modifier = Modifier.fillMaxWidth()) { Text("Add files") }
                    }
                },
                confirmButton = { TextButton(onClick = { showSources = false }) { Text("Done") } },
            )
        }
        Box(Modifier.fillMaxSize().background(ink).safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 24.dp),
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        WaveMark()
                        Spacer(Modifier.width(10.dp))
                        Text("duplete", color = paper, fontWeight = FontWeight.Bold, fontSize = 21.sp)
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { showSources = true }) { Text("Sources") }
                    }
                    Spacer(Modifier.height(36.dp))
                    Text("audio library", color = paper, fontSize = 40.sp, lineHeight = 44.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = (-1.5).sp)
                    Spacer(Modifier.height(20.dp))
                    ScanPanel(state, canScan, denied, settingsNeeded, sources.size, granted, onAction, onCancel)
                    if (state is LibraryState.Results && state.unavailable.isNotEmpty()) {
                        Text("Couldn’t read: " + state.unavailable.joinToString(), color = quiet,
                            modifier = Modifier.padding(top = 10.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                }
                if (state is LibraryState.Results && state.files.isNotEmpty() && canScan) {
                    item {
                        Text("audio files", color = paper, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(10.dp))
                    }
                    items(state.files, key = { it.id }) { file ->
                        Column(Modifier.fillMaxWidth().animateItem().padding(vertical = 13.dp)) {
                            Text(file.title, color = paper, fontWeight = FontWeight.Medium, fontSize = 17.sp)
                            file.artist?.let { Text(it, color = lavender, style = MaterialTheme.typography.bodyMedium) }
                            Text(file.folder + file.filename, color = quiet, style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider(color = panel)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanPanel(
    state: LibraryState, canScan: Boolean, denied: Boolean, settingsNeeded: Boolean,
    selected: Int, device: Boolean, onAction: () -> Unit, onCancel: () -> Unit,
) {
    val title = when {
        state is LibraryState.Failed -> "scan interrupted"
        !canScan && denied -> "audio access is off"
        !canScan -> "connect your library"
        state is LibraryState.Scanning -> "scanning library"
        state is LibraryState.Cancelled -> "scan cancelled"
        state is LibraryState.Results && state.files.isEmpty() && state.unavailable.isNotEmpty() -> "incomplete scan"
        state is LibraryState.Results && state.files.isEmpty() -> "no audio found"
        state is LibraryState.Results -> "${state.files.size} audio " + if (state.files.size == 1) "file" else "files"
        selected > 0 -> "selected sources"
        else -> "device audio"
    }
    val detail = when {
        state is LibraryState.Failed -> state.message
        !canScan && settingsNeeded -> "Open settings for device audio, or choose a folder in Sources."
        !canScan -> "Allow access to device audio, or add a folder in Sources."
        state is LibraryState.Scanning -> "${state.found} files read so far."
        state is LibraryState.Cancelled -> "Start another scan when you’re ready."
        selected > 0 -> (if (device) "Device audio + " else "") + "$selected selected " + if (selected == 1) "source" else "sources"
        state is LibraryState.Results && state.files.isEmpty() -> "Android’s media index has no audio available. Add a song and scan again."
        state is LibraryState.Results -> "Scan complete · Android media library"
        else -> "Scan the audio files indexed by Android on this device."
    }
    Column(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(20.dp)).animateContentSize().padding(22.dp)) {
        AnimatedContent(title, label = "scan status") {
            Text(it, color = paper, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(6.dp))
        Text(detail, color = quiet, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(18.dp))
        if (state is LibraryState.Scanning && canScan) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = lavender)
            TextButton(onClick = onCancel) { Text("Cancel scan") }
        } else {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = lavender, contentColor = ink)) {
                Text(when {
                    !canScan && settingsNeeded -> "Open settings"
                    !canScan -> "Allow audio access"
                    state is LibraryState.Results || state is LibraryState.Failed || state is LibraryState.Cancelled -> "Scan again"
                    selected > 0 -> "Scan sources"
                    else -> "Scan device audio"
                })
            }
        }
    }
}

@Composable
private fun WaveMark() {
    Canvas(Modifier.size(34.dp).background(panel, RoundedCornerShape(9.dp))) {
        val heights = listOf(.16f, .42f, .26f, .54f, .20f)
        heights.forEachIndexed { index, height ->
            val x = size.width * (.2f + index * .15f)
            drawLine(lavender, Offset(x, size.height * (.5f - height / 2)),
                Offset(x, size.height * (.5f + height / 2)), size.width * .065f, StrokeCap.Round)
        }
    }
}
