package com.kmab.duplete

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class ScanDirectory(val id: String, val path: String)

/** A provider may expose one directory under several parents, including its own descendants. */
internal suspend fun walkDirectories(
    root: ScanDirectory,
    read: suspend (ScanDirectory, (ScanDirectory) -> Unit) -> Unit,
) {
    val pending = ArrayDeque<ScanDirectory>()
    val seen = hashSetOf(root.id)
    pending.add(root)
    while (pending.isNotEmpty()) {
        currentCoroutineContext().ensureActive()
        read(pending.removeFirst()) { child ->
            if (seen.add(child.id)) pending.add(child)
        }
    }
}
