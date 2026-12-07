package com.kmab.duplete

import android.app.PendingIntent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun CleanupScreen(cleanup: CleanupController, launch: (PendingIntent) -> Unit) {
    val stage = cleanup.stage
    if (stage == CleanupStage.Idle) return
    ReviewPage(cleanup::dismiss) {
        ReviewHeader(if (stage == CleanupStage.Report) "Cleanup results" else "Review cleanup", cleanup::dismiss)
        when (stage) {
            CleanupStage.Checking, CleanupStage.Working -> {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(if (stage == CleanupStage.Checking) "Checking locations and keepers…" else "Waiting for Android…",
                    Modifier.padding(vertical = 16.dp))
            }
            CleanupStage.Report -> {
                if (cleanup.message.isNotEmpty()) Text(cleanup.message)
                Text(if (cleanup.outcomes.size == 1) "1 file outcome" else "${cleanup.outcomes.size} file outcomes", Modifier.padding(vertical = 12.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(cleanup.outcomes, key = { it.item.file.identity }) { result ->
                        ListItem(headlineContent = { Text(result.item.file.filename) },
                            supportingContent = { Text("${result.status} · ${result.detail}\n${result.item.file.folder}") })
                    }
                }
                Row {
                    Button(cleanup::dismiss) { Text("Done") }
                    if (cleanup.available.any { it.route != CleanupRoute.Skip })
                        TextButton(cleanup::remaining) { Text("Review remaining files") }
                }
            }
            CleanupStage.Preview, CleanupStage.ConfirmPermanent -> {
                val available = cleanup.available
                val trash = available.count { it.route == CleanupRoute.Trash }
                val permanent = available.count { it.route == CleanupRoute.Permanent }
                val known = available.sumOf { it.item.file.size ?: 0 }
                val unknown = available.count { it.item.file.size == null }
                val keepers = cleanup.keepers
                Text("${available.size} marked · %,d bytes".format(known) + if (unknown > 0) " + $unknown unknown sizes" else "",
                    Modifier.padding(vertical = 12.dp))
                LazyColumn(Modifier.weight(1f)) {
                    items(available, key = { it.item.file.identity }) { check ->
                        val file = check.item.file
                        ListItem(headlineContent = { Text(file.filename) }, supportingContent = {
                            Text("${check.route} · ${check.detail}\n${file.folder.ifBlank { file.source }}")
                        })
                    }
                    item { ReviewSectionTitle("Keeping in affected groups (${keepers.size})") }
                    items(keepers, key = { "keep:" + it.identity }) { file ->
                        ListItem(headlineContent = { Text(file.filename) }, supportingContent = { Text(file.folder.ifBlank { file.source }) })
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trash > 0) Button({ cleanup.trash(launch) }) { Text("Move ${minOf(trash, 200)} to trash") }
                    if (permanent > 0) OutlinedButton(cleanup::requestPermanent) { Text("Review permanent deletion ($permanent)") }
                    TextButton(cleanup::dismiss) { Text("Close") }
                }
                if (stage == CleanupStage.ConfirmPermanent) {
                    AlertDialog(onDismissRequest = cleanup::dismiss, title = { Text("Permanently delete $permanent files?") },
                        text = {
                            LazyColumn {
                                item { Text("These provider files bypass trash. This action cannot be undone.") }
                                items(available.filter { it.route == CleanupRoute.Permanent }) { check ->
                                    Text(check.item.file.folder + check.item.file.filename, Modifier.padding(vertical = 6.dp))
                                }
                            }
                        },
                        confirmButton = { Button(cleanup::deletePermanent, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) { Text("Delete permanently") } },
                        dismissButton = { TextButton(cleanup::dismiss) { Text("Cancel") } })
                }
            }
            CleanupStage.Idle -> Unit
        }
    }
}
