package com.kmab.duplete

import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LibrarySnapshotTest {
    @get:Rule val folder = TemporaryFolder()
    private val file get() = File(folder.root, "library.snapshot")
    private val scope = SnapshotScope("revision", true, true,
        mapOf("content://example/tree/music" to true, "content://example/file/2" to false))
    private val audio = AudioFile("content://audio/1", "Nairobi 雨", "🎵.flac", "Music/", "Musician",
        mapOf("Publisher" to "Example", "Title" to "Nairobi 雨"), 6_000_000_000L, 123, "physical/1", "Music", "digest")
    private val results = LibraryState.Results(listOf(audio, AudioFile("2", null, "raw.mp3", "", null)), listOf("Offline source"), completedAt = 1_780_000_000_000L)

    @Test fun freshReaderRestoresAllMetadataAndUnavailableSources() {
        LibrarySnapshot(file).write(scope, results)
        assertEquals(results, LibrarySnapshot(file).read(scope))
    }

    @Test fun successfulEmptyScanReplacesPreviousLibrary() {
        val empty = LibraryState.Results(emptyList(), emptyList())
        LibrarySnapshot(file).write(scope, results)
        LibrarySnapshot(file).write(scope, empty)
        assertEquals(empty, LibrarySnapshot(file).read(scope))
    }

    @Test fun mismatchingPermissionsSourcesOrSettingsCannotRestoreFiles() {
        val snapshot = LibrarySnapshot(file)
        snapshot.write(scope, results)
        for (changed in listOf(scope.copy(revision = "different"), scope.copy(device = false),
            scope.copy(nested = false), scope.copy(sourceGrants = emptyMap()),
            scope.copy(sourceGrants = scope.sourceGrants.mapValues { false }))) {
            assertNull(snapshot.read(changed))
        }
    }

    @Test fun cancellationDuringSaveKeepsPreviousSnapshot() {
        val snapshot = LibrarySnapshot(file)
        snapshot.write(scope, results)
        try {
            var checks = 0
            snapshot.write(scope, results.copy(files = listOf(audio.copy(filename = "other")))) {
                if (++checks == 3) throw CancellationException()
            }
            throw AssertionError("Write should have stopped")
        } catch (_: CancellationException) {
            assertEquals(results, snapshot.read(scope))
            assertEquals(listOf(file), folder.root.listFiles().orEmpty().toList())
        }
    }

    @Test fun missingDamagedAndUnknownFormatsAreCacheMisses() {
        val snapshot = LibrarySnapshot(file)
        assertNull(snapshot.read(scope))
        snapshot.write(scope, results)
        RandomAccessFile(file, "rw").use { it.setLength(it.length() - 5) }
        assertNull(snapshot.read(scope))
        snapshot.write(scope, results)
        RandomAccessFile(file, "rw").use { it.seek(4); it.writeInt(99) }
        assertNull(snapshot.read(scope))
    }
}
