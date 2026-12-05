package com.kmab.duplete

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal data class SnapshotScope(
    val revision: String,
    val device: Boolean,
    val nested: Boolean,
    val sourceGrants: Map<String, Boolean>,
)

/** Stable on-disk schema, independent of Kotlin class names and R8 mappings. */
internal class LibrarySnapshot(private val file: File) {
    fun read(scope: SnapshotScope, checkActive: () -> Unit = {}): LibraryState.Results? {
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                with(input) {
                    if (readInt() != MAGIC || readInt() != VERSION) return null
                    val storedScope = SnapshotScope(string(), readBoolean(), readBoolean(), buildMap {
                        repeat(readCount()) { put(string(), readBoolean()) }
                    })
                    if (storedScope != scope) return null
                    val completedAt = optionalLong()
                    val unavailable = buildList { repeat(readCount()) { add(string()) } }
                    val files = buildList {
                        repeat(readCount()) {
                            checkActive()
                            val id = string()
                            val title = optionalString()
                            val filename = string()
                            val folder = string()
                            val artist = optionalString()
                            val tags = buildMap { repeat(readCount()) { put(string(), string()) } }
                            add(AudioFile(id, title, filename, folder, artist, tags, optionalLong(),
                                optionalLong(), string(), string(), optionalString()))
                        }
                    }
                    if (readInt() != MAGIC || read() != -1) return null
                    return LibraryState.Results(files, unavailable, completedAt = completedAt)
                }
            }
        } catch (_: IOException) {
            return null
        }
    }

    fun write(scope: SnapshotScope, results: LibraryState.Results, checkActive: () -> Unit = {}) = synchronized(writeLock) {
        checkActive()
        val temp = File(file.parentFile, file.name + ".tmp")
        try {
            DataOutputStream(temp.outputStream().buffered()).use { output ->
                with(output) {
                    writeInt(MAGIC)
                    writeInt(VERSION)
                    string(scope.revision)
                    writeBoolean(scope.device)
                    writeBoolean(scope.nested)
                    writeInt(scope.sourceGrants.size)
                    scope.sourceGrants.forEach { (uri, read) -> string(uri); writeBoolean(read) }
                    optionalLong(results.completedAt)
                    writeInt(results.unavailable.size)
                    results.unavailable.forEach { string(it) }
                    writeInt(results.files.size)
                    for (audio in results.files) {
                        checkActive()
                        string(audio.id)
                        optionalString(audio.tagTitle)
                        string(audio.filename)
                        string(audio.folder)
                        optionalString(audio.artist)
                        writeInt(audio.tags.size)
                        audio.tags.forEach { (key, value) -> string(key); string(value) }
                        optionalLong(audio.size)
                        optionalLong(audio.modified)
                        string(audio.identity)
                        string(audio.source)
                        optionalString(audio.digest)
                    }
                    writeInt(MAGIC)
                }
            }
            checkActive()
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    private fun DataInputStream.readCount() = readInt().also { if (it < 0) throw IOException("Invalid count") }
    private fun DataInputStream.string(): String {
        val length = readCount()
        if (length > MAX_STRING) throw IOException("Invalid field length")
        val bytes = ByteArray(length)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }
    private fun DataOutputStream.string(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_STRING) throw IOException("Field too large")
        writeInt(bytes.size)
        write(bytes)
    }
    private fun DataInputStream.optionalString() = if (readBoolean()) string() else null
    private fun DataOutputStream.optionalString(value: String?) {
        writeBoolean(value != null)
        if (value != null) string(value)
    }
    private fun DataInputStream.optionalLong() = if (readBoolean()) readLong() else null
    private fun DataOutputStream.optionalLong(value: Long?) {
        writeBoolean(value != null)
        if (value != null) writeLong(value)
    }

    companion object {
        private val writeLock = Any()
        private const val MAGIC = 0x4455504C
        private const val VERSION = 1
        private const val MAX_STRING = 16 * 1024 * 1024
    }
}
