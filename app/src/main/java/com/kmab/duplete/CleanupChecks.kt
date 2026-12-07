package com.kmab.duplete

internal data class CleanupItem(val file: AudioFile, val keepers: List<AudioFile>)
internal enum class CleanupRoute { Trash, Permanent, Skip }
internal enum class CleanupStatus { Completed, Cancelled, Skipped, Failed, Unverified }
internal data class CleanupCheck(val item: CleanupItem, val route: CleanupRoute, val detail: String)
internal data class CleanupOutcome(val item: CleanupItem, val status: CleanupStatus, val detail: String)

internal data class CheckedFile(
    val identity: String,
    val filename: String,
    val size: Long?,
    val modified: Long?,
)

/** Provider identity and every piece of version evidence recorded by discovery must still agree. */
internal fun AudioFile.matchesForCleanup(current: CheckedFile): Boolean =
    identity == current.identity && filename.isNotEmpty() && filename == current.filename &&
        (size != null || modified != null || digest != null) &&
        (size == null || size == current.size) && (modified == null || modified == current.modified)

/** An empty list represents an explicit choice to remove every version. */
internal inline fun CleanupItem.hasLiveKeeper(marked: Set<String>, verified: (AudioFile) -> Boolean) =
    keepers.isEmpty() || keepers.any { keeper ->
        keeper.identity !in marked && keeper.id !in marked && verified(keeper)
    }

// AOSP may deliver a FileNotFoundException as an IllegalArgumentException across Binder.
// Its missing-row result differs from multiple matches, an inaccessible volume, or a denied query.
internal fun Exception.isMissingMediaRow(): Boolean {
    val causes = generateSequence<Throwable>(this) { it.cause }.toList()
    return causes.none { it is SecurityException } && causes.any {
        (it is IllegalArgumentException || it is java.io.FileNotFoundException || it is IllegalStateException) &&
            it.message.orEmpty().removePrefix("java.io.FileNotFoundException: ").startsWith("No item at content://media/")
    }
}
