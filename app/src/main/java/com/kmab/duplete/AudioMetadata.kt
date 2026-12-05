package com.kmab.duplete

import android.content.Context
import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import java.io.DataInputStream
import java.io.InputStream
import java.nio.charset.Charset

// Android exposes common audio tags across formats. ID3 also carries publisher and recording identifiers.
internal fun readAudioMetadata(context: Context, file: AudioFile): AudioFile {
    val uri = Uri.parse(file.id)
    val tags = mutableMapOf<String, String>()
    if (file.filename.endsWith(".mp3", true)) {
        try { context.contentResolver.openInputStream(uri)?.use { tags.putAll(id3Text(it)) } }
        catch (_: Exception) { /* Metadata is optional and providers can withdraw access. */ }
    }
    try {
        MediaMetadataRetriever().use { reader ->
            reader.setDataSource(context, uri)
            for ((label, key) in metadataKeys) {
                reader.extractMetadata(key)?.takeIf(String::isNotBlank)?.let { tags.putIfAbsent(label, it) }
            }
            if (Build.VERSION.SDK_INT >= 31) {
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITS_PER_SAMPLE)?.toIntOrNull()
                    ?.takeIf { it > 0 }?.let { tags["Bit depth"] = it.toString() }
            }
        }
    } catch (_: Exception) { /* Retain index, ID3 and filename evidence when decoding is unsupported. */ }
    readEncoding(context, uri, tags)
    file.tags.forEach { (key, value) -> tags.putIfAbsent(key, value) }
    return file.copy(tagTitle = tags["Title"] ?: file.tagTitle, artist = tags["Artist"] ?: file.artist, tags = tags)
}

private fun readEncoding(context: Context, uri: Uri, tags: MutableMap<String, String>) {
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(context, uri, null)
        for (index in 0 until extractor.trackCount) {
            val track = extractor.getTrackFormat(index)
            val mime = track.getString(MediaFormat.KEY_MIME) ?: continue
            if (!mime.startsWith("audio/")) continue
            tags["Codec"] = mime
            for ((key, label) in listOf(MediaFormat.KEY_SAMPLE_RATE to "Sample rate (Hz)",
                MediaFormat.KEY_CHANNEL_COUNT to "Channels", MediaFormat.KEY_BIT_RATE to "Bitrate (bps)")) {
                if (track.containsKey(key)) track.getInteger(key).takeIf { it > 0 }?.let { tags[label] = it.toString() }
            }
            break
        }
    } catch (_: Exception) {
        // A provider or unsupported container can supply tags without exposing an audio track format.
    } finally {
        extractor.release()
    }
}

private val metadataKeys = mapOf(
    "Title" to MediaMetadataRetriever.METADATA_KEY_TITLE, "Artist" to MediaMetadataRetriever.METADATA_KEY_ARTIST,
    "Album" to MediaMetadataRetriever.METADATA_KEY_ALBUM, "Album artist" to MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST,
    "Composer" to MediaMetadataRetriever.METADATA_KEY_COMPOSER, "Year" to MediaMetadataRetriever.METADATA_KEY_YEAR,
    "Date" to MediaMetadataRetriever.METADATA_KEY_DATE, "Track" to MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER,
    "Disc" to MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER, "Genre" to MediaMetadataRetriever.METADATA_KEY_GENRE,
    "Duration (ms)" to MediaMetadataRetriever.METADATA_KEY_DURATION, "Bitrate (bps)" to MediaMetadataRetriever.METADATA_KEY_BITRATE,
    "Media type" to MediaMetadataRetriever.METADATA_KEY_MIMETYPE,
)

private val frames = mapOf("TIT2" to "Title", "TPE1" to "Artist", "TALB" to "Album", "TPE2" to "Album artist",
    "TCOM" to "Composer", "TPUB" to "Publisher", "TSRC" to "ISRC", "TDRC" to "Date", "TYER" to "Year",
    "TRCK" to "Track", "TPOS" to "Disc", "TCON" to "Genre")

internal fun id3Text(stream: InputStream): Map<String, String> {
    val input = DataInputStream(stream)
    val header = ByteArray(10)
    input.readFully(header)
    val version = header[3].toInt()
    if (String(header, 0, 3, Charsets.US_ASCII) != "ID3" || version !in 3..4 || header[5].toInt() != 0) return emptyMap()
    fun size(bytes: ByteArray, offset: Int, syncSafe: Boolean): Int {
        var result = 0
        for (i in offset until offset + 4) {
            val byte = bytes[i].toInt() and 255
            if (syncSafe && byte >= 128) return -1
            result = (result shl if (syncSafe) 7 else 8) or byte
        }
        return result
    }
    var remaining = size(header, 6, true)
    if (remaining !in 1..16 * 1024 * 1024) return emptyMap()
    val result = mutableMapOf<String, String>()
    val charsets = listOf(Charsets.ISO_8859_1, Charsets.UTF_16, Charsets.UTF_16BE, Charsets.UTF_8)
    while (remaining >= 10) {
        input.readFully(header)
        val key = String(header, 0, 4, Charsets.US_ASCII)
        val length = size(header, 4, version == 4)
        if (header[0].toInt() == 0 || length !in 1..remaining - 10) break
        val label = frames[key]
        if (label != null && length <= 65536 && header[9].toInt() == 0) {
            val encoding: Charset? = charsets.getOrNull(input.readUnsignedByte())
            val data = ByteArray(length - 1)
            input.readFully(data)
            if (encoding != null) String(data, encoding).trim('\u0000', ' ').takeIf { it.isNotBlank() }?.let { result[label] = it }
        } else {
            var left = length
            while (left > 0) {
                val skipped = input.skipBytes(left)
                if (skipped <= 0) return result
                left -= skipped
            }
        }
        remaining -= 10 + length
    }
    return result
}
