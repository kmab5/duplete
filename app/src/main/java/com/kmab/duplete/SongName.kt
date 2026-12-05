package com.kmab.duplete

import java.text.Normalizer
import java.util.Locale

internal data class SongName(val title: String, val artist: String?, val origin: String, val version: String?, val filenameTitle: String)
private val separators = Regex("""\s+[-–—|]\s+""")
private val prefix = Regex("""(?i)^(?:(?:www\.)?[\w.-]+\.(?:com|net|org)\s*[-–—:]\s*|\d{1,3}(?:[.-]\d{1,2})?\s*[.)_–—-]\s*|0\d{1,2}\s+(?=\S))""")
private val suffix = Regex("""(?i)\s*(?:[\[(](?:official\s+(?:music\s+)?(?:video|audio)|lyrics?(?:\s+video)?|\d{2,3}\s*kbps|hd|hq|\d+)[\])]|[- ]+(?:official music video|official audio))\s*$""")
private val generic = Regex("""(?i)^(?:track|audio|download|unknown|untitled|recording)[\s_.-]*\d*$|^\d+$""")
private val versionWords = Regex("""(?i)\b(live|remaster(?:ed)?|acoustic|remix|cover|instrumental|radio edit|demo|bootleg|karaoke|sped up|slowed)\b""")
private val qualifier = Regex("""\s*[\[(]([^)\]]+)[)\]]|\s+[-–—]\s+(.+)$""")
private val marks = Regex("""\p{M}+""")
private val nonWords = Regex("""[^\p{L}\p{N}]+""")

internal fun folded(value: String): String = nonWords.replace(
    marks.replace(Normalizer.normalize(value.lowercase(Locale.ROOT), Normalizer.Form.NFD), ""), " ",
).trim()

private fun clean(value: String): String {
    var name = value.replace('_', ' ').trim()
    while (true) {
        val next = suffix.replace(prefix.replaceFirst(name, ""), "").trim()
        if (next == name || next.isBlank()) return name
        name = next
    }
}

internal fun baseSong(value: String): String = qualifier.replace(value) { part ->
    if (versionWords.containsMatchIn(part.value) || Regex("""(?i)\b(?:feat\.?|ft\.)\s""").containsMatchIn(part.value)) "" else part.value
}.trim()

internal fun identifySong(tag: String?, filename: String, artist: String?, embedded: Boolean = false): SongName {
    val stem = filename.substringBeforeLast('.', filename)
    val credit = artist?.takeIf { it.isNotBlank() }
    val cleaned = clean(stem)
    val split = when {
        credit != null && cleaned.startsWith("$credit-", true) -> listOf(credit, cleaned.substring(credit.length + 1).trim())
        credit != null && cleaned.endsWith("-$credit", true) -> listOf(cleaned.dropLast(credit.length + 1).trim(), credit)
        else -> separators.split(cleaned)
    }
    val parts = if (split.size == 2 && versionWords.find(split.last())?.range?.first == 0) listOf(cleaned) else split
    val meaningfulTag = tag?.trim()?.takeUnless { it.isBlank() || generic.matches(it) || !embedded && it.equals(stem, true) }
    val reversed = parts.size > 1 && (
        (credit != null && folded(parts.last()) == folded(credit)) ||
        (meaningfulTag != null && folded(meaningfulTag) == folded(parts.first()))
    )
    val inferredArtist = when {
        parts.size < 2 -> null
        reversed -> parts.last()
        else -> parts.first()
    }
    val filenameTitle = when {
        parts.size < 2 -> parts.first()
        reversed -> parts.dropLast(1).joinToString(" - ")
        else -> parts.drop(1).joinToString(" - ")
    }
    val tagged = meaningfulTag ?: tag?.takeIf { it.isNotBlank() && !generic.matches(it) && parts.size == 1 && clean(stem) == it }
    val name = tagged ?: if (generic.matches(filenameTitle)) filename else filenameTitle.ifBlank { "Untitled audio" }
    val version = listOf(name, filenameTitle).firstNotNullOfOrNull { candidate ->
        qualifier.findAll(candidate).firstOrNull { versionWords.containsMatchIn(it.value) }?.value?.trim(' ', '-', '–', '—', '(', ')', '[', ']')
    }
    return SongName(name, credit ?: inferredArtist, if (tagged != null) "Title tag" else "Filename", version, filenameTitle)
}
