package com.kmab.duplete

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class Destination(val title: String, val icon: Int) {
    Library("library", R.drawable.ic_library), Review("review", R.drawable.ic_compare), Groups("groups", R.drawable.ic_groups), Audio("files", R.drawable.ic_note)
}

internal data class BrowseMatches(val files: List<AudioFile> = emptyList(), val groups: List<SongGroup> = emptyList())

internal val groupFilters = listOf("All", "Marked", "Exact copies", "Edited")

internal suspend fun searchBrowsePage(files: List<AudioFile>, groups: List<SongGroup>, groupsTab: Boolean,
                                      terms: List<String>, filter: String, marked: Set<String> = emptySet()): BrowseMatches =
    withContext(Dispatchers.Default) {
    val context = currentCoroutineContext()
    if (!groupsTab) return@withContext BrowseMatches(files = files.filter {
        context.ensureActive()
        it.matchesQuery(terms)
    })
    BrowseMatches(groups = groups.filter { group ->
        context.ensureActive()
        val included = when (filter) {
            "Edited" -> group.manual
            "Marked" -> group.files.any { it.identity in marked }
            "Exact copies" -> {
                val seen = HashSet<String>()
                group.files.any { file ->
                    context.ensureActive()
                    file.digest?.let { !seen.add(it) } == true
                }
            }
            else -> true
        }
        included && (terms.isEmpty() || group.files.any {
            context.ensureActive()
            it.matchesQuery(terms)
        })
    })
}

@Composable
internal fun LibraryBrowse(groupsTab: Boolean, files: List<AudioFile>, groups: List<SongGroup>,
                           settings: LibrarySettings, player: ReviewPlayer, selection: ReviewSelection,
                           openFile: (AudioFile) -> Unit, openGroup: (SongGroup) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var requested by rememberSaveable { mutableIntStateOf(0) }
    val terms = remember(query) { searchTerms(query) }
    val search = terms.isNotEmpty() || (groupsTab && filter != "All")
    val marked = selection.draft.selected
    val markedFilter = if (groupsTab && filter == "Marked") marked else emptySet()
    val request = remember(files, groups, terms, filter, groupsTab, markedFilter) { Any() }
    val matches = if (!search) BrowseMatches(files, groups) else key(request) {
        val result by produceState<BrowseMatches?>(null) {
            value = searchBrowsePage(files, groups, groupsTab, terms, filter, markedFilter)
        }
        result
    }
    val matchingFiles = matches?.files.orEmpty()
    val matchingGroups = matches?.groups.orEmpty()
    val page = BrowsePage(if (groupsTab) matchingGroups.size else matchingFiles.size, requested, settings.pageSize)
    val pageFiles = if (groupsTab) emptyList() else matchingFiles.subList(page.start, page.end)
    val playback = rememberListPlayback(player, pageFiles)
    val list = rememberLazyListState()
    var pendingJump by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(page.index, pendingJump) {
        pendingJump?.let {
            list.scrollToItem(it.coerceIn(0, (page.end - page.start - 1).coerceAtLeast(0)))
            pendingJump = null
        }
    }
    val scope = rememberCoroutineScope()
    val thumb = colors.accent
    fun restart() { requested = 0; scope.launch { list.scrollToItem(0) } }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 320.dp
        Column(Modifier.fillMaxSize().padding(top = if (short) 2.dp else 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SearchField(query, { query = it; restart() }, if (groupsTab) "search groups" else "search files", Modifier.weight(1f))
                if (groupsTab && short) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        QuietButton(if (filter == "All") "filters" else filter.lowercase(), { expanded = true })
                        DropdownMenu(expanded, { expanded = false }, containerColor = colors.surface2) {
                            groupFilters.forEach { option ->
                                DropdownMenuItem(text = { Text(option.lowercase(), style = Type.body) }, onClick = {
                                    filter = option; requested = 0; pendingJump = 0; expanded = false
                                })
                            }
                        }
                    }
                }
            }
            if (groupsTab && !short) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = Space.item),
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                groupFilters.forEach { option -> Choice(filter == option, option.lowercase()) { filter = option; restart() } }
            }
            if (page.total == 0) Notice(when {
                matches == null -> "Searching…"
                query.isNotBlank() -> "Nothing matches “${query.trim()}”. Try the artist, a folder or part of the filename."
                groupsTab && filter == "Marked" -> "No group has a file marked for cleanup."
                groupsTab && filter != "All" -> "No groups match this filter."
                groupsTab && files.isEmpty() -> "Scan your library first. Songs with more than one version appear here."
                groupsTab -> "No song has more than one version in the scanned sources."
                else -> "Scan a source from the library tab to list its audio."
            })
            LazyColumn(state = list, verticalArrangement = Arrangement.spacedBy(Space.item),
                contentPadding = PaddingValues(top = Space.lead, bottom = Space.lead), modifier = Modifier.weight(1f).fillMaxWidth().drawWithContent {
                drawContent()
                val info = list.layoutInfo
                val count = info.totalItemsCount
                if (count > 0 && (list.canScrollForward || list.canScrollBackward)) {
                    val visible = info.visibleItemsInfo.size
                    val height = (size.height * visible / count).coerceIn(24.dp.toPx().coerceAtMost(size.height), size.height)
                    val fraction = list.firstVisibleItemIndex.toFloat() / (count - visible).coerceAtLeast(1)
                    drawRoundRect(thumb.copy(alpha = .7f), Offset(size.width - 3.dp.toPx(), (size.height - height) * fraction.coerceIn(0f, 1f)),
                        Size(3.dp.toPx(), height), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
                }
            }) {
                if (groupsTab) items(matchingGroups.subList(page.start, page.end), key = { it.files.first().identity }) { group ->
                    GroupRow(group, group.files.count { it.identity in marked }, settings.compact, Modifier.animateItem().padding(end = 8.dp)) { openGroup(group) }
                } else items(pageFiles, key = { it.id }) { file ->
                    Panel(Modifier.fillMaxWidth().animateItem().padding(end = 8.dp), { openFile(file) }, "Open file details",
                        PaddingValues(horizontal = 14.dp, vertical = if (settings.compact) 8.dp else 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        ListPlayButton(playback, file)
                        Column(Modifier.weight(1f)) {
                            Text(file.title, style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (settings.showArtist) file.name.artist?.let {
                                Text(it, style = Type.small, color = colors.accentText, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(if (settings.showFolder) file.folder + file.filename else file.filename, style = Type.small,
                                color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            ListPlaybackProgress(playback, file)
                        }
                    } }
                }
            }
            if (page.total > 0) {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("%,d–%,d of %,d".format(page.start + 1, page.end, page.total), Modifier.weight(1f),
                        style = Type.mono, color = colors.muted)
                    if (page.total > 1) {
                        IconButton({ requested = 0; pendingJump = 0 }, enabled = page.index > 0 || list.canScrollBackward) { ActionIcon(R.drawable.ic_first, "Top") }
                        if (page.last > 0) {
                            IconButton({ requested = page.index - 1; pendingJump = 0 }, enabled = page.index > 0) { ActionIcon(R.drawable.ic_prev, "Previous page") }
                            IconButton({ requested = page.index + 1; pendingJump = 0 }, enabled = page.index < page.last) { ActionIcon(R.drawable.ic_next, "Next page") }
                        }
                        IconButton({ requested = page.last; pendingJump = Int.MAX_VALUE }, enabled = page.index < page.last || list.canScrollForward) { ActionIcon(R.drawable.ic_last, "Bottom") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun GroupRow(group: SongGroup, marked: Int, compact: Boolean, modifier: Modifier = Modifier, open: () -> Unit) {
    Panel(modifier.fillMaxWidth(), open, "Review versions", PaddingValues(horizontal = 18.dp, vertical = if (compact) 10.dp else 16.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(group.title, style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val artists = remember(group) { group.files.mapNotNull { it.name.artist }.distinct().take(3).joinToString(", ") }
            Text(artists.ifBlank { group.reasons.values.firstOrNull().orEmpty() }, style = Type.small, color = colors.muted,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (group.manual) Text("grouped by you", style = Type.small, color = colors.accentText)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${group.files.size} versions", style = Type.mono, color = colors.text)
            if (marked > 0) Text("$marked marked", style = Type.mono, color = colors.remove)
        }
    } }
}
