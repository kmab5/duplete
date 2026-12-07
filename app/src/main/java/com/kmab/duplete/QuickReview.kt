package com.kmab.duplete

import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** The two versions to show first: a keeper beside a file marked for removal when the group has both. */
internal fun quickPair(group: SongGroup, marked: Set<String>): Pair<AudioFile, AudioFile> {
    val kept = group.files.firstOrNull { it.identity !in marked }
    val removed = group.files.firstOrNull { it.identity in marked }
    return if (kept != null && removed != null) kept to removed else group.files[0] to group.files[1]
}

/**
 * One group at a time, two versions face to face. Tap a version to hear it, decide with keep or remove,
 * move on with the transport or a swipe. The bar at the bottom names the group and opens the list.
 */
@Composable
internal fun QuickReviewPage(groups: List<SongGroup>, player: ReviewPlayer, selection: ReviewSelection,
                             cleanup: () -> Unit, openGroup: (SongGroup) -> Unit, separate: (String) -> Unit, back: () -> Unit) {
    if (groups.isEmpty()) {
        Page("quick review", back) {
            Notice("No song has more than one version yet. Scan your library, then come back to compare them two at a time.")
            SecondaryButton("go back", back)
        }
        return
    }
    var requested by rememberSaveable { mutableIntStateOf(0) }
    val index = requested.coerceIn(0, groups.lastIndex)
    val group = groups[index]
    val marked = selection.draft.selected
    val initial = remember(group) { quickPair(group, marked) }
    var firstId by rememberSaveable(index) { mutableStateOf(initial.first.identity) }
    var secondId by rememberSaveable(index) { mutableStateOf(initial.second.identity) }
    val first = group.files.find { it.identity == firstId } ?: initial.first
    val second = group.files.find { it.identity == secondId && it != first } ?: group.files.first { it != first }
    val state by player.state.collectAsState()
    var resume by remember { mutableStateOf(false) }
    var picking by rememberSaveable { mutableStateOf(false) }

    BindListeningFiles(player, first, second)
    // Moving to another group while music plays carries straight on with the next song.
    LaunchedEffect(index) {
        if (resume) { resume = false; player.toggle(first.id) }
    }
    fun go(target: Int) {
        val next = target.coerceIn(0, groups.lastIndex)
        if (next == index) return
        resume = state.wantsPlay
        player.clear()
        requested = next
    }
    val active = if (state.uri == second.id) second else first
    fun listen(file: AudioFile) {
        if (state.uri == file.id) player.toggle(file.id)
        else {
            player.select(file.id)
            if (!state.wantsPlay) player.toggle(file.id)
        }
    }

    Surface(Modifier.fillMaxSize(), color = colors.bg, contentColor = colors.text) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            val sideways = maxWidth > maxHeight
            val gutter = if (maxWidth >= 600.dp) Space.wideGutter else Space.gutter - 6.dp
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = gutter - 10.dp, end = gutter),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(back) { ActionIcon(R.drawable.ic_back, "Back", 22.dp) }
                    Text("quick review", Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = Type.title)
                    if (marked.isNotEmpty()) Button(cleanup, Modifier.height(40.dp), shape = CircleShape, contentPadding = PaddingValues(horizontal = 16.dp)) {
                        ActionIcon(R.drawable.ic_trash, size = 16.dp); Spacer(Modifier.width(6.dp)); Text("clean up ${marked.size}", style = Type.label)
                    }
                    else QuietButton(if (selection.applying) "choosing…" else "suggest keepers",
                        { selection.apply(groups, KeeperMode.PER_TAKE) }, enabled = !selection.applying)
                }
                var dragged by remember { mutableFloatStateOf(0f) }
                AnimatedContent(index, Modifier.weight(1f).padding(horizontal = gutter).pointerInput(index, groups.size) {
                    detectHorizontalDragGestures(onDragStart = { dragged = 0f }, onDragEnd = {
                        if (dragged < -90.dp.toPx()) go(index + 1) else if (dragged > 90.dp.toPx()) go(index - 1)
                    }) { _, amount -> dragged += amount }
                }, label = "group", transitionSpec = {
                    val direction = if (targetState > initialState) 1 else -1
                    (fadeIn(tween(200)) + slideInHorizontally(tween(260)) { direction * it / 5 }) togetherWith fadeOut(tween(100))
                }) { shown ->
                    // The leaving group draws once more with its own first pair while the next one slides in.
                    val current = shown == index
                    val a = if (current) first else groups.getOrNull(shown)?.files?.getOrNull(0) ?: first
                    val b = if (current) second else groups.getOrNull(shown)?.files?.getOrNull(1) ?: second
                    val files = if (current) group.files else emptyList()
                    val top: @Composable (Modifier) -> Unit = { modifier ->
                        VersionCard("A", a, files, b.identity, selection, state, mirrored = false, modifier,
                            listen = { listen(a) }, pick = { firstId = it }, seek = { player.seek(a.id, it) }, separate = { separate(a.identity) })
                    }
                    val bottom: @Composable (Modifier) -> Unit = { modifier ->
                        VersionCard("B", b, files, a.identity, selection, state, mirrored = !sideways, modifier,
                            listen = { listen(b) }, pick = { secondId = it }, seek = { player.seek(b.id, it) }, separate = { separate(b.identity) })
                    }
                    if (sideways) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        top(Modifier.weight(1f).fillMaxHeight()); bottom(Modifier.weight(1f).fillMaxHeight())
                    } else Box(Modifier.fillMaxSize()) {
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            top(Modifier.weight(1f).fillMaxWidth()); bottom(Modifier.weight(1f).fillMaxWidth())
                        }
                        Transport(state, active, player, index > 0, index < groups.lastIndex, { go(index - 1) }, { go(index + 1) },
                            Modifier.align(Alignment.Center))
                    }
                }
                val clues = remember(first, second, group.manual) { pairEvidence(first, second, group.manual).split(" · ") }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = gutter).padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    clues.forEach { clue ->
                        Text(clue.trim().replaceFirstChar { it.uppercase() }, Modifier.clip(CircleShape).background(colors.surface)
                            .padding(horizontal = 12.dp, vertical = 6.dp), style = Type.small, color = colors.text, maxLines = 1)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = gutter).padding(top = 8.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    GroupBar(group, index, groups.size, group.files.count { it.identity in marked }, Modifier.weight(1f),
                        details = { openGroup(group) }) { picking = true }
                    if (sideways) Transport(state, active, player, index > 0, index < groups.lastIndex, { go(index - 1) }, { go(index + 1) })
                }
            }
        }
    }
    if (picking) GroupSheet(groups, index, marked, { picking = false }) { picking = false; go(it) }
}

@Composable
private fun VersionCard(label: String, file: AudioFile, files: List<AudioFile>, other: String, selection: ReviewSelection,
                        state: ListeningState, mirrored: Boolean, modifier: Modifier, listen: () -> Unit, pick: (String) -> Unit,
                        seek: (Long) -> Unit, separate: () -> Unit) {
    val marked = file.identity in selection.draft.selected
    val tied = selection.isTied(file)
    val verdict = if (tied) Verdict.Choose else if (marked) Verdict.Remove else Verdict.Keep
    val tint by animateColorAsState(when (verdict) {
        Verdict.Keep -> colors.keep.copy(alpha = if (colors.dark) .09f else .1f)
        Verdict.Remove -> colors.remove.copy(alpha = if (colors.dark) .13f else .1f)
        Verdict.Choose -> colors.open.copy(alpha = .1f)
    }.compositeOver(colors.surface), tween(220), label = "verdict")
    val current = state.uri == file.id
    val playing = current && state.wantsPlay && state.error == null
    val choices = files.filter { it.identity != other && it.identity != file.identity }

    val header: @Composable () -> Unit = {
        var expanded by remember { mutableStateOf(false) }
        Box {
            Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(colors.bg.copy(alpha = .45f))
                .clickable(enabled = choices.isNotEmpty(), onClickLabel = "Choose version $label") { expanded = true }
                .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, style = Type.stat, color = colors.accentText)
                Column(Modifier.weight(1f)) {
                    Text(file.filename, style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(file.location(), style = Type.small, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (choices.isNotEmpty()) ActionIcon(R.drawable.ic_next, size = 18.dp, tint = colors.muted,
                    modifier = Modifier.rotate(90f))
            }
            DropdownMenu(expanded, { expanded = false }, containerColor = colors.surface2, shape = MaterialTheme.shapes.medium) {
                choices.forEach { option ->
                    DropdownMenuItem(text = {
                        Column(Modifier.padding(vertical = 4.dp)) {
                            Text(option.filename, style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Measurements(listOfNotNull(option.codec, option.bitrate, option.size?.let(::fileSize)))
                        }
                    }, onClick = { expanded = false; pick(option.identity) })
                }
            }
        }
    }
    val body: @Composable ColumnScope.() -> Unit = {
        Row(Modifier.weight(1f).fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .clickable(onClickLabel = if (playing) "Pause" else "Play", role = Role.Button, onClick = listen)
            .semantics { contentDescription = (if (playing) "Pause " else "Play ") + file.filename }
            .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(file.title, style = Type.headline, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(file.codec, file.bitrate).joinToString("  ").ifEmpty { "unknown format" },
                    Modifier.padding(top = 2.dp), style = Type.stat, color = if (playing) colors.accentText else colors.text)
                Measurements(listOfNotNull(file.rate, file.depth, file.length, file.size?.let(::fileSize)), color = colors.text)
                val credit = listOfNotNull(file.name.artist, file.name.version).joinToString(", ")
                if (credit.isNotBlank()) Text(credit, style = Type.small, color = colors.accentText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val album = file.tags["Album"]
                if (!album.isNullOrBlank()) Text(album, style = Type.small, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (tied) VerdictTag(verdict, Modifier.padding(top = 4.dp))
                (if (current) state.error else null)?.let { Text(it, style = Type.small, color = colors.remove) }
                    ?: selection.reason(file)?.let {
                        Text(it.substringBefore(" · "), style = Type.small, color = colors.muted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
            }
            Box(Modifier.size(64.dp).background(if (playing) colors.accent else colors.bg.copy(alpha = .45f), CircleShape),
                contentAlignment = Alignment.Center) {
                if (playing) Levels(colors.onAccent)
                else ActionIcon(R.drawable.ic_listen_play, size = 26.dp, tint = if (current) colors.accentText else colors.text)
            }
        }
    }
    val progress: @Composable () -> Unit = {
        SeekBar(if (current) state.position else 0, if (current) state.duration else 0, current && state.ready, seek,
            Modifier.fillMaxWidth().padding(horizontal = 4.dp))
    }
    val actions: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            DecideButton(Verdict.Keep, !marked && !tied, "Keep ${file.filename}") {
                if (tied) selection.resolve(file) else if (marked) selection.toggle(file)
            }
            DecideButton(Verdict.Remove, marked, "Remove ${file.filename}") { if (!marked) selection.toggle(file) }
        }
    }
    val leave: @Composable () -> Unit = {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Row(Modifier.clip(CircleShape).clickable(onClickLabel = "Remove ${file.filename} from this group", role = Role.Button, onClick = separate)
                .heightIn(min = 40.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ActionIcon(R.drawable.ic_close, size = 14.dp, tint = colors.muted)
                Text("remove from group", style = Type.small, color = colors.muted)
            }
        }
    }
    Column(modifier.clip(MaterialTheme.shapes.large).background(tint).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (mirrored) { actions(); progress(); body(); leave(); header() } else { header(); leave(); body(); progress(); actions() }
    }
}

@Composable
private fun DecideButton(verdict: Verdict, chosen: Boolean, description: String, onClick: () -> Unit) {
    val tone = verdict.tone()
    val fill by animateColorAsState(if (chosen) tone else colors.bg.copy(alpha = .45f), tween(180), label = "decision")
    val ink by animateColorAsState(if (chosen) (if (colors.dark) colors.onAccent else Color.White) else colors.muted, tween(180), label = "decision ink")
    Row(Modifier.clip(CircleShape).background(fill)
        .clickable(role = Role.RadioButton, onClick = onClick)
        .semantics { contentDescription = description; selected = chosen; stateDescription = if (chosen) "Chosen" else "Not chosen" }
        .heightIn(min = 48.dp).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ActionIcon(verdict.icon, size = 20.dp, tint = ink)
        if (chosen) Text(verdict.label, style = Type.label, color = ink)
    }
}

/** Previous group, play or pause, next group, start the song over. */
@Composable
private fun Transport(state: ListeningState, active: AudioFile, player: ReviewPlayer, hasPrevious: Boolean, hasNext: Boolean,
                      previous: () -> Unit, next: () -> Unit, modifier: Modifier = Modifier) {
    val pausing = state.uri == active.id && state.wantsPlay
    Row(modifier.clip(CircleShape).background(colors.surface2).padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        val quiet = IconButtonDefaults.iconButtonColors(contentColor = colors.text, disabledContentColor = colors.line2)
        IconButton(previous, Modifier.size(44.dp), enabled = hasPrevious, colors = quiet) { ActionIcon(R.drawable.ic_first, "Previous group") }
        FilledIconButton({ player.toggle(active.id) }, Modifier.size(44.dp), enabled = state.uri == active.id,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.accent, contentColor = colors.onAccent)) {
            ActionIcon(if (pausing) R.drawable.ic_listen_pause else R.drawable.ic_listen_play, if (pausing) "Pause" else "Play", 20.dp)
        }
        IconButton(next, Modifier.size(44.dp), enabled = hasNext, colors = quiet) { ActionIcon(R.drawable.ic_last, "Next group") }
        IconButton({ player.seek(active.id, 0) }, Modifier.size(44.dp), enabled = state.uri == active.id && state.ready, colors = quiet) {
            ActionIcon(R.drawable.ic_scan, "Start over")
        }
    }
}

/** The group being reviewed, in the place a music app keeps what is playing. */
@Composable
private fun GroupBar(group: SongGroup, index: Int, total: Int, marked: Int, modifier: Modifier, details: () -> Unit, open: () -> Unit) {
    val fraction by animateFloatAsState((index + 1f) / total, label = "progress through groups")
    val track = colors.line
    val fill = colors.accent
    Column(modifier.clip(MaterialTheme.shapes.large).background(colors.surface2)
        .clickable(onClickLabel = "Choose another group", onClick = open)) {
        Canvas(Modifier.fillMaxWidth().height(3.dp)) {
            drawRect(track)
            drawRect(fill, size = Size(size.width * fraction, size.height))
        }
        Row(Modifier.padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(group.title, style = Type.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Measurements(listOfNotNull("%,d of %,d".format(index + 1, total), "${group.files.size} versions",
                    marked.takeIf { it > 0 }?.let { "$it marked" }))
            }
            IconButton(details) { ActionIcon(R.drawable.ic_groups, "Open the whole group", tint = colors.muted) }
            ActionIcon(R.drawable.ic_next, size = 18.dp, tint = colors.muted, modifier = Modifier.padding(end = 10.dp).rotate(-90f))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupSheet(groups: List<SongGroup>, current: Int, marked: Set<String>, dismiss: () -> Unit, choose: (Int) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(groups, query) {
        val terms = searchTerms(query)
        groups.withIndex().filter { (_, group) -> terms.isEmpty() || group.files.any { it.matchesQuery(terms) } }
    }
    val list = rememberLazyListState((if (query.isEmpty()) current - 2 else 0).coerceAtLeast(0))
    ModalBottomSheet(dismiss, containerColor = colors.surface, contentColor = colors.text,
        shape = MaterialTheme.shapes.extraLarge, dragHandle = { BottomSheetDefaults.DragHandle(color = colors.line2) }) {
        Column(Modifier.padding(horizontal = Space.gutter)) {
            SearchField(query, { query = it }, "search groups", Modifier.fillMaxWidth())
            if (shown.isEmpty()) Notice("Nothing matches “${query.trim()}”.")
            LazyColumn(state = list, contentPadding = PaddingValues(vertical = Space.lead), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                itemsIndexed(shown, key = { _, entry -> entry.index }) { _, (position, group) ->
                    val here = position == current
                    val count = group.files.count { it.identity in marked }
                    Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
                        .background(if (here) colors.accentSoft else Color.Transparent)
                        .clickable { choose(position) }.semantics { selected = here }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("%,d".format(position + 1), Modifier.widthIn(min = 28.dp), style = Type.mono, color = colors.muted)
                        Text(group.title, Modifier.weight(1f), style = Type.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(if (count > 0) "$count marked" else "${group.files.size} versions", style = Type.mono,
                            color = if (count > 0) colors.remove else colors.muted)
                    }
                }
            }
        }
    }
}

/** Three bars that move while a version plays. They hold still when the system turns animation off. */
@Composable
private fun Levels(tone: Color) {
    val context = LocalContext.current
    val still = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val heights = if (still) listOf(.5f, .9f, .65f) else {
        val motion = rememberInfiniteTransition(label = "levels")
        listOf(420, 560, 480).mapIndexed { bar, time ->
            motion.animateFloat(.3f, 1f, infiniteRepeatable(tween(time, bar * 90, LinearEasing), RepeatMode.Reverse), label = "level").value
        }
    }
    Canvas(Modifier.size(26.dp)) {
        val width = size.width / 5
        heights.forEachIndexed { bar, height ->
            val tall = size.height * height
            drawRoundRect(tone, Offset(width * (bar * 2), (size.height - tall) / 2), Size(width, tall), CornerRadius(width))
        }
    }
}
