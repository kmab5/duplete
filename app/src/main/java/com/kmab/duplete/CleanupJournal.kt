package com.kmab.duplete

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

internal data class CleanupRecord(
    val item: CleanupItem,
    val mediaUri: String? = null,
    val generation: Long? = null,
    val status: CleanupStatus? = null,
    val detail: String = "",
)

/** Recovery only verifies and reports the original operation. Keeper lists and music tags aren't needed. */
internal class CleanupJournal(private val file: File) {
    private val temporary = File(file.absoluteFile.parentFile, file.name + ".tmp")

    fun save(entries: List<CleanupRecord>) = synchronized(lock) {
        if (entries.size > MAX_RECORDS) throw IOException("Too many cleanup records")
        try {
            temporary.outputStream().use { stream ->
                val checksum = CRC32()
                val output = DataOutputStream(CheckedOutputStream(stream.buffered(), checksum))
                output.writeInt(MAGIC)
                output.writeInt(VERSION)
                output.writeInt(entries.size)
                entries.forEach { output.writeRecord(it) }
                output.writeLong(checksum.value)
                output.flush()
                stream.fd.sync()
            }
            Files.move(temporary.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            Unit
        } finally {
            temporary.delete()
        }
    }

    fun load(): List<CleanupRecord> = synchronized(lock) {
        val stream = try { Files.newInputStream(file.toPath()) } catch (_: NoSuchFileException) { return emptyList() }
        stream.use {
            val checksum = CRC32()
            val input = DataInputStream(CheckedInputStream(it.buffered(), checksum))
            if (input.readInt() != MAGIC || input.readInt() != VERSION) throw IOException("Unknown cleanup journal format")
            val count = input.readInt()
            if (count !in 0..MAX_RECORDS) throw IOException("Invalid cleanup record count")
            val records = buildList { repeat(count) { add(input.readRecord()) } }
            val expected = checksum.value
            if (input.readLong() != expected || input.read() != -1) throw IOException("Damaged cleanup journal")
            records
        }
    }

    fun clear() = synchronized(lock) {
        Files.deleteIfExists(temporary.toPath())
        Files.deleteIfExists(file.toPath())
        Unit
    }

    private fun DataOutputStream.writeRecord(record: CleanupRecord) {
        val audio = record.item.file
        text(audio.id)
        text(audio.identity)
        text(audio.filename)
        text(audio.folder)
        text(audio.source)
        optionalLong(audio.size)
        optionalLong(audio.modified)
        optionalText(audio.digest)
        optionalText(record.mediaUri)
        optionalLong(record.generation)
        writeByte(when (record.status) {
            null -> 0
            CleanupStatus.Completed -> 1
            CleanupStatus.Cancelled -> 2
            CleanupStatus.Skipped -> 3
            CleanupStatus.Failed -> 4
            CleanupStatus.Unverified -> 5
        })
        text(record.detail)
    }

    private fun DataInputStream.readRecord(): CleanupRecord {
        val id = text()
        val identity = text()
        val audio = AudioFile(id, null, filename = text(), folder = text(), artist = null, identity = identity,
            source = text(), size = optionalLong(), modified = optionalLong(), digest = optionalText())
        val media = optionalText()
        val generation = optionalLong()
        val status = when (readUnsignedByte()) {
            0 -> null
            1 -> CleanupStatus.Completed
            2 -> CleanupStatus.Cancelled
            3 -> CleanupStatus.Skipped
            4 -> CleanupStatus.Failed
            5 -> CleanupStatus.Unverified
            else -> throw IOException("Unknown cleanup outcome")
        }
        return CleanupRecord(CleanupItem(audio, emptyList()), media, generation, status, text())
    }

    private fun DataInputStream.text(): String {
        val length = readInt()
        if (length !in 0..MAX_FIELD) throw IOException("Invalid cleanup field length")
        val bytes = ByteArray(length)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }

    private fun DataOutputStream.text(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_FIELD) throw IOException("Cleanup field too large")
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataOutputStream.optionalText(value: String?) {
        writeBoolean(value != null)
        if (value != null) text(value)
    }

    private fun DataInputStream.optionalText(): String? = if (readBoolean()) text() else null

    private fun DataOutputStream.optionalLong(value: Long?) {
        writeBoolean(value != null)
        if (value != null) writeLong(value)
    }

    private fun DataInputStream.optionalLong(): Long? = if (readBoolean()) readLong() else null

    companion object {
        private const val MAGIC = 0x4455434A
        private const val VERSION = 1
        private const val MAX_RECORDS = 1_000_000
        private const val MAX_FIELD = 1024 * 1024
        private val lock = Any()
    }
}
