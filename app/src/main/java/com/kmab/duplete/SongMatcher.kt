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

private val placeholder = Regex("""(?:untitled|unknown|download|audio|recording|track)(?: audio| artist| album)?(?: \d+)?|\d+""")
private val recordingCode = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")
private fun String?.meaningful() = folded(orEmpty()).takeUnless {
    it.isEmpty() || placeholder.matches(it) || it == "various artists"
}

private fun String?.sequenceNumber() = this?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }

internal class TrackClues(val file: AudioFile) {
    val title = titleKey(if (file.name.origin == "Filename") file.name.filenameTitle else file.title)
    // Inserting or removing a character flips one bit. A substitution flips at most two
    // and a transposition flips none. Collisions can only weaken this rejection bound.
    val letterParity = title.fold(0L) { bits, c -> bits xor (1L shl (c.code and 63)) }
    val alias = titleKey(file.name.filenameTitle).takeUnless { it == title }.orEmpty()
    val artist = file.name.artist.meaningful()
    val recording = file.tags["ISRC"]?.trim()?.uppercase()?.replace("-", "")?.takeIf(recordingCode::matches)
    val duration = file.tags["Duration (ms)"]?.toLongOrNull()?.takeIf { it > 0 }
    val version = folded(file.name.version.orEmpty())
    val album = file.tags["Album"].meaningful()
    val composer = file.tags["Composer"].meaningful()
    val albumArtist = file.tags["Album artist"].meaningful()
    val disc = file.tags["Disc"].sequenceNumber()
    val track = file.tags["Track"].sequenceNumber()
    val catalogue = if (album != null && track != null) "$album|$track" else null

    private fun sameRelease(other: TrackClues) = album != null && album == other.album
    private fun sameSlot(other: TrackClues) = catalogue != null && catalogue == other.catalogue &&
        (disc == null || other.disc == null || disc == other.disc)

    private fun independentCredit(other: TrackClues): Boolean {
        // A copied title, album or performer in another tag supplies no new evidence.
        val repeated = setOf(title, other.title, alias, other.alias,
            artist.orEmpty().replace(" ", ""), other.artist.orEmpty().replace(" ", ""),
            album.orEmpty().replace(" ", ""))
        return listOf(composer to other.composer, albumArtist to other.albumArtist).any { (a, b) ->
            a != null && a == b && a.replace(" ", "") !in repeated
        }
    }

    fun catalogueConnection(other: TrackClues) = sameSlot(other) && closeDuration(this, other) &&
        (artist != null && artist == other.artist || independentCredit(other))

    fun conflict(other: TrackClues): String? = when {
        version != other.version -> "different version labels"
        artist != null && other.artist != null && artist != other.artist -> "different performers"
        recording != null && other.recording != null && recording != other.recording -> "different recording identifiers"
        composer != null && other.composer != null && composer != other.composer -> "different composer credits"
        duration != null && other.duration != null && !closeDuration(this, other) -> "durations differ by more than 2 s"
        sameRelease(other) && disc != null && other.disc != null && disc != other.disc -> "different disc numbers"
        sameRelease(other) && track != null && other.track != null && track != other.track -> "different track numbers"
        else -> null
    }

    fun takeReason(other: TrackClues): String? {
        if (conflict(other) != null) return null
        if (recording != null && recording == other.recording) return "same recording identifier"
        if (!closeDuration(this, other)) return null
        val sameArtist = artist != null && artist == other.artist
        val sameTitle = title.isNotEmpty() && title == other.title
        val sameAlias = alias.isNotEmpty() && (alias == other.alias || alias == other.title) ||
            other.alias.isNotEmpty() && other.alias == title
        if (sameTitle && sameArtist) return "same title and performer, durations within 2 s"
        val relatedTitle = sameAlias || near(this, other)
        if (relatedTitle && sameArtist && sameSlot(other)) return "related titles, same performer, album and track, durations within 2 s"
        if (sameTitle && sameSlot(other) && independentCredit(other))
            return "same title, album, track and credit, durations within 2 s"
        if (relatedTitle && sameArtist && sameRelease(other) && independentCredit(other))
            return "related titles, same performer, album and credit, durations within 2 s"
        return null
    }
}

private enum class Link { NONE, SPELLING, FILENAME, CATALOGUE, TITLE, RECORDING, EXACT }

private fun link(a: TrackClues, b: TrackClues): Link = when {
    a.file.digest != null && a.file.digest == b.file.digest -> Link.EXACT
    a.recording != null && a.recording == b.recording -> Link.RECORDING
    a.title.isNotEmpty() && a.title == b.title -> Link.TITLE
    a.catalogueConnection(b) -> Link.CATALOGUE
    a.alias.isNotEmpty() && (a.alias == b.title || a.alias == b.alias) || b.alias.isNotEmpty() && b.alias == a.title -> Link.FILENAME
    near(a, b) -> Link.SPELLING
    else -> Link.NONE
}

private fun closeDuration(a: TrackClues, b: TrackClues) =
    a.duration != null && b.duration != null && a.duration > 0 && b.duration > 0 && abs(a.duration - b.duration) <= 2000

// Bounded optimal-string-alignment distance also catches adjacent transpositions.
private fun near(left: TrackClues, right: TrackClues): Boolean {
    val a = left.title
    val b = right.title
    val shortest = minOf(a.length, b.length)
    if (shortest < 4 || maxOf(a.length, b.length) > 160) return false
    val limit = if (shortest >= 10) 2 else 1
    if (abs(a.length - b.length) > limit) return false
    if (java.lang.Long.bitCount(left.letterParity xor right.letterParity) > limit * 2) return false
    var prev = IntArray(b.length + 1) { it }
    var older = prev.copyOf()
    var row = IntArray(b.length + 1)
    for (i in 1..a.length) {
        row.fill(limit + 1)
        row[0] = i
        var best = row[0]
        for (j in maxOf(1, i - limit)..minOf(b.length, i + limit)) {
            row[j] = minOf(row[j - 1] + 1, prev[j] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) row[j] = minOf(row[j], older[j - 2] + 1)
            best = minOf(best, row[j])
        }
        // Any later alignment within budget must pass through this row, or transpose
        // across it from a previous row whose one-character deletion was within budget.
        if (best > limit) return false
        val recycle = older
        older = prev
        prev = row
        row = recycle
    }
    return prev[b.length] <= limit
}

private fun evidence(a: TrackClues, b: TrackClues, relation: Link): String {
    if (relation == Link.EXACT) return "Exact file copy · full SHA-256 matches"
    val sameArtist = a.artist != null && a.artist == b.artist
    val reasons = mutableListOf(when (relation) {
        Link.RECORDING -> "Same recording identifier"
        Link.CATALOGUE -> if (sameArtist) "Same artist, album and track number" else "Same album, track number and credit"
        Link.FILENAME -> "Filename agrees with another version"
        Link.SPELLING -> "Similar title spelling"
        else -> if (sameArtist) "Same song title and artist" else "Title match only"
    })
    val conflict = a.conflict(b)
    val take = a.takeReason(b)
    if (conflict != null) reasons += conflict
    else if (take != null) reasons += "likely same take · $take"
    for (field in listOf("Album", "Album artist", "Composer", "Publisher", "Date", "Year")) {
        val value = a.file.tags[field]
        if (!value.isNullOrBlank() && value.equals(b.file.tags[field], true)) reasons += "same " + field.lowercase()
    }
    return reasons.joinToString(" · ")
}

internal fun pairEvidence(first: AudioFile, second: AudioFile, manual: Boolean): String {
    val a = TrackClues(first)
    val b = TrackClues(second)
    val relation = link(a, b)
    if (relation != Link.NONE) return evidence(a, b, relation)
    return if (manual) "Grouped by you" else "Linked through another version in this group"
}

private fun TrackClues.candidateKeys(): Set<String> = buildSet {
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
private fun strongGroups(items: List<TrackClues>): List<List<TrackClues>> {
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

private fun describeGroup(members: List<TrackClues>): SongGroup {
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
    val clusters = mutableListOf<MutableList<TrackClues>>()
    val postings = mutableMapOf<String, MutableSet<Int>>()
    for (block in strongGroups(automatic.map(::TrackClues))) {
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
