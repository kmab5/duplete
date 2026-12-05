package com.kmab.duplete

import kotlin.math.abs

data class SongGroup(val files: List<AudioFile>, val reasons: Map<String, String>, val manual: Boolean) {
    val title = baseSong(files.first().title).ifBlank { files.first().title }
}

private fun titleKey(value: String): String {
    val clean = folded(baseSong(value))
    if (clean.isEmpty() || clean.matches(placeholder)) return ""
    return clean.replace(" ", "")
}

private val placeholder = Regex("""(?:untitled|unknown|download|audio|recording|track)(?: audio)?(?: \d+)?|\d+""")
private data class Clues(val file: AudioFile) {
    val title = titleKey(if (file.name.origin == "Filename") file.name.filenameTitle else file.title)
    val alias = titleKey(file.name.filenameTitle).takeUnless { it == title }.orEmpty()
    val artist = folded(file.name.artist.orEmpty())
    val recording = file.tags["ISRC"]?.uppercase()?.replace("-", "")?.takeIf { it.matches(isrcPattern) }
    val duration = file.tags["Duration (ms)"]?.toLongOrNull()
    val catalogue = listOf("Album", "Track").map { folded(file.tags[it].orEmpty()) }.let {
        if (artist.isNotEmpty() && it.all(String::isNotEmpty)) listOf(artist, it[0], it[1]).joinToString("|") else null
    }
    companion object { private val isrcPattern = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}") }
}

private enum class Link { NONE, SPELLING, FILENAME, CATALOGUE, TITLE, RECORDING, EXACT }

private fun link(a: Clues, b: Clues): Link = when {
    a.file.digest != null && a.file.digest == b.file.digest -> Link.EXACT
    a.recording != null && a.recording == b.recording -> Link.RECORDING
    a.title.isNotEmpty() && a.title == b.title -> Link.TITLE
    a.catalogue != null && a.catalogue == b.catalogue && closeDuration(a, b) -> Link.CATALOGUE
    a.alias.isNotEmpty() && (a.alias == b.title || a.alias == b.alias) || b.alias.isNotEmpty() && b.alias == a.title -> Link.FILENAME
    near(a.title, b.title) -> Link.SPELLING
    else -> Link.NONE
}

private fun closeDuration(a: Clues, b: Clues) =
    a.duration != null && b.duration != null && a.duration > 0 && b.duration > 0 && abs(a.duration - b.duration) <= 2000

// Bounded optimal-string-alignment distance also catches adjacent transpositions.
private fun near(a: String, b: String): Boolean {
    val shortest = minOf(a.length, b.length)
    if (shortest < 4 || maxOf(a.length, b.length) > 160) return false
    val limit = if (shortest >= 10) 2 else 1
    if (abs(a.length - b.length) > limit) return false
    var prev = IntArray(b.length + 1) { it }
    var older = prev.copyOf()
    var row = IntArray(b.length + 1)
    for (i in 1..a.length) {
        row.fill(limit + 1)
        row[0] = i
        for (j in maxOf(1, i - limit)..minOf(b.length, i + limit)) {
            row[j] = minOf(row[j - 1] + 1, prev[j] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) row[j] = minOf(row[j], older[j - 2] + 1)
        }
        val recycle = older
        older = prev
        prev = row
        row = recycle
    }
    return prev[b.length] <= limit
}

private fun evidence(a: Clues, b: Clues, relation: Link): String {
    if (relation == Link.EXACT) return "Exact file copy · full SHA-256 matches"
    val sameArtist = a.artist.isNotEmpty() && a.artist == b.artist
    val versions = listOf(a.file.name.version, b.file.name.version)
    val reasons = mutableListOf(when (relation) {
        Link.RECORDING -> "Same recording identifier"
        Link.CATALOGUE -> "Same artist, album and track number"
        Link.FILENAME -> "Filename agrees with another version"
        Link.SPELLING -> "Similar title spelling"
        else -> if (sameArtist) "Same song title and artist" else "Title match only"
    })
    if (versions.map { folded(it.orEmpty()) }.distinct().size > 1) reasons += "different version labels"
    else if (sameArtist && closeDuration(a, b)) reasons += "likely same take · durations within 2 s"
    for (field in listOf("Album", "Composer", "Publisher", "Date", "Year")) {
        val value = a.file.tags[field]
        if (!value.isNullOrBlank() && value.equals(b.file.tags[field], true)) reasons += "same " + field.lowercase()
    }
    return reasons.joinToString(" · ")
}

internal fun pairEvidence(first: AudioFile, second: AudioFile, manual: Boolean): String {
    val a = Clues(first)
    val b = Clues(second)
    val relation = link(a, b)
    if (relation != Link.NONE) return evidence(a, b, relation)
    return if (manual) "Grouped by you" else "Linked through another version in this group"
}

private fun Clues.candidateKeys(): Set<String> = buildSet {
    if (title.isNotEmpty()) add("t:$title")
    if (alias.isNotEmpty()) add("t:$alias")
    catalogue?.let { add("c:$it") }
    if (title.length in 4..160) {
        // A middle transposition in a four-letter title can change every bigram.
        if (title.length <= 5) {
            add("s:$title")
            title.indices.forEach { add("s:" + title.removeRange(it, it + 1)) }
        }
        if (title.length <= 8) title.windowed(2).forEach { add("g:$it") }
        if (title.length >= 7) title.windowed(3).forEach { add("g:$it") }
    }
}

// Resolve exact titles, recording IDs and identical bytes before considering spelling or filename
// leads. A weak earlier lead must never split copies of the same title into separate groups.
private fun strongGroups(items: List<Clues>): List<List<Clues>> {
    val parent = IntArray(items.size) { it }
    fun root(index: Int): Int {
        var i = index
        while (parent[i] != i) {
            parent[i] = parent[parent[i]]
            i = parent[i]
        }
        return i
    }
    val first = mutableMapOf<String, Int>()
    items.forEachIndexed { index, item ->
        val keys = listOfNotNull(item.title.takeIf(String::isNotBlank)?.let { "t:$it" },
            item.recording?.let { "i:$it" }, item.file.digest?.let { "h:$it" })
        for (key in keys) first.putIfAbsent(key, index)?.let { parent[root(index)] = root(it) }
    }
    return items.indices.groupBy { root(it) }.values.map { indices -> indices.map { items[it] } }
}

private fun describeGroup(members: List<Clues>): SongGroup {
    val copies = members.mapNotNull { it.file.digest }.groupingBy { it }.eachCount()
    val anchor = members.first()
    val reasons = members.associate { item ->
        val peer = if (item === anchor) members[1] else anchor
        val direct = link(item, peer)
        val reason = when {
            (copies[item.file.digest] ?: 0) > 1 -> "Exact file copy · full SHA-256 matches"
            direct != Link.NONE -> evidence(item, peer, direct)
            else -> {
                val related = members.first { it !== item && link(item, it) != Link.NONE }
                evidence(item, related, link(item, related))
            }
        }
        item.file.identity to reason
    }
    return SongGroup(members.map { it.file }, reasons, false)
}

internal fun matchSongs(files: List<AudioFile>, overrides: Map<String, String>): List<SongGroup> {
    val (manual, automatic) = files.sortedBy { it.identity }.partition { it.identity in overrides }
    val clusters = mutableListOf<MutableList<Clues>>()
    val postings = mutableMapOf<String, MutableSet<Int>>()
    for (block in strongGroups(automatic.map(::Clues))) {
        val keys = block.flatMapTo(linkedSetOf()) { it.candidateKeys() }
        val candidates = keys.flatMapTo(linkedSetOf()) { postings[it].orEmpty() }
        var best = -1
        var strength = Link.NONE
        for (id in candidates) {
            var weakest = Link.EXACT
            compare@ for (incoming in block) {
                for (existing in clusters[id]) {
                    weakest = minOf(weakest, link(incoming, existing))
                    if (weakest <= strength) break@compare
                }
            }
            if (weakest > strength) { strength = weakest; best = id }
        }
        if (best == -1) {
            best = clusters.size
            clusters.add(mutableListOf())
        }
        clusters[best].addAll(block)
        keys.forEach { postings.getOrPut(it) { linkedSetOf() }.add(best) }
    }
    val found = clusters.filter { it.size > 1 }.map(::describeGroup)
    val confirmed = manual.groupBy { overrides.getValue(it.identity) }.values.filter { it.size > 1 }.map { group ->
        SongGroup(group, group.associate { it.identity to "Grouped by you" }, true)
    }
    return (found + confirmed).sortedWith(compareByDescending<SongGroup> { it.files.size }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title })
}
