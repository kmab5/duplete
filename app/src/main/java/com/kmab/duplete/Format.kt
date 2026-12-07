package com.kmab.duplete

import java.util.Locale

/** Decimal units, matching what Android's own file managers show. */
internal fun fileSize(bytes: Long): String = when {
    bytes < 1000 -> "$bytes bytes"
    bytes < 1_000_000 -> "%.0f kB".format(bytes / 1000.0)
    bytes < 1_000_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    else -> "%.2f GB".format(bytes / 1_000_000_000.0)
}

internal fun exactSize(bytes: Long): String =
    if (bytes < 1000) fileSize(bytes) else "${fileSize(bytes)} (%,d bytes)".format(bytes)

internal fun clockTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

internal fun codecLabel(mime: String): String = when (val type = mime.lowercase(Locale.ROOT).substringBefore(';').trim()) {
    "audio/flac", "audio/x-flac" -> "FLAC"
    "audio/alac", "audio/x-alac" -> "ALAC"
    "audio/raw", "audio/wav", "audio/x-wav" -> "PCM"
    "audio/mpeg", "audio/mp3" -> "MP3"
    "audio/mp4a-latm", "audio/aac", "audio/aac-adts", "audio/mp4" -> "AAC"
    "audio/opus" -> "Opus"
    "audio/vorbis", "audio/ogg", "application/ogg" -> "Vorbis"
    "audio/x-ms-wma" -> "WMA"
    else -> type.substringAfter('/').removePrefix("x-").uppercase(Locale.ROOT)
}

private fun sampleRate(hertz: Int): String =
    if (hertz % 1000 == 0) "${hertz / 1000} kHz" else "%.1f kHz".format(hertz / 1000.0)

internal val AudioFile.codec: String? get() = (tags["Codec"] ?: tags["Media type"])?.let(::codecLabel)
internal val AudioFile.bitrate: String? get() = tags["Bitrate (bps)"]?.toLongOrNull()?.takeIf { it > 0 }?.let { "${it / 1000} kb/s" }
internal val AudioFile.rate: String? get() = tags["Sample rate (Hz)"]?.toIntOrNull()?.takeIf { it > 0 }?.let(::sampleRate)
internal val AudioFile.depth: String? get() = tags["Bit depth"]?.toIntOrNull()?.takeIf { it > 0 }?.let { "$it-bit" }
internal val AudioFile.length: String? get() = tags["Duration (ms)"]?.toLongOrNull()?.takeIf { it > 0 }?.let(::clockTime)

/** The measurements that decide which copy is worth keeping, in a fixed order. */
internal fun AudioFile.measurements(): List<String> =
    listOfNotNull(codec, bitrate, rate, depth, length, size?.let(::fileSize))

internal fun AudioFile.location(): String = folder.ifBlank { source }
