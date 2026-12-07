package com.kmab.duplete

import android.app.PendingIntent
import android.graphics.Color.TRANSPARENT
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Screens above the three tabs. Each one encodes to a string so the stack survives process death. */
internal sealed interface Route {
    data object Sources : Route
    data object Settings : Route
    data object Licenses : Route
    data object Choices : Route
    data object Quick : Route
    data class Group(val members: List<String>) : Route
    data class Compare(val members: List<String>) : Route
    data class File(val id: String) : Route
    data class Editor(val members: List<String>) : Route

    fun encode(): String = when (this) {
        Sources -> "sources"
        Settings -> "settings"
        Licenses -> "licenses"
        Choices -> "choices"
        Quick -> "quick"
        is Group -> "group\u0000" + members.joinToString("\u0001")
        is Compare -> "compare\u0000" + members.joinToString("\u0001")
        is File -> "file\u0000$id"
        is Editor -> "editor\u0000" + members.joinToString("\u0001")
    }

    companion object {
        fun decode(value: String): Route? {
            val kind = value.substringBefore('\u0000')
            val rest = value.substringAfter('\u0000', "")
            val members = rest.split('\u0001').filter(String::isNotEmpty)
            return when (kind) {
                "sources" -> Sources
                "settings" -> Settings
                "licenses" -> Licenses
                "choices" -> Choices
                "quick" -> Quick
                "group" -> Group(members)
                "compare" -> Compare(members)
                "file" -> File(rest)
                "editor" -> Editor(members)
                else -> null
            }
        }

        /** A few members are enough to find the group again after files leave it. */
        fun anchor(group: SongGroup) = group.files.take(8).map { it.identity }
    }
}

private data class Shown(val route: Route?, val depth: Int)

@Composable
internal fun DupleteApp(
    state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean,
    sources: List<ScanSource>, settings: LibrarySettings, onConfigure: (LibrarySettings) -> Unit,
    groups: List<SongGroup>, selection: ReviewSelection, overrides: Map<String, String>, player: ReviewPlayer,
    cleanup: CleanupController, groupFiles: (Set<String>, Set<String>) -> Unit,
    separate: (String) -> Unit, reset: (String) -> Unit,
    onAction: () -> Unit, onCancel: () -> Unit,
    onFolder: () -> Unit, onFiles: () -> Unit, onRemove: (ScanSource) -> Unit, onPermission: () -> Unit,
    onCleanup: (List<SongGroup>) -> Unit, launchTrash: (PendingIntent) -> Unit,
) {
    var saved by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    val stack = remember(saved) { saved.mapNotNull(Route::decode) }
    var destination by rememberSaveable { mutableStateOf(Destination.Library) }
    val pages = rememberSaveableStateHolder()
    fun push(route: Route) { saved = ArrayList(saved + route.encode()) }
    fun pop() {
        if (saved.isEmpty()) return
        pages.removeState("${saved.size}:${saved.last()}")
        saved = ArrayList(saved.dropLast(1))
    }
    fun replaceTop(route: Route) { saved = ArrayList(saved.dropLast(1) + route.encode()) }

    val files = when (state) {
        is LibraryState.Results -> state.files
        is LibraryState.Scanning -> state.previous?.files.orEmpty()
        else -> emptyList()
    }
    val visible = remember(files, settings.order, settings.descending) { settings.arrange(files) }
    fun find(members: List<String>): SongGroup? {
        val wanted = members.toSet()
        return groups.firstOrNull { group -> group.files.any { it.identity in wanted } }
    }

    DupleteTheme(settings.theme) {
        SystemBars()
        PausePlayerOffscreen(player)
        BackHandler(saved.isNotEmpty() || destination != Destination.Library) {
            if (saved.isNotEmpty()) pop() else destination = Destination.Library
        }
        Box(Modifier.fillMaxSize()) {
            // While the cleanup page covers the app, screen readers should only find the cleanup page.
            AnimatedContent(Shown(stack.lastOrNull(), stack.size), if (cleanup.stage == CleanupStage.Idle) Modifier else Modifier.clearAndSetSemantics {},
                label = "screen", contentKey = { "${it.depth}:${it.route?.encode()}" },
                transitionSpec = {
                    val direction = if (targetState.depth >= initialState.depth) 1 else -1
                    (fadeIn(tween(220)) + slideInHorizontally(tween(260)) { direction * it / 12 }) togetherWith fadeOut(tween(110))
                }) { shown ->
                pages.SaveableStateProvider("${shown.depth}:${shown.route?.encode()}") {
                    when (val route = shown.route) {
                        null -> Home(state, granted, denied, settingsNeeded, sources, settings, visible, groups, selection, player,
                            destination, { if (it == Destination.Review) push(Route.Quick) else destination = it }, ::push, onAction, onCancel,
                            onCleanup = { player.clear(); onCleanup(groups) })
                        Route.Sources -> SourcesPage(sources, settings, granted, settingsNeeded,
                            onPermission = { pop(); onPermission() }, onFolder = { pop(); onFolder() }, onFiles = { pop(); onFiles() },
                            onRemove = onRemove, back = ::pop)
                        Route.Settings -> SettingsPage(settings, onConfigure, { push(Route.Licenses) }, ::pop)
                        Route.Licenses -> LicensesPage(::pop)
                        Route.Choices -> ChoicesPage(selection, { player.clear(); onCleanup(groups) }, ::pop)
                        Route.Quick -> QuickReviewPage(groups, player, selection, { player.clear(); onCleanup(groups) },
                            { push(Route.Group(Route.anchor(it))) }, separate, ::pop)
                        is Route.Group -> {
                            val group = remember(groups, route) { find(route.members) }
                            if (group == null) MissingPage("group", "These versions are no longer grouped. A cleanup or rescan changed them.", ::pop)
                            else GroupPage(group, player, selection,
                                cleanup = { player.clear(); onCleanup(listOf(group)) },
                                inspect = { push(Route.File(it.id)) },
                                separate = { id ->
                                    val rest = group.files.filter { it.identity != id }
                                    separate(id)
                                    if (rest.size >= 2) replaceTop(Route.Group(rest.take(8).map { it.identity })) else pop()
                                },
                                edit = { push(Route.Editor(group.files.map { it.identity })) },
                                compare = { push(Route.Compare(Route.anchor(group))) }, back = ::pop)
                        }
                        is Route.Compare -> {
                            val group = remember(groups, route) { find(route.members) }
                            if (group == null) MissingPage("compare versions", "These versions are no longer grouped.", ::pop)
                            else ComparePage(group, player, selection, ::pop)
                        }
                        is Route.File -> {
                            val file = remember(files, route) { files.find { it.id == route.id } }
                            if (file == null) MissingPage("file details", "This file is no longer in the scanned library.", ::pop)
                            else FilePage(file, player, selection,
                                edit = { replaceTop(Route.Editor(listOf(file.identity))) },
                                reset = if (file.identity in overrides) ({ reset(file.identity); pop() }) else null, back = ::pop)
                        }
                        is Route.Editor -> GroupEditor(files, remember(route) { route.members.toSet() }, { picked, removed ->
                            groupFiles(picked, removed)
                            destination = Destination.Groups
                            saved = arrayListOf(Route.Group(picked.take(8)).encode())
                        }, ::pop)
                    }
                }
            }
            CleanupScreen(cleanup, launchTrash)
        }
    }
}

@Composable
private fun SystemBars() {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val dark = colors.dark
    DisposableEffect(activity, dark) {
        val style = if (dark) SystemBarStyle.dark(TRANSPARENT) else SystemBarStyle.light(TRANSPARENT, TRANSPARENT)
        activity.enableEdgeToEdge(style, style)
        onDispose {}
    }
}

@Composable
private fun Home(
    state: LibraryState, granted: Boolean, denied: Boolean, settingsNeeded: Boolean, sources: List<ScanSource>,
    settings: LibrarySettings, visible: List<AudioFile>, groups: List<SongGroup>, selection: ReviewSelection, player: ReviewPlayer,
    destination: Destination, go: (Destination) -> Unit, push: (Route) -> Unit,
    onAction: () -> Unit, onCancel: () -> Unit, onCleanup: () -> Unit,
) {
    val tabs = rememberSaveableStateHolder()
    val device = granted && settings.deviceAudio
    val canScan = device || sources.isNotEmpty()
    Surface(Modifier.fillMaxSize(), color = colors.bg, contentColor = colors.text) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val wide = maxWidth >= 640.dp
            val gutter = if (wide) Space.wideGutter else Space.gutter
            Row {
                if (wide) NavigationRail(containerColor = colors.bg, contentColor = colors.text) {
                    Spacer(Modifier.height(8.dp))
                    Destination.entries.forEach { tab ->
                        NavigationRailItem(destination == tab, { go(tab) }, { ActionIcon(tab.icon, size = 22.dp) },
                            label = { Text(tab.title, style = Type.small) }, colors = NavigationRailItemDefaults.colors(
                                selectedIconColor = colors.text, selectedTextColor = colors.text, indicatorColor = colors.accentSoft,
                                unselectedIconColor = colors.muted, unselectedTextColor = colors.muted))
                    }
                }
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(Modifier.widthIn(max = Space.maxContent + 160.dp).fillMaxWidth().heightIn(min = 60.dp)
                        .padding(start = gutter, end = gutter - 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        WaveMark()
                        Text(if (destination == Destination.Library) "duplete" else destination.title,
                            Modifier.weight(1f).padding(start = 10.dp).semantics { heading() }, style = Type.headline)
                        TextButton({ push(Route.Sources) }, colors = ButtonDefaults.textButtonColors(contentColor = colors.text)) {
                            ActionIcon(R.drawable.ic_folder, size = 18.dp); Spacer(Modifier.width(6.dp)); Text("sources", style = Type.label)
                        }
                        IconButton({ push(Route.Settings) }) { ActionIcon(R.drawable.ic_settings, "Settings") }
                    }
                    Box(Modifier.weight(1f).widthIn(max = Space.maxContent + 160.dp).fillMaxWidth().padding(horizontal = gutter)) {
                        AnimatedContent(destination, label = "tab", transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(90)) }) { tab ->
                            tabs.SaveableStateProvider(tab.name) {
                                if (tab == Destination.Library) {
                                    val scan: @Composable () -> Unit = {
                                        ScanPanel(state, canScan, denied, settingsNeeded, sources.size, device, settings.deviceAudio,
                                            onAction = { if (!settings.deviceAudio && sources.isEmpty()) push(Route.Sources) else onAction() },
                                            onCancel = onCancel)
                                    }
                                    val browse: @Composable () -> Unit = { if (visible.isNotEmpty()) CollectionLinks(groups.size, visible.size, go) }
                                    val clean: @Composable () -> Unit = {
                                        if (groups.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(Space.lead)) {
                                            SectionTitle("cleanup")
                                            Panel(Modifier.fillMaxWidth(), padding = PaddingValues(start = 18.dp, top = 18.dp, end = 18.dp, bottom = 8.dp)) {
                                                ChoicePanel(selection.groups, selection, onCleanup, explain = true, review = { push(Route.Choices) })
                                            }
                                        } else if (state is LibraryState.Results && state.files.isNotEmpty()) {
                                            Notice("No song has more than one version here, so there is nothing to clean up.")
                                        }
                                    }
                                    val pad = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = 16.dp, bottom = 28.dp)
                                    if (wide) Row(pad, horizontalArrangement = Arrangement.spacedBy(40.dp)) {
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.section)) { scan(); browse() }
                                        Column(Modifier.weight(1f)) { clean() }
                                    } else Column(pad, verticalArrangement = Arrangement.spacedBy(Space.section)) { scan(); browse(); clean() }
                                } else LibraryBrowse(tab == Destination.Groups, visible, groups, settings, player, selection,
                                    { push(Route.File(it.id)) }, { push(Route.Group(Route.anchor(it))) })
                            }
                        }
                    }
                    if (!wide && WindowInsets.ime.getBottom(LocalDensity.current) == 0)
                        NavigationBar(containerColor = colors.bg, contentColor = colors.text, windowInsets = WindowInsets(0), tonalElevation = 0.dp) {
                            Destination.entries.forEach { tab ->
                                NavigationBarItem(destination == tab, { go(tab) }, { ActionIcon(tab.icon, size = 22.dp) },
                                    label = { Text(tab.title, style = Type.small) }, colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = colors.text, selectedTextColor = colors.text, indicatorColor = colors.accentSoft,
                                        unselectedIconColor = colors.muted, unselectedTextColor = colors.muted))
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun CollectionLinks(groups: Int, tracks: Int, open: (Destination) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.item)) {
        if (groups > 0) Panel(Modifier.fillMaxWidth(), { open(Destination.Review) }, "Start quick review", tone = colors.accentSoft) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("quick review", style = Type.title)
                    Text("Hear two versions side by side and decide as you go.", style = Type.small, color = colors.muted)
                }
                Box(Modifier.size(44.dp).background(colors.accent, CircleShape), contentAlignment = Alignment.Center) {
                    ActionIcon(R.drawable.ic_listen_play, size = 18.dp, tint = colors.onAccent)
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Space.item)) {
            listOf(Destination.Groups to groups, Destination.Audio to tracks).forEach { (target, count) ->
                Panel(Modifier.weight(1f), { open(target) }, if (target == Destination.Groups) "Open song groups" else "Open all files") {
                    ActionIcon(target.icon, tint = colors.muted)
                    Text("%,d".format(count), Modifier.padding(top = 14.dp), style = Type.stat)
                    Text(if (target == Destination.Groups) "song groups" else "audio files", style = Type.small, color = colors.muted)
                }
            }
        }
    }
}

@Composable
private fun ScanPanel(
    state: LibraryState, canScan: Boolean, denied: Boolean, settingsNeeded: Boolean,
    selected: Int, device: Boolean, includeDevice: Boolean, onAction: () -> Unit, onCancel: () -> Unit,
) {
    val results = state as? LibraryState.Results
    val title = when {
        state is LibraryState.Failed -> "scan interrupted"
        !canScan && !includeDevice -> "choose a source"
        !canScan && denied -> "audio access is off"
        !canScan -> "connect your library"
        state is LibraryState.Scanning -> "scanning library"
        state is LibraryState.Cancelled -> "scan cancelled"
        results != null && results.files.isEmpty() && results.unavailable.isNotEmpty() -> "incomplete scan"
        results != null && results.files.isEmpty() -> "no audio found"
        results != null -> "%,d audio ".format(results.files.size) + if (results.files.size == 1) "file" else "files"
        selected > 0 -> "selected sources"
        else -> "device audio"
    }
    val scope = when {
        selected > 0 && device -> "Device audio and $selected selected " + if (selected == 1) "source" else "sources"
        selected > 0 -> "$selected selected " + if (selected == 1) "source" else "sources"
        else -> "Device audio"
    }
    val detail = when {
        state is LibraryState.Failed -> state.message
        !canScan && !includeDevice -> "Add a folder or individual files to scan."
        !canScan && settingsNeeded -> "Allow audio access in Android settings, or add a folder in sources."
        !canScan -> "Allow access to the music Android has indexed, or add a folder in sources."
        state is LibraryState.Scanning -> state.total?.let { "${state.phase}, %,d of %,d files".format(state.found, it) }
            ?: "${state.phase}, %,d found".format(state.found)
        state is LibraryState.Cancelled -> "Nothing was changed. Scan again when you’re ready."
        results != null && results.files.isEmpty() && results.unavailable.isEmpty() ->
            "Nothing to read in ${scope.replaceFirstChar { it.lowercase() }}. Add music or another folder, then scan again."
        results != null || selected > 0 -> scope
        else -> "Scan the music Android has indexed on this device."
    }
    Column(Modifier.fillMaxWidth().animateContentSize()) {
        AnimatedContent(title, label = "scan status", transitionSpec = { fadeIn(tween(200)) togetherWith fadeOut(tween(90)) }) {
            Text(it, style = Type.display)
        }
        Text(detail, Modifier.padding(top = 6.dp), style = Type.body, color = colors.muted)
        results?.completedAt?.let { time ->
            val stamp = remember(time) {
                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(time))
            }
            Text("last scan $stamp", Modifier.padding(top = 4.dp), style = Type.mono, color = colors.muted)
        }
        if (results != null && results.unavailable.isNotEmpty())
            Notice("Couldn’t read: " + results.unavailable.joinToString(), Modifier.padding(top = 4.dp), icon = R.drawable.ic_alert, tone = colors.open)
        results?.notice?.let { Notice(it, Modifier.padding(top = 4.dp), icon = R.drawable.ic_alert, tone = colors.open) }
        Spacer(Modifier.height(20.dp))
        if (state is LibraryState.Scanning && canScan) {
            val bar = Modifier.fillMaxWidth().height(6.dp).clip(CircleShape)
            val total = state.total
            if (total != null && total > 0) {
                val fraction by animateFloatAsState(state.found.toFloat() / total, label = "scan progress")
                LinearProgressIndicator({ fraction }, bar, color = colors.accent, trackColor = colors.line, gapSize = 0.dp, drawStopIndicator = {})
            } else LinearProgressIndicator(bar, color = colors.accent, trackColor = colors.line)
            Spacer(Modifier.height(14.dp))
            SecondaryButton("cancel scan", onCancel, icon = R.drawable.ic_stop)
        } else {
            val label = when {
                !canScan && !includeDevice -> "choose sources"
                !canScan && settingsNeeded -> "open settings"
                !canScan -> "allow audio access"
                results != null || state is LibraryState.Failed || state is LibraryState.Cancelled -> "scan again"
                selected > 0 -> "scan sources"
                else -> "scan device audio"
            }
            // Once a library is on screen the next step is review, so rescanning steps back.
            if (results != null && results.files.isNotEmpty()) SecondaryButton(label, onAction, icon = R.drawable.ic_scan)
            else PrimaryButton(label, onAction, icon = if (canScan) R.drawable.ic_scan else R.drawable.ic_folder)
        }
    }
}

@Composable
private fun WaveMark() {
    val tone = colors.accent
    Canvas(Modifier.size(26.dp)) {
        val heights = listOf(.28f, .78f, .46f, 1f, .36f)
        heights.forEachIndexed { index, height ->
            val x = size.width * (.1f + index * .2f)
            drawLine(tone, Offset(x, size.height * (.5f - height / 2 * .8f)),
                Offset(x, size.height * (.5f + height / 2 * .8f)), size.width * .1f, StrokeCap.Round)
        }
    }
}
