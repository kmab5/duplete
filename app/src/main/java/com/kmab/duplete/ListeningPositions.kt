package com.kmab.duplete

internal class ListeningPositions {
    private val bookmarks = mutableMapOf<String, Long>()
    var linked = true

    fun remember(file: String, milliseconds: Long) {
        bookmarks[file] = milliseconds.coerceAtLeast(0)
    }

    fun switch(from: String?, position: Long, to: String): Long {
        if (from != null) remember(from, position)
        return if (linked && from != null) position.coerceAtLeast(0) else bookmarks[to] ?: 0L
    }

    fun clear() = bookmarks.clear()
}

internal fun limitPosition(milliseconds: Long, duration: Long): Long =
    if (duration > 0) milliseconds.coerceIn(0L, duration) else milliseconds.coerceAtLeast(0L)
