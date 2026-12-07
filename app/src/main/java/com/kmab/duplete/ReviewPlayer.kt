package com.kmab.duplete

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class ListeningState(
    val uri: String? = null,
    val duration: Long = 0,
    val position: Long = 0,
    val ready: Boolean = false,
    val wantsPlay: Boolean = false,
    val playing: Boolean = false,
    val linked: Boolean = true,
    val error: String? = null,
)

internal class ReviewPlayer(private val context: Context) {
    // Content providers can block while opening a file. Keep all decoder calls on one looper.
    private val thread = HandlerThread("Duplete listening").apply { start() }
    private val handler = Handler(thread.looper)
    private val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()
    private val positions = ListeningPositions()
    private val changes = MutableStateFlow(ListeningState())
    val state = changes.asStateFlow()
    private var current: ListeningState
        get() = changes.value
        set(value) { changes.value = value }

    private var owner: Any? = null
    private var files = emptyList<String>()
    private var decoder: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    // MediaPlayer reports seek completion without a timestamp. Serialize outstanding seeks.
    private var seeking = false
    private var nextSeek: Long? = null

    fun bind(token: Any, first: String, second: String?) {
        handler.post {
            val pair = listOfNotNull(first, second)
            val oldSlot = files.indexOf(current.uri)
            val sameReview = owner === token
            owner = token
            files = pair
            if (!sameReview) {
                reset()
                load(first, 0, false)
            } else if (current.uri !in pair) {
                switchTo(pair.getOrNull(oldSlot) ?: first)
            }
        }
    }

    fun unbind(token: Any) {
        handler.post { if (owner === token) clearSession() }
    }

    fun toggleFromList(token: Any, uri: String) {
        handler.post {
            if (owner === token && current.uri == uri) {
                toggleCurrent()
            } else {
                owner = token
                files = listOf(uri)
                reset()
                load(uri, 0, true)
            }
        }
    }

    fun clear() { handler.post { clearSession() } }

    private fun clearSession() {
        owner = null
        files = emptyList()
        reset()
    }

    private fun reset() {
        releaseDecoder()
        abandonFocus()
        positions.clear()
        current = ListeningState(linked = positions.linked)
    }

    fun close() {
        handler.post {
            clearSession()
            thread.quitSafely()
        }
    }

    fun setLinked(value: Boolean) { handler.post {
        positions.linked = value
        current = current.copy(linked = value)
    } }

    fun select(uri: String) { handler.post {
        if (uri in files && uri != current.uri) guarded { switchTo(uri) }
    } }

    private fun switchTo(uri: String) {
        refreshPosition()
        val at = positions.switch(current.uri, current.position, uri)
        load(uri, at, current.wantsPlay)
    }

    private fun load(uri: String, at: Long, play: Boolean) {
        releaseDecoder()
        current = ListeningState(uri = uri, position = at, wantsPlay = play, linked = positions.linked)
        try {
            val media = MediaPlayer()
            decoder = media
            media.setAudioAttributes(attributes)
            media.setOnErrorListener { instance, _, _ ->
                if (instance === decoder) fail()
                true
            }
            media.setOnPreparedListener { instance ->
                if (instance === decoder) guarded {
                    val duration = instance.duration.toLong().coerceAtLeast(0)
                    val target = limitPosition(current.position, duration)
                    current = current.copy(ready = true, duration = duration, position = target)
                    if (target > 0) seekInternal(target) else startIfRequested()
                }
            }
            media.setOnSeekCompleteListener { instance ->
                if (instance === decoder) guarded {
                    seeking = false
                    val pending = nextSeek
                    nextSeek = null
                    if (pending != null) seekInternal(pending)
                    else if (current.duration > 0 && current.position >= current.duration) pauseInternal()
                    else startIfRequested()
                }
            }
            media.setOnCompletionListener { instance ->
                if (instance === decoder && !seeking) {
                    current = current.copy(playing = false, wantsPlay = false, position = current.duration)
                    handler.removeCallbacks(tick)
                    abandonFocus()
                }
            }
            media.setDataSource(context, Uri.parse(uri))
            media.prepareAsync()
        } catch (_: Exception) {
            fail()
        }
    }

    fun toggle(uri: String) { handler.post {
        if (uri == current.uri) toggleCurrent()
    } }

    private fun toggleCurrent() {
        val uri = current.uri ?: return
        guarded {
            when {
                current.wantsPlay -> pauseInternal()
                decoder == null -> load(uri, current.position, true)
                else -> {
                    current = current.copy(wantsPlay = true, error = null)
                    if (current.ready && current.duration > 0 && current.position >= current.duration) seekInternal(0)
                    else startIfRequested()
                }
            }
        }
    }

    fun seek(uri: String, position: Long) { handler.post {
        if (uri == current.uri && current.ready) guarded { seekInternal(position) }
    } }

    fun skip(uri: String, delta: Long) { handler.post {
        if (uri == current.uri && current.ready) guarded {
            refreshPosition()
            seekInternal(current.position + delta)
        }
    } }

    private fun seekInternal(position: Long) {
        val target = limitPosition(position, current.duration)
        current = current.copy(position = target)
        if (seeking) {
            nextSeek = target
        } else {
            seeking = true
            decoder?.seekTo(target, MediaPlayer.SEEK_CLOSEST)
        }
    }

    private fun startIfRequested() {
        if (!current.ready || !current.wantsPlay || current.playing || seeking) return
        if (focus == null && !requestFocus()) {
            current = current.copy(wantsPlay = false, error = "Audio is busy. Try playing again.")
            return
        }
        decoder?.start()
        current = current.copy(playing = true)
        handler.post(tick)
    }

    private fun requestFocus(): Boolean {
        lateinit var request: AudioFocusRequest
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(attributes).setWillPauseWhenDucked(true)
            .setOnAudioFocusChangeListener({ change ->
                if (request === focus && change < 0) guarded { pauseInternal() }
            }, handler).build()
        if (audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        focus = request
        return true
    }

    fun pause() { handler.post { guarded { pauseInternal() } } }

    private fun pauseInternal() {
        if (current.playing) {
            decoder?.pause()
            refreshPosition()
        }
        current = current.copy(wantsPlay = false, playing = false)
        handler.removeCallbacks(tick)
        abandonFocus()
    }

    private val tick = object : Runnable {
        override fun run() {
            if (current.playing) guarded {
                refreshPosition()
                handler.postDelayed(this, 250)
            }
        }
    }

    private fun refreshPosition() {
        if (current.ready && current.playing && !seeking) {
            decoder?.let { current = current.copy(position = limitPosition(it.currentPosition.toLong(), current.duration)) }
        }
    }

    private fun releaseDecoder() {
        handler.removeCallbacks(tick)
        val previous = decoder
        decoder = null
        previous?.release()
        seeking = false
        nextSeek = null
    }

    private fun abandonFocus() {
        val previous = focus
        focus = null
        previous?.let(audio::abandonAudioFocusRequest)
    }

    private inline fun guarded(action: () -> Unit) {
        try { action() } catch (_: RuntimeException) { fail() }
    }

    private fun fail() {
        releaseDecoder()
        abandonFocus()
        current = current.copy(ready = false, playing = false, wantsPlay = false,
            error = "Couldn’t play this file. Check its location and access, then retry.")
    }
}
