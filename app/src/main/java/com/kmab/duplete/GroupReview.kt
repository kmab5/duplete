package com.kmab.duplete

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Shown when a saved screen points at something a rescan or cleanup has since removed. */
@Composable
internal fun MissingPage(title: String, message: String, back: () -> Unit) {
    var waited by remember { mutableStateOf(false) }
    // A restored library needs a moment to regroup. Stay quiet until it has had one.
    LaunchedEffect(Unit) { kotlinx.coroutines.delay(1500); waited = true }
    Page(title, back) {
        if (waited) {
            Notice(message)
            SecondaryButton("go back", back)
        }
    }
}

@Composable
internal fun GroupPage(group: SongGroup, player: ReviewPlayer, selection: ReviewSelection, cleanup: () -> Unit,
                       inspect: (AudioFile) -> Unit, separate: (String) -> Unit, edit: () -> Unit, compare: () -> Unit,
                       back: () -> Unit) {
    val playback = rememberListPlayback(player, group.files)
    Page(group.title, back, actions = { QuietButton("edit group", edit) }) {
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(Space.item)) {
            item("summary") {
                Column(Modifier.padding(bottom = Space.item), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (group.manual) Text("You grouped these files yourself.", style = Type.small, color = colors.accentText)
                    Panel(Modifier.fillMaxWidth()) { ChoicePanel(remember(group) { listOf(group) }, selection, cleanup) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("${group.files.size} versions", Modifier.weight(1f))
                        SecondaryButton("compare versions", compare, icon = R.drawable.ic_compare)
                    }
                }
            }
            items(group.files, key = { it.identity }) { file ->
                VersionRow(file, group.reasons[file.identity], playback, selection, { inspect(file) }, { separate(file.identity) }, Modifier.animateItem())
            }
        }
    }
}

@Composable
private fun VersionRow(file: AudioFile, reason: String?, playback: ListPlayback, selection: ReviewSelection,
                       inspect: () -> Unit, separate: () -> Unit, modifier: Modifier = Modifier) {
    val marked = file.identity in selection.draft.selected
    val verdict = if (selection.isTied(file)) Verdict.Choose else if (marked) Verdict.Remove else Verdict.Keep
    val rail by animateColorAsState(verdict.tone(), label = "verdict")
    Column(modifier.fillMaxWidth().background(colors.surface, MaterialTheme.shapes.large)
        .drawBehind { drawRoundRect(rail, Offset(0f, 20.dp.toPx()), Size(4.dp.toPx(), size.height - 40.dp.toPx()),
            androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())) }
        .padding(start = 20.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ListPlayButton(playback, file)
            Column(Modifier.weight(1f)) {
                Text(file.filename, style = Type.title, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val credit = listOfNotNull(file.name.artist, file.name.version).joinToString(", ")
                if (credit.isNotBlank()) Text(credit, style = Type.small, color = colors.accentText)
            }
        }
        ListPlaybackProgress(playback, file)
        Measurements(file.measurements(), Modifier.padding(top = 14.dp), colors.text)
        Text(if (file.folder.isBlank() || file.source == "Device audio") file.location() else file.folder + "\nfrom " + file.source,
            Modifier.padding(top = 4.dp), style = Type.small, color = colors.muted)
        if (reason != null) {
            Text("why it matched", Modifier.padding(top = 14.dp, bottom = 2.dp), style = Type.small, color = colors.muted)
            Evidence(reason, style = Type.small)
        }
        FileChoice(file, selection, Modifier.padding(top = 16.dp))
        Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            QuietButton("file details", inspect, Modifier.offset(x = (-12).dp))
            QuietButton("separate file", separate, muted = true)
        }
    }
}

@Composable
internal fun ComparePage(group: SongGroup, player: ReviewPlayer, selection: ReviewSelection, back: () -> Unit) {
    var firstId by rememberSaveable { mutableStateOf(group.files[0].identity) }
    var secondId by rememberSaveable { mutableStateOf(group.files[1].identity) }
    var differences by rememberSaveable { mutableStateOf(false) }
    val first = group.files.find { it.identity == firstId } ?: group.files.first()
    val second = group.files.find { it.identity == secondId && it != first } ?: group.files.first { it != first }
    BindListeningFiles(player, first, second)
    val a = remember(first) { first.comparisonFields() }
    val b = remember(second) { second.comparisonFields() }
    Page("compare versions", back) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.item), contentPadding = PaddingValues(bottom = 24.dp)) {
            item("pickers") {
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    VersionPicker("A", first, group.files, second.identity, Modifier.weight(1f).fillMaxHeight()) { firstId = it }
                    VersionPicker("B", second, group.files, first.identity, Modifier.weight(1f).fillMaxHeight()) { secondId = it }
                }
            }
            item("evidence") {
                Column(Modifier.padding(vertical = Space.lead), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SectionTitle("why these versions match")
                    Evidence(remember(first, second, group.manual) { pairEvidence(first, second, group.manual) })
                }
            }
            item("listening") { ListeningControls(player, first, second) }
            item("choices") {
                Column(Modifier.padding(vertical = Space.lead), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitle("cleanup selection")
                    for ((label, file) in listOf("A" to first, "B" to second)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(label, Modifier.padding(top = 11.dp).width(16.dp), style = Type.stat, color = colors.accentText)
                            FileChoice(file, selection, Modifier.weight(1f))
                        }
                    }
                }
            }
            item("fields") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("details", Modifier.weight(1f))
                    Choice(differences, "differences only") { differences = !differences }
                }
            }
            val fields = (a.keys + b.keys).filter { !differences || a[it] != b[it] }
            if (fields.isEmpty()) item { Notice("Every displayed field matches.") }
            items(fields, key = { it }) { field ->
                val differs = a[field] != b[field]
                Column(Modifier.fillMaxWidth().background(if (differs) colors.surface else androidx.compose.ui.graphics.Color.Transparent,
                    MaterialTheme.shapes.medium).padding(horizontal = 14.dp, vertical = 10.dp)) {
                    Text(field.lowercase(), style = Type.small, color = if (differs) colors.accentText else colors.muted)
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (value in listOf(a[field], b[field])) {
                            Text(value ?: "unknown", Modifier.weight(1f), style = Type.body,
                                fontWeight = if (differs) FontWeight.Medium else FontWeight.Normal,
                                color = if (value == null || !differs) colors.muted else colors.text)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VersionPicker(label: String, current: AudioFile, files: List<AudioFile>, other: String, modifier: Modifier,
                          select: (String) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val choices = files.filter { it.identity != other }
    Column(modifier.background(colors.surface, MaterialTheme.shapes.large)
        .clickable(enabled = choices.size > 1, onClickLabel = "Choose version $label") { expanded = true }.padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("version $label", Modifier.weight(1f), style = Type.mono, color = colors.accentText)
            if (choices.size > 1) ActionIcon(R.drawable.ic_next, size = 14.dp, tint = colors.muted)
        }
        Text(current.filename, Modifier.padding(top = 4.dp), style = Type.label, maxLines = 3, overflow = TextOverflow.Ellipsis)
        Measurements(listOfNotNull(current.codec, current.bitrate), Modifier.padding(top = 4.dp))
    }
    if (expanded) AlertDialog(onDismissRequest = { expanded = false }, containerColor = colors.surface2,
        title = { Text("choose version $label", style = Type.headline) }, text = {
        LazyColumn { items(choices, key = { it.identity }) { file ->
            Row(Modifier.fillMaxWidth().selectable(file.identity == current.identity, role = Role.RadioButton) {
                select(file.identity)
                expanded = false
            }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                RadioButton(file.identity == current.identity, onClick = null,
                    colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.muted))
                Column {
                    Text(file.filename, style = Type.body)
                    Text(file.location(), style = Type.small, color = colors.muted)
                    Measurements(file.measurements())
                }
            }
        } }
    }, confirmButton = { QuietButton("cancel", { expanded = false }) })
}

@Composable
internal fun GroupEditor(files: List<AudioFile>, initial: Set<String>, save: (Set<String>, Set<String>) -> Unit, back: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf(ArrayList(initial)) }
    val selected = remember(picked) { picked.toSet() }
    val shown = remember(files, initial, query) {
        val term = query.trim()
        if (term.isEmpty()) files.sortedByDescending { it.identity in initial } else files.filter {
            listOf(it.title, it.filename, it.name.artist.orEmpty(), it.folder).any { value -> value.contains(term, true) }
        }
    }
    Page("edit group", back, "Cancel group edits") {
        SearchField(query, { query = it }, "find a file or artist", Modifier.fillMaxWidth())
        Text(if (selected.size < 2) "Pick at least two files that are versions of one song."
            else "${selected.size} files will be grouped as one song.", Modifier.padding(vertical = 10.dp),
            style = Type.small, color = colors.muted)
        LazyColumn(Modifier.weight(1f)) {
            if (shown.isEmpty()) item { Notice("No file matches “${query.trim()}”.") }
            items(shown, key = { it.identity }) { file ->
                val checked = file.identity in selected
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(checked, role = Role.Checkbox) {
                    picked = ArrayList(if (checked) selected - file.identity else selected + file.identity)
                }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Checkbox(checked, null, colors = CheckboxDefaults.colors(checkedColor = colors.accent,
                        checkmarkColor = colors.onAccent, uncheckedColor = colors.muted))
                    Column {
                        Text(file.title, style = Type.body, fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal)
                        Text(file.folder + file.filename, style = Type.small, color = colors.muted)
                    }
                }
            }
        }
        PrimaryButton("save group", { save(selected, initial - selected) }, Modifier.fillMaxWidth().padding(vertical = 12.dp),
            enabled = selected.size >= 2)
    }
}
