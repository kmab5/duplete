package com.kmab.duplete

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import kotlinx.coroutines.launch

internal enum class Destination(val title: String, val icon: Int) {
    Library("Library", R.drawable.ic_library), Groups("Groups", R.drawable.ic_groups), Audio("Audio", R.drawable.ic_note)
}

@Composable
internal fun LibraryBrowse(groupsTab: Boolean, files: List<AudioFile>, groups: List<SongGroup>,
                           settings: LibrarySettings, openFile: (AudioFile) -> Unit, openGroup: (SongGroup) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf("All") }
    var requested by rememberSaveable { mutableIntStateOf(0) }
    val terms = remember(query) { searchTerms(query) }
    val matchingFiles = remember(files, terms, groupsTab) {
        if (groupsTab) emptyList() else if (terms.isEmpty()) files else files.filter { it.matchesQuery(terms) }
    }
    val matchingGroups = remember(groups, query, filter, groupsTab) {
        if (!groupsTab) emptyList() else groups.filter { group ->
            (terms.isEmpty() || group.files.any { it.matchesQuery(terms) }) && when (filter) {
                "Exact copies" -> group.files.mapNotNull { it.digest }.let { it.size > it.distinct().size }
                "Edited" -> group.manual
                else -> true
            }
        }
    }
    val page = BrowsePage(if (groupsTab) matchingGroups.size else matchingFiles.size, requested, settings.pageSize)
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
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, { query = it; requested = 0; scope.launch { list.scrollToItem(0) } },
            modifier = Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(if (groupsTab) "Search groups" else "Search audio") },
            leadingIcon = { ActionIcon(R.drawable.ic_search) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = ""; requested = 0 }) { ActionIcon(R.drawable.ic_remove, "Clear search") } })
        if (groupsTab) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Exact copies", "Edited").forEach { option ->
                FilterChip(filter == option, { filter = option; requested = 0; scope.launch { list.scrollToItem(0) } }, { Text(option) })
            }
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (page.total == 0) "0 results" else "${page.start + 1}–${page.end} of ${page.total}",
                Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            if (page.last > 0) {
                IconButton({ requested = page.index - 1; scope.launch { list.scrollToItem(0) } }, enabled = page.index > 0) {
                    ActionIcon(R.drawable.ic_prev, "Previous page")
                }
                IconButton({ requested = page.index + 1; scope.launch { list.scrollToItem(0) } }, enabled = page.index < page.last) {
                    ActionIcon(R.drawable.ic_next, "Next page")
                }
            }
        }
        if (page.total == 0) Text(when {
            query.isNotBlank() -> "No matches for this search."
            groupsTab && filter != "All" -> "No groups match this filter."
            groupsTab -> "No song groups found in the scanned sources."
            else -> "Scan a source from Library to see its audio."
        }, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            } else items(matchingFiles.subList(page.start, page.end), key = { it.id }) { file ->
                Row(Modifier.fillMaxWidth().animateItem().clickable { openFile(file) }
                    .padding(vertical = if (settings.compact) 7.dp else 14.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (!settings.compact) Box(Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(10.dp)).padding(9.dp)) { ActionIcon(R.drawable.ic_note) }
                    Column(Modifier.weight(1f)) {
                        Text(file.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (settings.showArtist) file.name.artist?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                        Text(if (settings.showFolder) file.folder + file.filename else file.filename, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    ActionIcon(R.drawable.ic_next)
                }
                HorizontalDivider()
            }
        }
        if (page.total > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ requested = 0; pendingJump = 0 }, enabled = page.index > 0 || list.canScrollBackward) { Text("Top") }
            TextButton({ requested = page.last; pendingJump = Int.MAX_VALUE }, enabled = page.index < page.last || list.canScrollForward) { Text("Bottom") }
        }
    }
}
