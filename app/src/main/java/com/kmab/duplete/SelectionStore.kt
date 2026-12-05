package com.kmab.duplete

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64

internal data class FileStamp(val id: String, val signature: String)
internal data class StoredChoice(val file: FileStamp, val selected: Boolean, val keeper: FileStamp?)

internal fun AudioFile.selectionStamp(): FileStamp {
    // Length-prefix fields so adjacent values and arbitrary provider/tag text cannot alias.
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).use { output ->
        listOf(id, tagTitle, filename, folder, artist, size?.toString(), modified?.toString(), identity, source, digest)
            .forEach { output.writeField(it) }
        output.writeInt(tags.size)
        for ((key, value) in tags.toSortedMap()) {
            output.writeField(key)
            output.writeField(value)
        }
    }
    val signature = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
    return FileStamp(identity, Base64.getEncoder().encodeToString(signature))
}

private fun DataOutputStream.writeField(value: String?) {
    val bytes = value?.toByteArray(Charsets.UTF_8)
    writeInt(bytes?.size ?: -1)
    if (bytes != null) write(bytes)
}

internal class SelectionStore(private val file: File) {
    fun write(draft: SelectionDraft) = synchronized(lock) {
        val records = draft.snapshot()
        val temp = File.createTempFile("selection", ".tmp", file.absoluteFile.parentFile)
        try {
            DataOutputStream(temp.outputStream().buffered()).use { output ->
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(records.size)
                for (record in records) {
                    output.writeStamp(record.file)
                    output.writeBoolean(record.selected)
                    output.writeBoolean(record.keeper != null)
                    record.keeper?.let { output.writeStamp(it) }
                }
                output.writeInt(MAGIC)
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Unit
        } finally {
            temp.delete()
        }
    }

    fun read(files: List<AudioFile>): SelectionDraft {
        try {
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) return SelectionDraft()
                val count = input.readInt()
                if (count !in 0..1_000_000) return SelectionDraft()
                val choices = buildList {
                    repeat(count) {
                        val stamp = input.readStamp()
                        val selected = input.readBoolean()
                        val keeper = if (input.readBoolean()) input.readStamp() else null
                        add(StoredChoice(stamp, selected, keeper))
                    }
                }
                if (input.readInt() != MAGIC || input.read() != -1) return SelectionDraft()
                return SelectionDraft.restore(choices, files)
            }
        } catch (_: IOException) {
            return SelectionDraft()
        }
    }

    private fun DataOutputStream.writeStamp(stamp: FileStamp) {
        writeField(stamp.id)
        writeUTF(stamp.signature)
    }

    private fun DataInputStream.readStamp(): FileStamp {
        val length = readInt()
        if (length !in 1..16_777_216) throw IOException("Invalid identity length")
        val bytes = ByteArray(length)
        readFully(bytes)
        return FileStamp(bytes.toString(Charsets.UTF_8), readUTF())
    }

    companion object {
        private const val MAGIC = 0x44555344
        private const val VERSION = 1
        private val lock = Any()
    }
}
