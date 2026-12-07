package com.kmab.duplete

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
internal fun LibraryScreen(
    state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean,
    sources: List<ScanSource>, settings: LibrarySettings, onConfigure: (LibrarySettings) -> Unit,
    groups: List<SongGroup>, selection: ReviewSelection, overrides: Map<String, String>, groupFiles: (Set<String>, Set<String>) -> Unit,
    separate: (String) -> Unit, reset: (String) -> Unit,
    onAction: () -> Unit, onCancel: () -> Unit,
    onFolder: () -> Unit, onFiles: () -> Unit, onRemove: (ScanSource) -> Unit, onPermission: () -> Unit,
    onCleanup: (List<SongGroup>) -> Unit,
) {
    var showSources by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var groupId by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var destination by rememberSaveable { mutableStateOf(Destination.Library) }
    val pages = rememberSaveableStateHolder()
    val player = rememberReviewPlayer()
    val device = granted && settings.deviceAudio
    val canScan = device || sources.isNotEmpty()
    val files = when (state) {
        is LibraryState.Results -> state.files
        is LibraryState.Scanning -> state.previous?.files.orEmpty()
        else -> emptyList()
    }
    val visible = remember(files, settings.order, settings.descending) { settings.arrange(files) }
    val openGroup = remember(groups, groupId) {
        groupId?.let { id -> groups.firstOrNull { group -> group.files.any { it.identity == id } } }
    }
    val detail = remember(files, detailId) { detailId?.let { id -> files.find { it.id == id } } }
    BackHandler(destination != Destination.Library && !showSources && !showSettings && detail == null && openGroup == null && editing == null) {
        destination = Destination.Library
    }
    MaterialTheme(colorScheme = darkColorScheme(primary = lavender, onPrimary = ink, background = ink,
        onBackground = paper, surface = panel, onSurface = paper, onSurfaceVariant = quiet,
        surfaceContainer = panel, surfaceContainerHigh = Color(0xFF302B35),
        secondaryContainer = Color(0xFF493951), onSecondaryContainer = paper,
        outline = Color(0xFF918496), outlineVariant = Color(0xFF3C3540))) {
        if (showSettings) SettingsDialog(settings, onConfigure) { showSettings = false }
        val groupScreen = androidx.compose.runtime.key(groupId) { rememberSaveableStateHolder() }
        val editIds = editing
        when {
            editIds != null -> GroupEditor(files, editIds.toSet(), { picked, removed ->
                groupFiles(picked, removed)
                editing = null
                groupId = null
                destination = Destination.Groups
            }) { editing = null }
            detail != null -> FileEvidence(detail, player, selection, edit = {
                editing = arrayListOf(detail.identity)
                detailId = null
            }, reset = if (detail.identity in overrides) ({ reset(detail.identity); detailId = null }) else null) { detailId = null }
            openGroup != null -> groupScreen.SaveableStateProvider("review") {
                GroupReview(openGroup, player, selection, { player.clear(); onCleanup(listOf(openGroup)) }, { detailId = it.id }, { id ->
                    separate(id)
                    groupId = if (openGroup.files.size > 2) openGroup.files.first { it.identity != id }.identity else null
                }, { editing = ArrayList(openGroup.files.map { it.identity }) }) { groupId = null }
            }
        }
        if (showSources) {
            AlertDialog(
                onDismissRequest = { showSources = false },
                title = { Text("scan sources") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()).animateContentSize()) {
                        Text(when {
                            device -> "Device audio is included."
                            !settings.deviceAudio -> "Scanning selected locations only."
                            else -> "Choose files or folders, or allow device audio access."
                        })
                        if (!granted && settings.deviceAudio) TextButton(onClick = { showSources = false; onPermission() }) {
                            Text(if (settingsNeeded) "Open settings" else "Allow audio access")
                        }
                        sources.forEach { source ->
                            HorizontalDivider(Modifier.padding(vertical = 6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val tree = android.provider.DocumentsContract.isTreeUri(source.uri)
                                ActionIcon(if (tree) R.drawable.ic_folder else R.drawable.ic_file)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(source.label)
                                    Text(if (android.provider.DocumentsContract.isTreeUri(source.uri)) "Folder" else "File",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                                IconButton(onClick = { onRemove(source) }) {
                                    ActionIcon(R.drawable.ic_remove, "Remove ${source.label} from scan sources")
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { showSources = false; onFolder() }, modifier = Modifier.fillMaxWidth()) {
                            ActionIcon(R.drawable.ic_folder); Spacer(Modifier.width(8.dp)); Text("Add folder")
                        }
                        OutlinedButton(onClick = { showSources = false; onFiles() }, modifier = Modifier.fillMaxWidth()) {
                            ActionIcon(R.drawable.ic_file); Spacer(Modifier.width(8.dp)); Text("Add files")
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showSources = false }) { Text("Done") } },
            )
        }
        Surface(color = ink, contentColor = paper) {
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val wide = maxWidth >= 640.dp
                val gutter = if (wide) 24.dp else 16.dp
                Row {
                    if (wide) NavigationRail(containerColor = panel) {
                        Destination.entries.forEach { tab ->
                            NavigationRailItem(destination == tab, { destination = tab }, { ActionIcon(tab.icon) }, label = { Text(tab.title) })
                        }
                    }
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.widthIn(max = 920.dp).fillMaxWidth().heightIn(min = 56.dp).padding(start = gutter, end = gutter - 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            WaveMark()
                            Text(destination.title, Modifier.weight(1f).padding(start = 12.dp), style = MaterialTheme.typography.titleLarge)
                            TextButton({ showSources = true }) {
                                ActionIcon(R.drawable.ic_folder); Spacer(Modifier.width(6.dp)); Text("Sources")
                            }
                            IconButton({ showSettings = true }) { ActionIcon(R.drawable.ic_settings, "Settings") }
                        }
                        HorizontalDivider(color = panel)
                        Box(Modifier.weight(1f).widthIn(max = 920.dp).fillMaxWidth().padding(horizontal = gutter)) {
                            AnimatedContent(destination, label = "Library destination") { tab ->
                                pages.SaveableStateProvider(tab.name) {
                                    if (tab == Destination.Library) {
                                        val scan: @Composable () -> Unit = {
                                            ScanPanel(state, canScan, denied, settingsNeeded, sources.size, device, settings.deviceAudio,
                                                onAction = { if (!settings.deviceAudio && sources.isEmpty()) showSources = true else onAction() },
                                                onCancel = onCancel)
                                            if (state is LibraryState.Results && state.unavailable.isNotEmpty()) {
                                                Text("Couldn’t read: " + state.unavailable.joinToString(), Modifier.padding(top = 8.dp))
                                            }
                                            if (state is LibraryState.Results) state.notice?.let {
                                                Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium)
                                            }
                                        }
                                        val browse: @Composable () -> Unit = { CollectionLinks(groups.size, visible.size) { destination = it } }
                                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = if (wide) 16.dp else 20.dp),
                                            verticalArrangement = Arrangement.spacedBy(24.dp)) {
                                            if (wide) Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                                                Column(Modifier.weight(1f)) { scan() }
                                                Column(Modifier.weight(1f)) { browse() }
                                            } else { scan(); browse() }
                                            BatchSelectionPanel(selection) { player.clear(); onCleanup(groups) }
                                        }
                                    } else LibraryBrowse(tab == Destination.Groups, visible, groups, settings, player, { detailId = it.id },
                                        { groupId = it.files.first().identity })
                                }
                            }
                        }
                        if (!wide && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0)
                            NavigationBar(containerColor = panel, windowInsets = WindowInsets(0)) {
                            Destination.entries.forEach { tab ->
                                NavigationBarItem(destination == tab, { destination = tab }, { ActionIcon(tab.icon) }, label = { Text(tab.title) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CollectionLinks(groups: Int, tracks: Int, open: (Destination) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Browse library", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(bottom = 4.dp))
        listOf(Destination.Groups to groups, Destination.Audio to tracks).forEach { (target, count) ->
            Row(Modifier.fillMaxWidth().clickable { open(target) }.heightIn(min = 58.dp).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                ActionIcon(target.icon)
                Text(if (target == Destination.Groups) "Review song groups" else "Browse all audio",
                    Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                Text("%,d".format(count), style = MaterialTheme.typography.labelLarge, color = quiet)
                ActionIcon(R.drawable.ic_next)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun ScanPanel(
    state: LibraryState, canScan: Boolean, denied: Boolean, settingsNeeded: Boolean,
    selected: Int, device: Boolean, includeDevice: Boolean, onAction: () -> Unit, onCancel: () -> Unit,
) {
    val title = when {
        state is LibraryState.Failed -> "scan interrupted"
        !canScan && !includeDevice -> "choose a source"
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
        !canScan && !includeDevice -> "Add a folder or individual files to scan."
        !canScan && settingsNeeded -> "Open settings for device audio, or choose a folder in Sources."
        !canScan -> "Allow access to device audio, or add a folder in Sources."
        state is LibraryState.Scanning -> state.total?.let { "${state.phase} · ${state.found} of $it files" }
            ?: "${state.phase} · ${state.found} found"
        state is LibraryState.Cancelled -> "Start another scan when you’re ready."
        selected > 0 -> (if (device) "Device audio + " else "") + "$selected selected " + if (selected == 1) "source" else "sources"
        state is LibraryState.Results && state.files.isEmpty() -> "Android’s media index has no audio available. Add a song and scan again."
        state is LibraryState.Results -> "Device audio"
        else -> "Scan the audio files indexed by Android on this device."
    }
    Column(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(20.dp)).animateContentSize().padding(20.dp)) {
        AnimatedContent(title, label = "scan status") {
            Text(it, color = paper, style = MaterialTheme.typography.headlineMedium, letterSpacing = (-0.6).sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        Text(detail, color = quiet, style = MaterialTheme.typography.bodyMedium)
        if (state is LibraryState.Results) state.completedAt?.let { time ->
            val stamp = remember(time) {
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                    .format(java.util.Date(time))
            }
            Text("Last scan · $stamp", Modifier.padding(top = 4.dp), color = quiet, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(18.dp))
        if (state is LibraryState.Scanning && canScan) {
            val bar = Modifier.fillMaxWidth().height(7.dp)
            val total = state.total
            if (total != null && total > 0) {
                val fraction by androidx.compose.animation.core.animateFloatAsState(state.found.toFloat() / total, label = "Scan progress")
                LinearProgressIndicator(progress = { fraction }, modifier = bar, color = lavender, trackColor = Color(0xFF53465C))
            } else LinearProgressIndicator(modifier = bar, color = lavender, trackColor = Color(0xFF53465C))
            Spacer(Modifier.height(14.dp))
            FilledTonalButton(onClick = onCancel, colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color(0xFF504656), contentColor = paper)) {
                ActionIcon(R.drawable.ic_stop); Spacer(Modifier.width(8.dp)); Text("Cancel scan")
            }
        } else {
            Button(onClick = onAction, colors = ButtonDefaults.buttonColors(containerColor = lavender, contentColor = ink)) {
                ActionIcon(if (canScan) R.drawable.ic_scan else R.drawable.ic_folder)
                Spacer(Modifier.width(8.dp))
                Text(when {
                    !canScan && !includeDevice -> "Choose sources"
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
