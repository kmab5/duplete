package com.kmab.duplete

import java.io.InputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun verifyCopies(
    files: List<AudioFile>,
    progress: suspend (Int, Int) -> Unit,
    open: (AudioFile) -> InputStream?,
): List<AudioFile> {
    val counts = files.mapNotNull { it.size }.groupingBy { it }.eachCount()
    val buffer = ByteArray(64 * 1024)
    val candidates = counts.entries.sumOf { (size, count) -> if (size > 0 && count > 1) count else 0 }
    var checked = 0
    return files.map { file ->
        currentCoroutineContext().ensureActive()
        val size = file.size
        if (size == null || size <= 0 || counts[size] == 1) return@map if (file.digest == null) file else file.copy(digest = null)
        if (checked++ % 8 == 0) progress(checked - 1, candidates)
        // An unchanged file keeps the hash from its last scan. Cleanup re-hashes before it removes anything.
        if (file.digest != null) return@map file
        val hash = try {
            open(file)?.use { input ->
                input.checkedDigest(size, buffer)
            }
        } catch (_: IOException) { null }
        catch (_: SecurityException) { null }
        file.copy(digest = hash)
    }
}

internal suspend fun InputStream.checkedDigest(size: Long?, buffer: ByteArray = ByteArray(64 * 1024)): String? {
    val digest = MessageDigest.getInstance("SHA-256")
    var total = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val n = read(buffer)
        if (n <= 0) break
        digest.update(buffer, 0, n)
        total += n
    }
    if (size != null && total != size) return null
    val hex = "0123456789abcdef"
    val bytes = digest.digest()
    return buildString(bytes.size * 2) {
        for (byte in bytes) {
            val value = byte.toInt() and 255
            append(hex[value ushr 4])
            append(hex[value and 15])
        }
    }
}
