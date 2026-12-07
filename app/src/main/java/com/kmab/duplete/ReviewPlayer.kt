package com.kmab.duplete

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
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
    private var decoder: Engine? = null
    private var focus: AudioFocusRequest? = null
    // The platform player reports seek completion without a timestamp. Serialize outstanding seeks.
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

    /** One decoder for one file. Events from a decoder that has been replaced are ignored. */
    private abstract inner class Engine {
        abstract fun start()
        abstract fun pause()
        abstract fun seekTo(milliseconds: Long)
        abstract val position: Long
        abstract fun release()

        protected fun prepared(length: Long) {
            if (this === decoder) guarded {
                val duration = length.coerceAtLeast(0)
                val target = limitPosition(current.position, duration)
                current = current.copy(ready = true, duration = duration, position = target)
                if (target > 0) seekInternal(target) else startIfRequested()
            }
        }

        protected fun seekDone() {
            if (this === decoder) guarded {
                seeking = false
                val pending = nextSeek
                nextSeek = null
                if (pending != null) seekInternal(pending)
                else if (current.duration > 0 && current.position >= current.duration) pauseInternal()
                else startIfRequested()
            }
        }

        protected fun completed() {
            if (this === decoder && !seeking) {
                current = current.copy(playing = false, wantsPlay = false, position = current.duration)
                handler.removeCallbacks(tick)
                abandonFocus()
            }
        }
    }

    /** Android's own player. Quick to start and right for most files. */
    private inner class PlatformEngine(uri: String) : Engine() {
        private val media = MediaPlayer()
        init {
            try {
                media.setAudioAttributes(attributes)
                media.setOnErrorListener { _, _, _ -> if (this === decoder) retryWithExtractor(); true }
                media.setOnPreparedListener { prepared(it.duration.toLong()) }
                media.setOnSeekCompleteListener { seekDone() }
                media.setOnCompletionListener { completed() }
                media.setDataSource(context, Uri.parse(uri))
                media.prepareAsync()
            } catch (error: Exception) {
                media.release()
                throw error
            }
        }
        override fun start() = media.start()
        override fun pause() = media.pause()
        override fun seekTo(milliseconds: Long) = media.seekTo(milliseconds, MediaPlayer.SEEK_CLOSEST)
        override val position get() = media.currentPosition.toLong()
        override fun release() = media.release()
    }

    /**
     * Media3 reads containers itself, so it plays files the platform player refuses: MP3s with damaged
     * headers, unusual M4A layouts, FLAC, Ogg, Opus, WAV, AMR and Matroska audio.
     */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private inner class ExtractorEngine(uri: String) : Engine() {
        private var announced = false
        private val media = ExoPlayer.Builder(context).setLooper(thread.looper).build()
        init {
            media.addListener(object : Player.Listener {
                override fun onPlaybackStateChanged(playbackState: Int) {
                    if (playbackState == Player.STATE_READY && !announced) {
                        announced = true
                        prepared(media.duration.takeIf { it != C.TIME_UNSET } ?: 0)
                    } else if (playbackState == Player.STATE_ENDED) completed()
                }
                override fun onPlayerError(error: PlaybackException) {
                    if (this@ExtractorEngine === decoder) fail(when (error.errorCode) {
                        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED ->
                            "This phone has no decoder for this file’s format."
                        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED, PlaybackException.ERROR_CODE_DECODING_FAILED ->
                            "This file is damaged and can’t be played."
                        else -> null
                    })
                }
            })
            media.setMediaItem(MediaItem.fromUri(Uri.parse(uri)))
            media.prepare()
        }
        override fun start() = media.play()
        override fun pause() = media.pause()
        override fun seekTo(milliseconds: Long) {
            media.seekTo(milliseconds)
            // Media3 queues seeks itself, so the next one can go out straight away.
            handler.post { seekDone() }
        }
        override val position get() = media.currentPosition
        override fun release() = media.release()
    }

    private fun load(uri: String, at: Long, play: Boolean, extractor: Boolean = false) {
        releaseDecoder()
        current = ListeningState(uri = uri, position = at, wantsPlay = play, linked = positions.linked)
        try {
            decoder = if (extractor) ExtractorEngine(uri) else PlatformEngine(uri)
        } catch (_: Exception) {
            if (extractor) fail() else load(uri, at, play, true)
        }
    }

    private fun retryWithExtractor() {
        val uri = current.uri ?: return fail()
        if (current.playing) refreshPosition()
        load(uri, current.position, current.wantsPlay, true)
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
            decoder?.seekTo(target)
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
            decoder?.let { current = current.copy(position = limitPosition(it.position, current.duration)) }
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

    private fun fail(reason: String? = null) {
        releaseDecoder()
        abandonFocus()
        current = current.copy(ready = false, playing = false, wantsPlay = false,
            error = reason ?: "Couldn’t play this file. Check its location and access, then retry.")
    }
}
