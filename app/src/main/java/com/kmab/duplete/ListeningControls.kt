package com.kmab.duplete

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

/** The player outlives rotation. It still goes quiet when the app leaves the screen or headphones unplug. */
@Composable
internal fun PausePlayerOffscreen(player: ReviewPlayer) {
    val context = LocalContext.current.applicationContext
    val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle
    DisposableEffect(player, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) player.pause()
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            context.unregisterReceiver(receiver)
        }
    }
}

// Keep this binding in the review itself so scrolling a lazy player row offscreen preserves playback.
@Composable
internal fun BindListeningFiles(player: ReviewPlayer, first: AudioFile, second: AudioFile? = null) {
    val token = remember(player) { Any() }
    DisposableEffect(player, token) { onDispose { player.unbind(token) } }
    DisposableEffect(player, token, first.id, second?.id) {
        player.bind(token, first.id, second?.id)
        onDispose {}
    }
}

internal class ListPlayback(private val player: ReviewPlayer, val state: State<ListeningState>) {
    fun toggle(file: AudioFile) = player.toggleFromList(this, file.id)
    fun seek(file: AudioFile, milliseconds: Long) = player.seek(file.id, milliseconds)
    fun close() = player.unbind(this)
}

@Composable
internal fun rememberListPlayback(player: ReviewPlayer, files: List<AudioFile>): ListPlayback {
    val state = player.state.collectAsState()
    val session = remember(player, files) { ListPlayback(player, state) }
    DisposableEffect(session) { onDispose { session.close() } }
    return session
}

/** Round play control for a list row. The row that is playing fills with the accent. */
@Composable
internal fun ListPlayButton(playback: ListPlayback, file: AudioFile) {
    val action by remember(playback, file.id) {
        derivedStateOf {
            val state = playback.state.value
            when {
                state.uri != file.id -> "Play"
                state.error != null -> "Retry"
                state.wantsPlay -> "Pause"
                else -> "Play"
            }
        }
    }
    val active = action == "Pause"
    FilledIconButton(onClick = { playback.toggle(file) }, modifier = Modifier.size(44.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = if (active) colors.accent else colors.surface2,
            contentColor = if (active) colors.onAccent else colors.text)) {
        ActionIcon(if (active) R.drawable.ic_listen_pause else R.drawable.ic_listen_play, "$action ${file.filename}", 18.dp)
    }
}

/** A slim position bar that can be dragged. Shows the drag target until the player catches up. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SeekBar(position: Long, duration: Long, enabled: Boolean, seek: (Long) -> Unit, modifier: Modifier = Modifier,
                     times: Boolean = true) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val upper = duration.coerceAtLeast(1).toFloat()
    val value = (dragging ?: position.toFloat()).coerceIn(0f, upper)
    val interaction = remember { MutableInteractionSource() }
    val tones = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent,
        inactiveTrackColor = colors.line2, disabledThumbColor = colors.line2, disabledActiveTrackColor = colors.line2,
        disabledInactiveTrackColor = colors.line)
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Slider(value, { dragging = it }, Modifier.weight(1f).height(28.dp).semantics {
            contentDescription = "Playback position"
            stateDescription = if (duration > 0) "${clockTime(value.toLong())} of ${clockTime(duration)}" else clockTime(value.toLong())
        }, enabled = enabled && duration > 0, valueRange = 0f..upper, onValueChangeFinished = {
            dragging?.let { seek(it.toLong()) }
            dragging = null
        }, colors = tones, interactionSource = interaction,
            thumb = { Box(Modifier.size(14.dp).background(if (enabled && duration > 0) colors.accent else colors.line2, CircleShape)) },
            track = { SliderDefaults.Track(it, Modifier.height(4.dp), enabled && duration > 0, tones,
                drawStopIndicator = null, thumbTrackGapSize = 0.dp) })
        if (times) Text(clockTime(value.toLong()) + " / " + (if (duration > 0) clockTime(duration) else "–:––"),
            style = Type.mono, color = colors.muted)
    }
}

@Composable
internal fun ListPlaybackProgress(playback: ListPlayback, file: AudioFile) {
    val state = playback.state.value
    if (state.uri != file.id) return
    state.error?.let { Text(it, Modifier.padding(top = 4.dp), style = Type.small, color = colors.remove) }
    if (state.error == null && (state.wantsPlay || state.position > 0))
        SeekBar(state.position, state.duration, state.ready, { playback.seek(file, it) }, Modifier.padding(top = 4.dp))
}

@Composable
internal fun ListeningControls(player: ReviewPlayer, first: AudioFile, second: AudioFile? = null) {
    val state by player.state.collectAsState()
    val active = if (second != null && state.uri == second.id) second else first
    val bound = active.id == state.uri
    val ready = bound && state.ready
    val status = when {
        !bound -> "loading"
        state.error != null -> "playback unavailable"
        state.playing -> "playing"
        !ready -> "loading"
        state.position == 0L -> "ready"
        else -> "paused"
    }
    Column(Modifier.fillMaxWidth().background(colors.surface, MaterialTheme.shapes.large).padding(18.dp)) {
        val side = if (second == null) "" else if (active == first) "version A, " else "version B, "
        Text(side + status, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            style = Type.mono, color = if (state.playing && bound) colors.accentText else colors.muted)
        Text(active.filename, Modifier.padding(top = 2.dp), style = Type.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (second != null) {
            Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Choice(active == first, "listen to A") { player.select(first.id) }
                Choice(active == second, "listen to B") { player.select(second.id) }
            }
        }
        if (bound) state.error?.let { Text(it, Modifier.padding(top = 8.dp), style = Type.small, color = colors.remove) }
        var dragging by remember(active.id) { mutableStateOf<Float?>(null) }
        val duration = if (bound) state.duration else 0L
        val value = dragging ?: (if (bound) state.position else 0L).toFloat()
        val upper = duration.coerceAtLeast(1).toFloat()
        Slider(value = value.coerceIn(0f, upper), onValueChange = { dragging = it },
            valueRange = 0f..upper, enabled = ready && duration > 0,
            colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent,
                inactiveTrackColor = colors.line2),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).semantics {
                contentDescription = "Playback position"
                stateDescription = if (duration > 0) "${clockTime(value.toLong())} of ${clockTime(duration)}"
                    else clockTime(value.toLong())
            },
            onValueChangeFinished = {
                dragging?.let { player.seek(active.id, it.toLong()) }
                dragging = null
            })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(clockTime(value.toLong()), style = Type.mono, color = colors.muted)
            Text(if (duration > 0) clockTime(duration) else "–:––", style = Type.mono, color = colors.muted)
        }
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically) {
            QuietButton("−5 s", { player.skip(active.id, -5000) }, Modifier.semantics { contentDescription = "Back five seconds" },
                enabled = ready, muted = true)
            val pausing = bound && state.wantsPlay
            PrimaryButton(if (pausing) "pause" else if (bound && state.error != null) "retry" else "play",
                { player.toggle(active.id) }, Modifier.widthIn(min = 128.dp),
                icon = if (pausing) R.drawable.ic_listen_pause else R.drawable.ic_listen_play, enabled = bound)
            QuietButton("+5 s", { player.skip(active.id, 5000) }, Modifier.semantics { contentDescription = "Forward five seconds" },
                enabled = ready, muted = true)
        }
        if (second != null) {
            Spacer(Modifier.height(8.dp))
            SwitchRow("switch at the same time", state.linked, player::setLinked,
                if (state.linked) "A and B share one position." else "Each version remembers its own position.")
        }
    }
}
