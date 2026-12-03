package com.kmab.duplete

import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DirectoryWalkTest {
    @Test fun readsNestedAndSharedDirectoriesOnceEvenWhenProviderHasCycles() = runBlocking {
        val children = mapOf("root" to listOf("a", "b"), "a" to listOf("root", "shared"), "b" to listOf("shared"))
        val paths = mutableListOf<String>()
        walkDirectories(ScanDirectory("root", "Music/")) { directory, enqueue ->
            paths += directory.path
            children[directory.id].orEmpty().forEach { enqueue(ScanDirectory(it, directory.path + it + "/")) }
        }
        assertEquals(listOf("Music/", "Music/a/", "Music/b/", "Music/a/shared/"), paths)
    }

    @Test fun cancellationStopsTraversalAndTheNextScanStartsFresh() = runBlocking {
        val root = ScanDirectory("root", "Music/")
        val child = ScanDirectory("child", "Music/child/")
        val visited = mutableListOf<String>()
        val job = launch {
            walkDirectories(root) { dir, enqueue ->
                visited += dir.id
                enqueue(child)
                cancel()
            }
        }
        job.join()
        assertTrue(job.isCancelled)
        assertEquals(listOf("root"), visited)
        walkDirectories(root) { dir, enqueue ->
            visited += dir.id
            if (dir == root) enqueue(child)
        }
        assertEquals(listOf("root", "root", "child"), visited)
    }
}
