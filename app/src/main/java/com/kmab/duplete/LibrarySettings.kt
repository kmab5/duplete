package com.kmab.duplete

import android.content.SharedPreferences

enum class LibraryOrder(val label: String) { Title("Title"), Filename("Filename"), Folder("Folder") }

data class LibrarySettings(
    val deviceAudio: Boolean = true,
    val nestedFolders: Boolean = true,
    val autoScan: Boolean = true,
    val order: LibraryOrder = LibraryOrder.Title,
    val descending: Boolean = false,
    val showArtist: Boolean = true,
    val showFolder: Boolean = true,
    val compact: Boolean = false,
    val pageSize: Int = 40,
    val theme: ThemeMode = ThemeMode.System,
) {
    fun arrange(files: List<AudioFile>): List<AudioFile> {
        if (order == LibraryOrder.Title && !descending) return files // Scanner already orders by title.
        val byField = compareBy<AudioFile, String>(String.CASE_INSENSITIVE_ORDER) {
            when (order) {
                LibraryOrder.Title -> it.title
                LibraryOrder.Filename -> it.filename
                LibraryOrder.Folder -> it.folder
            }
        }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
        return files.sortedWith(if (descending) byField.reversed() else byField)
    }

    fun save(to: SharedPreferences) {
        to.edit().putBoolean("device", deviceAudio).putBoolean("nested", nestedFolders)
            .putBoolean("auto", autoScan).putString("order", order.name)
            .putBoolean("descending", descending).putBoolean("artist", showArtist)
            .putBoolean("folder", showFolder).putBoolean("compact", compact).putInt("pageSize", pageSize).putString("theme", theme.name).apply()
    }

    companion object {
        fun read(from: SharedPreferences) = LibrarySettings(
            deviceAudio = from.getBoolean("device", true),
            nestedFolders = from.getBoolean("nested", true),
            autoScan = from.getBoolean("auto", true),
            order = LibraryOrder.entries.find { it.name == from.getString("order", null) } ?: LibraryOrder.Title,
            descending = from.getBoolean("descending", false),
            showArtist = from.getBoolean("artist", true),
            showFolder = from.getBoolean("folder", true),
            compact = from.getBoolean("compact", false),
            pageSize = from.getInt("pageSize", 40).takeIf { it in listOf(20, 40, 80) } ?: 40,
            theme = ThemeMode.entries.find { it.name == from.getString("theme", null) } ?: ThemeMode.System,
        )
    }
}
