package com.kmab.duplete

import java.util.Locale
import kotlin.math.abs

internal enum class KeeperMode { PER_TAKE, PER_SONG }

internal data class KeeperSuggestion(
    val selected: Set<String>,
    val unresolved: Set<String>,
    val reasons: Map<String, String>,
    val keepersFor: Map<String, String>,
    val tiedPools: Map<String, List<AudioFile>>,
)

private val recordingCode = Regex("[A-Z]{2}[A-Z0-9]{3}[0-9]{7}")
private val placeholderName = Regex("""(?:unknown|untitled|download|track|audio|recording)(?: artist| audio| \d+)?|\d+""")

private fun String.meaningful() = folded(this).takeUnless { it.isEmpty() || placeholderName.matches(it) }

private data class TakeEvidence(val file: AudioFile) {
    val title = baseSong(if (file.name.origin == "Filename") file.name.filenameTitle else file.title).meaningful()
    val artist = file.name.artist.orEmpty().meaningful()
    val version = folded(file.name.version.orEmpty())
    val duration = file.tags["Duration (ms)"]?.toLongOrNull()?.takeIf { it > 0 }
    val recording = file.tags["ISRC"]?.trim()?.uppercase(Locale.ROOT)?.replace("-", "")?.takeIf(recordingCode::matches)

    fun agreesWith(other: TakeEvidence): Boolean {
        if (version != other.version) return false
        if (artist != null && other.artist != null && artist != other.artist) return false
        val bothTimed = duration != null && other.duration != null
        if (duration != null && other.duration != null && abs(duration - other.duration) > 2000) return false
        if (recording != null && other.recording != null) return recording == other.recording
        return title != null && title == other.title && artist != null && artist == other.artist && bothTimed
    }
}

private data class Encoding(val name: String, val lossless: Boolean)
private fun codec(value: String?): Encoding? = when (value?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim()) {
    "audio/flac", "audio/x-flac" -> Encoding("FLAC", true)
    "audio/alac", "audio/x-alac" -> Encoding("ALAC", true)
    "audio/raw" -> Encoding("PCM", true)
    "audio/mpeg", "audio/mp3" -> Encoding("MPEG audio", false)
    "audio/mp4a-latm", "audio/aac", "audio/aac-adts" -> Encoding("AAC", false)
    "audio/opus" -> Encoding("Opus", false)
    "audio/vorbis" -> Encoding("Vorbis", false)
    else -> null
}

private class Quality(file: AudioFile) {
    val encoding = codec(file.tags["Codec"] ?: file.tags["Media type"])
    val bitrate = file.tags["Bitrate (bps)"]?.toLongOrNull()?.takeIf { it > 0 }
    val rate = file.tags["Sample rate (Hz)"]?.toIntOrNull()?.takeIf { it > 0 }
    val depth = file.tags["Bit depth"]?.toIntOrNull()?.takeIf { it > 0 }
    val channels = file.tags["Channels"]?.toIntOrNull()?.takeIf { it > 0 }

    fun advantage(other: Quality): String? {
        val a = encoding ?: return null
        val b = other.encoding ?: return null
        if (channels != null && other.channels != null && channels != other.channels) return null
        if (rate != null && other.rate != null && rate < other.rate) return null
        if (a.lossless && !b.lossless) return "lossless ${a.name} compared with lossy ${b.name}"
        if (a.lossless && b.lossless && rate != null && other.rate != null && depth != null && other.depth != null) {
            if (depth >= other.depth && (depth > other.depth || rate > other.rate)) {
                return "${depth}-bit at $rate Hz compared with ${other.depth}-bit at ${other.rate} Hz"
            }
        }
        if (!a.lossless && a == b && rate == other.rate && channels == other.channels &&
            bitrate != null && other.bitrate != null && bitrate > other.bitrate * 1.05) {
            return "${a.name} at ${bitrate / 1000} kb/s compared with ${other.bitrate / 1000} kb/s"
        }
        return null
    }
}

private class Copies(val files: List<AudioFile>) {
    val first = files.first()
    val quality = Quality(first)
    val evidence = files.map(::TakeEvidence)
    fun agreesWith(other: Copies) = evidence.all { a -> other.evidence.all { b -> a.agreesWith(b) } }
}

internal fun suggestKeepers(group: SongGroup, mode: KeeperMode = KeeperMode.PER_TAKE): KeeperSuggestion {
    // Sort only for repeatable partitions and byte-identical representatives. Paths never rank fidelity.
    val copies = group.files.sortedBy { it.identity }.groupBy {
        it.digest?.takeIf(String::isNotBlank)?.let { hash -> "hash:$hash" } ?: "single:${it.identity}"
    }.values.map(::Copies)
    val takes = mutableListOf<MutableList<Copies>>()
    for (copy in copies) {
        val take = takes.firstOrNull { mode == KeeperMode.PER_SONG || it.all(copy::agreesWith) }
        if (take == null) takes.add(mutableListOf(copy)) else take.add(copy)
    }

    val keepers = mutableMapOf<String, String>()
    val unresolved = mutableSetOf<String>()
    val tiedPools = mutableMapOf<String, List<AudioFile>>()
    val reasons = mutableMapOf<String, String>()
    for (take in takes) {
        val pool = take.flatMap { it.files }
        val best = take.filter { item -> take.none { it.quality.advantage(item.quality) != null } }
        for (copy in take) {
            val id = copy.first.identity
            val better = best.firstNotNullOfOrNull { candidate ->
                candidate.quality.advantage(copy.quality)?.let { candidate.first to it }
            }
            val keeper = better?.first ?: copy.first
            val reason = when {
                better != null -> {
                    keepers[id] = keeper.identity
                    "Suggested for cleanup · ${keeper.filename} has ${better.second}."
                }
                take.size == 1 && copy.files.size == 1 -> "Keep · insufficient evidence that another file is the same take."
                best.size == 1 && copy in best -> {
                    val example = take.firstNotNullOfOrNull { copy.quality.advantage(it.quality) }
                    if (example != null) "Suggested keeper · $example."
                    else "Suggested keeper · byte-identical copies have matching SHA-256."
                }
                else -> {
                    unresolved += id
                    tiedPools[id] = pool
                    "Choose a keeper · encoding evidence is tied or insufficient."
                }
            }
            reasons[id] = reason
            for (duplicate in copy.files.drop(1)) {
                keepers[duplicate.identity] = keeper.identity
                reasons[duplicate.identity] = "Suggested for cleanup · byte-identical to ${copy.first.filename} (SHA-256)."
            }
        }
    }
    return KeeperSuggestion(keepers.keys.toSet(), unresolved, reasons, keepers, tiedPools)
}

private data class ManualChoice(val file: AudioFile, val selected: Boolean)
private data class SuggestedChoice(val file: AudioFile, val keeper: AudioFile)

internal class SelectionDraft private constructor(
    private val suggestions: Map<String, SuggestedChoice>,
    private val manual: Map<String, ManualChoice>,
) {
    constructor() : this(emptyMap(), emptyMap())

    val overrides = manual.mapValues { it.value.selected }
    val selected = suggestions.keys + overrides.filterValues { it }.keys

    fun savedReason(file: AudioFile): String? {
        if (file.identity in overrides) return "Your choice"
        val keeper = suggestions[file.identity]?.keeper ?: return null
        val why = if (file.digest != null && file.digest == keeper.digest) "identical file contents"
            else Quality(keeper).advantage(Quality(file))
        return listOfNotNull("Keeping ${keeper.filename}", why).joinToString(" · ")
    }

    fun toggle(file: AudioFile): SelectionDraft = choose(file, file.identity !in selected)
    fun keep(file: AudioFile): SelectionDraft = choose(file, false)

    fun resolveTie(keeper: AudioFile, pool: List<AudioFile>): SelectionDraft {
        require(keeper in pool)
        val pinned = keep(keeper)
        val next = pinned.suggestions.toMutableMap()
        for (file in pool) {
            if (file.identity !in pinned.manual) next[file.identity] = SuggestedChoice(file, keeper)
        }
        return SelectionDraft(next, pinned.manual)
    }

    private fun choose(file: AudioFile, selected: Boolean): SelectionDraft {
        val choices = suggestions.filterValues { it.file.identity != file.identity && (!selected || it.keeper.identity != file.identity) }
        return SelectionDraft(choices, manual + (file.identity to ManualChoice(file, selected)))
    }

    fun clear(group: SongGroup): SelectionDraft {
        val ids = group.files.mapTo(hashSetOf()) { it.identity }
        return SelectionDraft(suggestions.filterValues { it.file.identity !in ids && it.keeper.identity !in ids }, manual - ids)
    }

    fun apply(groups: List<SongGroup>, mode: KeeperMode = KeeperMode.PER_TAKE): SelectionDraft =
        applySuggestions(groups.map { it to suggestKeepers(it, mode) })

    fun applySuggestions(groups: List<Pair<SongGroup, KeeperSuggestion>>): SelectionDraft {
        val next = suggestions.toMutableMap()
        val choices = manual.toMutableMap()
        for ((group, suggestion) in groups) {
            val files = group.files.associateBy { it.identity }
            files.forEach { (id, file) ->
                next.remove(id)
                if (choices[id]?.file != file) choices.remove(id)
            }
            for ((id, keeper) in suggestion.keepersFor) {
                if (id !in choices && choices[keeper]?.selected != true) {
                    next[id] = SuggestedChoice(files.getValue(id), files.getValue(keeper))
                }
            }
            // Retain a user's resolution while this keeper remains one of the tied candidates.
            for (id in files.keys) {
                val prior = suggestions[id] ?: continue
                val keeper = prior.keeper.identity
                if (id !in choices && choices[keeper]?.selected == false &&
                    suggestion.tiedPools[keeper]?.contains(prior.file) == true) next[id] = prior
            }
        }
        return SelectionDraft(next, choices)
    }

    fun reconcile(files: List<AudioFile>, groups: List<SongGroup>? = null): SelectionDraft {
        if (suggestions.isEmpty() && manual.isEmpty()) return this
        val current = files.associateBy { it.identity }
        val membership = groups?.let { buildMap { it.forEachIndexed { index, group ->
            group.files.forEach { file -> put(file.identity, index) }
        } } }
        val safeSuggestions = suggestions.filterValues {
            current[it.file.identity] == it.file && current[it.keeper.identity] == it.keeper &&
                (membership == null || it.file.identity in membership && membership[it.file.identity] == membership[it.keeper.identity])
        }
        val safeChoices = manual.filterValues { current[it.file.identity] == it.file }
        return if (safeSuggestions.size == suggestions.size && safeChoices.size == manual.size) this
            else SelectionDraft(safeSuggestions, safeChoices)
    }

    fun snapshot(): List<StoredChoice> {
        val stamps = mutableMapOf<String, FileStamp>()
        fun stamp(file: AudioFile) = stamps.getOrPut(file.identity) { file.selectionStamp() }
        return buildList {
            manual.values.forEach { add(StoredChoice(stamp(it.file), it.selected, null)) }
            suggestions.values.forEach { add(StoredChoice(stamp(it.file), true, stamp(it.keeper))) }
        }
    }

    companion object {
        fun restore(records: List<StoredChoice>, files: List<AudioFile>): SelectionDraft {
            if (records.isEmpty()) return SelectionDraft()
            val current = files.associateBy { it.identity }
            val stamps = mutableMapOf<String, FileStamp>()
            fun resolve(stamp: FileStamp): AudioFile? {
                val file = current[stamp.id] ?: return null
                return file.takeIf { stamps.getOrPut(stamp.id) { file.selectionStamp() } == stamp }
            }
            val suggestions = mutableMapOf<String, SuggestedChoice>()
            val manual = mutableMapOf<String, ManualChoice>()
            for (record in records) {
                val file = resolve(record.file) ?: continue
                if (record.keeper == null) {
                    manual[file.identity] = ManualChoice(file, record.selected)
                } else {
                    val keeper = resolve(record.keeper) ?: continue
                    suggestions[file.identity] = SuggestedChoice(file, keeper)
                }
            }
            return SelectionDraft(suggestions, manual)
        }
    }
}
