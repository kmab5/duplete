package com.kmab.duplete

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.horizontalScroll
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
    Library("Library", R.drawable.ic_library), Groups("Groups", R.drawable.ic_groups), Audio("Audio", R.drawable.ic_note)
}

internal data class BrowseMatches(val files: List<AudioFile> = emptyList(), val groups: List<SongGroup> = emptyList())

internal suspend fun searchBrowsePage(files: List<AudioFile>, groups: List<SongGroup>, groupsTab: Boolean,
                                      terms: List<String>, filter: String): BrowseMatches = withContext(Dispatchers.Default) {
    val context = currentCoroutineContext()
    if (!groupsTab) return@withContext BrowseMatches(files = files.filter {
        context.ensureActive()
        it.matchesQuery(terms)
    })
    BrowseMatches(groups = groups.filter { group ->
        context.ensureActive()
        val included = when (filter) {
            "Edited" -> group.manual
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
                           settings: LibrarySettings, player: ReviewPlayer, openFile: (AudioFile) -> Unit, openGroup: (SongGroup) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var requested by rememberSaveable { mutableIntStateOf(0) }
    val terms = remember(query) { searchTerms(query) }
    val search = terms.isNotEmpty() || (groupsTab && filter != "All")
    val request = remember(files, groups, terms, filter, groupsTab) { Any() }
    val matches = if (!search) BrowseMatches(files, groups) else key(request) {
        val result by produceState<BrowseMatches?>(null) {
            value = searchBrowsePage(files, groups, groupsTab, terms, filter)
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
    val thumb = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactHeight = maxHeight < 320.dp
        Column(Modifier.fillMaxSize().padding(top = if (compactHeight) 2.dp else 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it; requested = 0; scope.launch { list.scrollToItem(0) } },
                    modifier = Modifier.weight(1f), singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    placeholder = { Text(if (groupsTab) "Search groups" else "Search audio") },
                    colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = MaterialTheme.colorScheme.surface,
                        unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant),
                    leadingIcon = { ActionIcon(R.drawable.ic_search) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton({ query = ""; requested = 0 }) { ActionIcon(R.drawable.ic_remove, "Clear search") } })
                if (groupsTab && compactHeight) {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        TextButton({ expanded = true }) { Text(if (filter == "All") "Filters" else filter) }
                        DropdownMenu(expanded, { expanded = false }) {
                            listOf("All", "Exact copies", "Edited").forEach { option ->
                                DropdownMenuItem(text = { Text(option) }, onClick = {
                                    filter = option; requested = 0; pendingJump = 0; expanded = false
                                })
                            }
                        }
                    }
                }
            }
            if (groupsTab && !compactHeight) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("All", "Exact copies", "Edited").forEach { option ->
                    FilterChip(filter == option, { filter = option; requested = 0; scope.launch { list.scrollToItem(0) } }, { Text(option) })
                }
            }
            if (page.total == 0) Text(when {
                matches == null -> "Searching…"
                query.isNotBlank() -> "No matches for this search."
                groupsTab && filter != "All" -> "No groups match this filter."
                groupsTab -> "No song groups found in the scanned sources."
                else -> "Scan a source from Library to see its audio."
            }, Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(state = list, modifier = Modifier.weight(1f).fillMaxWidth().drawWithContent {
                drawContent()
                val info = list.layoutInfo
                val count = info.totalItemsCount
                if (count > 0 && (list.canScrollForward || list.canScrollBackward)) {
                    val visible = info.visibleItemsInfo.size
                    val height = (size.height * visible / count).coerceIn(0f, size.height)
                    val fraction = list.firstVisibleItemIndex.toFloat() / (count - visible).coerceAtLeast(1)
                    drawRect(thumb.copy(alpha = .7f), Offset(size.width - 3.dp.toPx(), (size.height-height)*fraction.coerceIn(0f,1f)), Size(3.dp.toPx(), height))
                }
            }) {
                if (groupsTab) items(matchingGroups.subList(page.start, page.end), key = { it.files.first().identity }) { group ->
                    GroupRow(group) { openGroup(group) }
                } else items(pageFiles, key = { it.id }) { file ->
                    Row(Modifier.fillMaxWidth().animateItem().clickable(onClickLabel = "Open file details") { openFile(file) }
                        .padding(vertical = if (settings.compact) 7.dp else 14.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        ListPlayButton(playback, file)
                        Column(Modifier.weight(1f)) {
                            Text(file.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (settings.showArtist) file.name.artist?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                            Text(if (settings.showFolder) file.folder + file.filename else file.filename, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            ListPlaybackError(playback, file)
                        }
                        ActionIcon(R.drawable.ic_next)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (page.total > 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${page.start + 1}–${page.end} of ${page.total}", Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
