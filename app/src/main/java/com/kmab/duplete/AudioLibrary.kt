package com.kmab.duplete

import android.app.Application
import android.content.ContentUris
import android.provider.MediaStore
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AudioFile(
    val id: String,
    val tagTitle: String?,
    val filename: String,
    val folder: String,
    val artist: String?,
) {
    val title = tagTitle?.takeIf { it.isNotBlank() } ?: filename.ifBlank { "Untitled audio" }
}

sealed interface LibraryState {
    data object Ready : LibraryState
    data class Scanning(val found: Int) : LibraryState
    data class Results(val files: List<AudioFile>) : LibraryState
    data class Failed(val message: String) : LibraryState
}

class AudioLibrary(application: Application) : AndroidViewModel(application) {
    private val mutableState = MutableStateFlow<LibraryState>(LibraryState.Ready)
    val state = mutableState.asStateFlow()
    private var job: Job? = null

    fun forgetResults() {
        job?.cancel()
        mutableState.value = LibraryState.Ready
    }

    fun scan() {
        if (job?.isActive == true) return
        mutableState.value = LibraryState.Scanning(0)
        job = viewModelScope.launch {
            try {
                val files = withContext(Dispatchers.IO) { readLibrary() }
                mutableState.value = LibraryState.Results(files)
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                mutableState.value = LibraryState.Failed("Audio access changed. Check the permission and try again.")
            } catch (error: Exception) {
                mutableState.value = LibraryState.Failed("Android couldn’t finish reading the audio library. Try scanning again.")
            }
        }
    }

    private suspend fun readLibrary(): List<AudioFile> {
        val context = getApplication<Application>()
        val columns = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.RELATIVE_PATH,
        )
        val files = mutableListOf<AudioFile>()
        for (volume in MediaStore.getExternalVolumeNames(context).sorted()) {
            currentCoroutineContext().ensureActive()
            val uri = MediaStore.Audio.Media.getContentUri(volume)
            val cursor = checkNotNull(context.contentResolver.query(uri, columns, null, null, null))
            cursor.use {
                while (it.moveToNext()) {
                    currentCoroutineContext().ensureActive()
                    val filename = it.getString(1).orEmpty()
                    val artist = it.getString(3)?.takeUnless { value -> value.isBlank() || value == MediaStore.UNKNOWN_STRING }
                    files += AudioFile(
                        id = ContentUris.withAppendedId(uri, it.getLong(0)).toString(),
                        tagTitle = it.getString(2),
                        filename = filename,
                        folder = it.getString(4).orEmpty(),
                        artist = artist,
                    )
                    if (files.size % 100 == 0) {
                        withContext(Dispatchers.Main.immediate) { mutableState.value = LibraryState.Scanning(files.size) }
                    }
                }
            }
        }
        return files.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, AudioFile::title).thenBy(AudioFile::id))
    }
}
