package com.kmab.duplete

import java.util.Locale

// Match storage locations, never song titles or file contents. Copies at separate paths survive.
internal fun storageKey(volume: String, path: String): String {
    val normalized = volume.lowercase(Locale.ROOT)
    val storage = if (normalized == "external_primary") "primary" else normalized
    return "storage:$storage:${path.trimStart('/')}"
}

internal fun documentKey(authority: String, documentId: String): String {
    if (authority == "com.android.externalstorage.documents" && ':' in documentId) {
        return storageKey(documentId.substringBefore(':'), documentId.substringAfter(':'))
    }
    return "document:$authority:$documentId"
}

internal fun isAudioDocument(name: String, mime: String?): Boolean {
    if (mime?.startsWith("audio/", ignoreCase = true) == true || mime == "application/ogg") return true
    return name.substringAfterLast('.', "").lowercase(Locale.ROOT) in audioExtensions
}

private val audioExtensions = setOf(
    "mp3", "m4a", "aac", "flac", "wav", "wave", "ogg", "oga", "opus", "aif", "aiff",
    "wma", "amr", "awb", "alac", "ape", "mp2", "mka", "m4b", "mid", "midi", "ac3", "dsf", "dff",
    "m4r", "3ga", "caf", "weba", "wv", "mpc", "tta", "ec3", "eac3", "dts", "aifc", "mp1", "spx", "xmf", "rtttl", "imy", "ota",
)

internal class ScanIndex {
    private val entries = linkedMapOf<String, AudioFile>()
    val size get() = entries.size
    fun add(key: String, file: AudioFile) { entries.putIfAbsent(key, file) }
    fun sorted() = entries.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, AudioFile::title).thenBy(AudioFile::id))
    fun identified() = entries.map { (key, file) -> file.copy(identity = key) }
}
