package com.kmab.duplete

import android.app.PendingIntent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun CleanupStatus.tone(): Color = when (this) {
    CleanupStatus.Completed -> colors.keep
    CleanupStatus.Failed -> colors.remove
    CleanupStatus.Unverified -> colors.open
    CleanupStatus.Cancelled, CleanupStatus.Skipped -> colors.muted
}

private fun CleanupStatus.label() = when (this) {
    CleanupStatus.Completed -> "removed"
    CleanupStatus.Cancelled -> "cancelled"
    CleanupStatus.Skipped -> "skipped"
    CleanupStatus.Failed -> "failed"
    CleanupStatus.Unverified -> "check this file"
}

@Composable
internal fun CleanupScreen(cleanup: CleanupController, launch: (PendingIntent) -> Unit) {
    val stage = cleanup.stage
    if (stage == CleanupStage.Idle) return
    BackHandler(onBack = cleanup::dismiss)
    Page(if (stage == CleanupStage.Report) "cleanup results" else "review cleanup", cleanup::dismiss,
        if (stage == CleanupStage.Report) "Close results" else "Close cleanup") {
        when (stage) {
            CleanupStage.Checking, CleanupStage.Working -> {
                LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp), color = colors.accent, trackColor = colors.line)
                Text(if (stage == CleanupStage.Checking) "Checking that every file and its keeper are still where the scan found them…"
                    else "Waiting for Android…", Modifier.padding(vertical = 16.dp), style = Type.body, color = colors.muted)
            }
            CleanupStage.Report -> Report(cleanup)
            CleanupStage.Preview, CleanupStage.ConfirmPermanent -> Preview(cleanup, launch)
            CleanupStage.Idle -> Unit
        }
    }
}

@Composable
private fun ColumnScope.Report(cleanup: CleanupController) {
    if (cleanup.message.isNotEmpty()) Notice(cleanup.message, icon = R.drawable.ic_alert, tone = colors.open)
    val outcomes = cleanup.outcomes
    if (outcomes.isNotEmpty()) {
        Text(if (outcomes.size == 1) "1 file outcome" else "${outcomes.size} file outcomes", style = Type.title)
        val freed = outcomes.filter { it.status == CleanupStatus.Completed }.sumOf { it.item.file.size ?: 0 }
        val summary = CleanupStatus.entries.mapNotNull { status ->
            outcomes.count { it.status == status }.takeIf { it > 0 }?.let { "$it ${status.label()}" }
        } + listOfNotNull(freed.takeIf { it > 0 }?.let { "${fileSize(it)} freed" })
        Measurements(summary, Modifier.padding(top = 4.dp, bottom = 8.dp))
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.item), contentPadding = PaddingValues(vertical = Space.lead)) {
        items(outcomes, key = { it.item.file.identity }) { result ->
            Panel(Modifier.fillMaxWidth()) { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(result.status.label(), style = Type.mono, color = result.status.tone())
                Text(result.item.file.filename, style = Type.label, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(result.detail, style = Type.small)
                Text(result.item.file.location(), style = Type.small, color = colors.muted)
            } }
        }
    }
    FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PrimaryButton("done", cleanup::dismiss)
        if (cleanup.available.any { it.route != CleanupRoute.Skip }) QuietButton("review remaining files", cleanup::remaining)
    }
}

@Composable
private fun ColumnScope.Preview(cleanup: CleanupController, launch: (PendingIntent) -> Unit) {
    val available = cleanup.available
    val trash = available.filter { it.route == CleanupRoute.Trash }
    val permanent = available.filter { it.route == CleanupRoute.Permanent }
    val skipped = available.filter { it.route == CleanupRoute.Skip }
    val actionable = trash + permanent
    val known = actionable.sumOf { it.item.file.size ?: 0 }
    val unknown = actionable.count { it.item.file.size == null }
    val keepers = cleanup.keepers
    Text("${actionable.size} to remove", style = Type.display)
    Measurements(listOfNotNull(
        fileSize(known) + if (unknown > 0) " + $unknown unknown" else "",
        "${keepers.size} staying",
        skipped.size.takeIf { it > 0 }?.let { "$it can’t be removed" },
    ), Modifier.padding(top = 4.dp, bottom = 4.dp))
    if (cleanup.emptied.isNotEmpty()) {
        val names = cleanup.emptied.take(3).joinToString(", ") + if (cleanup.emptied.size > 3) " and ${cleanup.emptied.size - 3} more" else ""
        Notice("No version of $names will remain. Every file in " +
            (if (cleanup.emptied.size == 1) "that group" else "those groups") + " is marked.",
            icon = R.drawable.ic_alert, tone = colors.open)
    }
    LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Space.item), contentPadding = PaddingValues(bottom = Space.lead)) {
        section("to Android trash", trash)
        section("deleted permanently", permanent)
        section("can’t be removed", skipped, showDetail = true)
        if (keepers.isNotEmpty()) {
            item("keeping-title") { SectionTitle("staying in these groups (${keepers.size})", Modifier.padding(top = 16.dp, bottom = 4.dp)) }
            items(keepers, key = { "keep:" + it.identity }) { file ->
                Panel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ActionIcon(R.drawable.ic_check, size = 14.dp, tint = colors.keep)
                        Text(file.filename, style = Type.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(file.location(), Modifier.padding(start = 22.dp), style = Type.small, color = colors.muted)
                }
            }
        }
    }
    FlowRow(Modifier.padding(vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (trash.isNotEmpty()) PrimaryButton("move ${minOf(trash.size, 200)} to trash", { cleanup.trash(launch) }, icon = R.drawable.ic_trash)
        if (permanent.isNotEmpty()) SecondaryButton("review permanent deletion (${permanent.size})", cleanup::requestPermanent)
        QuietButton("close", cleanup::dismiss, muted = true)
    }
    if (trash.size > 200) Text("Android takes 200 files per request. The rest stay listed for the next round.",
        Modifier.padding(bottom = 8.dp), style = Type.small, color = colors.muted)
    if (cleanup.stage == CleanupStage.ConfirmPermanent) {
        AlertDialog(onDismissRequest = cleanup::dismiss, containerColor = colors.surface2,
            title = { Text(if (permanent.size == 1) "permanently delete 1 file?" else "permanently delete ${permanent.size} files?", style = Type.headline) },
            text = {
                LazyColumn {
                    item { Text("These files sit outside Android’s trash, so they are deleted straight away. This cannot be undone.",
                        Modifier.padding(bottom = 8.dp), style = Type.body) }
                    items(permanent) { check ->
                        Text(check.item.file.folder + check.item.file.filename, Modifier.padding(vertical = 5.dp), style = Type.small, color = colors.muted)
                    }
                }
            },
            confirmButton = { PrimaryButton("delete permanently", cleanup::deletePermanent, danger = true) },
            dismissButton = { QuietButton("cancel", cleanup::dismiss, muted = true) })
    }
}

private fun LazyListScope.section(title: String, checks: List<CleanupCheck>, showDetail: Boolean = false) {
    if (checks.isEmpty()) return
    item("title:$title") {
        SectionTitle("$title (${checks.size})", Modifier.padding(top = 16.dp, bottom = 4.dp))
    }
    items(checks, key = { it.item.file.identity }) { check ->
        val file = check.item.file
        Panel(Modifier.fillMaxWidth(), padding = PaddingValues(horizontal = 16.dp, vertical = 12.dp)) { Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(file.filename, style = Type.label, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(file.location(), style = Type.small, color = colors.muted)
            if (showDetail) Text(check.detail, style = Type.small, color = colors.open)
            else Measurements(listOfNotNull(file.codec, file.bitrate, file.size?.let(::fileSize)))
        } }
    }
}
