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
fun LibraryScreen(state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean, onAction: () -> Unit) {
    MaterialTheme(colorScheme = darkColorScheme(primary = lavender, background = ink, surface = panel)) {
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
                    }
                    Spacer(Modifier.height(36.dp))
                    Text("audio library", color = paper, fontSize = 40.sp, lineHeight = 44.sp,
                        fontWeight = FontWeight.SemiBold, letterSpacing = (-1.5).sp)
                    Spacer(Modifier.height(20.dp))
                    ScanPanel(state, granted, denied, settingsNeeded, onAction)
                    Spacer(Modifier.height(24.dp))
                }
                if (state is LibraryState.Results && state.files.isNotEmpty() && granted) {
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
private fun ScanPanel(state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean, onAction: () -> Unit) {
    val title = when {
        denied -> "audio access is off"
        !granted -> "connect your library"
        state is LibraryState.Scanning -> "scanning device"
        state is LibraryState.Results && state.files.isEmpty() -> "no audio found"
        state is LibraryState.Results -> "${state.files.size} audio " + if (state.files.size == 1) "file" else "files"
        state is LibraryState.Failed -> "scan interrupted"
        else -> "device audio"
    }
    val detail = when {
        settingsNeeded -> "Open app settings and allow audio access to scan your library."
        !granted -> "Allow audio access to find music saved on this device."
        state is LibraryState.Scanning -> "${state.found} files read so far."
        state is LibraryState.Failed -> state.message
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
        if (state is LibraryState.Scanning && granted) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = lavender)
        } else {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = lavender, contentColor = ink)) {
                Text(when {
                    settingsNeeded -> "Open settings"
                    !granted -> "Allow audio access"
                    state is LibraryState.Results || state is LibraryState.Failed -> "Scan again"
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
