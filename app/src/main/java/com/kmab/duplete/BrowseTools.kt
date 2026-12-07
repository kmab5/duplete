package com.kmab.duplete

internal fun searchTerms(query: String) = query.trim().split(Regex("\\s+")).filter(String::isNotEmpty)

internal fun AudioFile.matchesQuery(terms: List<String>): Boolean {
    if (terms.isEmpty()) return true
    val fields = listOf(title, filename, folder, name.artist.orEmpty(), source) + tags.values
    return terms.all { word -> fields.any { it.contains(word, ignoreCase = true) } }
}

internal data class BrowsePage(val total: Int, val requested: Int, val size: Int = 40) {
    val last = ((total - 1) / size).coerceAtLeast(0)
    val index = requested.coerceIn(0, last)
    val start = index * size
    val end = minOf(start + size, total)
}

private val measured = setOf("Duration (ms)", "Bitrate (bps)", "Sample rate (Hz)", "Bit depth", "Codec", "Media type", "Artist", "Title")

internal fun AudioFile.comparisonFields(): Map<String, String> = buildMap {
    put("File", filename)
    put("Title", title)
    name.version?.let { put("Version", it) }
    name.artist?.let { put("Artist", it) }
    length?.let { put("Duration", it) }
    codec?.let { put("Format", it) }
    bitrate?.let { put("Bitrate", it) }
    rate?.let { put("Sample rate", it) }
    depth?.let { put("Bit depth", it) }
    this@comparisonFields.size?.let { put("Size", exactSize(it)) }
    put("Location", folder)
    put("Source", source)
    putAll(tags.filterKeys { it !in measured })
}
