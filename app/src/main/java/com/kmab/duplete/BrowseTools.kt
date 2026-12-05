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

internal fun AudioFile.comparisonFields(): Map<String, String> = buildMap {
    put("File", filename)
    put("Title", title)
    name.version?.let { put("Version", it) }
    name.artist?.let { put("Artist", it) }
    tags["Duration (ms)"]?.toLongOrNull()?.let { val seconds = it / 1000; put("Duration", "%d:%02d".format(seconds / 60, seconds % 60)) }
    tags["Bitrate (bps)"]?.toLongOrNull()?.let { put("Bitrate", "${it / 1000} kb/s") }
    this@comparisonFields.size?.let { put("Size", "%,d bytes".format(it)) }
    put("Location", folder)
    put("Source", source)
    putAll(tags.filterKeys { it !in setOf("Duration (ms)", "Bitrate (bps)", "Artist", "Title") })
}
