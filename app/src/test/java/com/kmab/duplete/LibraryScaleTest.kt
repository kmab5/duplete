package com.kmab.duplete

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.system.measureTimeMillis

class LibraryScaleTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun largeScanHashesDistinctCopiesAndRestoresEverySavedRow() = runBlocking {
        val tracks = (0 until 4096).map { n ->
            AudioFile("content://fixture/$n", "Song $n", "take-$n.mp3", "Music/", "Artist ${n % 73}",
                tags = mapOf("Duration (ms)" to "191000", "Codec" to "audio/mpeg"),
                size = if (n < 1024) 8192L else (8192L + n), modified = 1)
        }
        val bytes = ByteArray(8192) { (it % 239).toByte() }
        var streams = 0
        lateinit var checked: List<AudioFile>
        val hashMs = measureTimeMillis {
            checked = verifyCopies(tracks, { _, _ -> }) { streams++; bytes.inputStream() }
        }
        assertEquals(1024, streams)
        assertEquals(1, checked.take(1024).map { it.digest }.distinct().size)
        assertNotNull(checked.first().digest)
        assertTrue(checked.drop(1024).all { it.digest == null })
        val scope = SnapshotScope("test", true, true, emptyMap())
        val snapshot = LibrarySnapshot(File(temp.root, "snapshot"))
        val library = LibraryState.Results(checked, emptyList())
        val writeMs = measureTimeMillis { snapshot.write(scope, library) }
        val readMs = measureTimeMillis { assertEquals(library, snapshot.read(scope)) }
        println("4096 tracks, 1024 byte comparisons: hash ${hashMs}ms, snapshot write ${writeMs}ms, restore and compare ${readMs}ms")
    }
}
