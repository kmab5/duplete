package com.kmab.duplete

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable
internal fun rememberReviewPlayer(): ReviewPlayer {
    val context = LocalContext.current.applicationContext
    val lifecycle = (LocalActivity.current as ComponentActivity).lifecycle
    val player = remember(context, lifecycle) { ReviewPlayer(context) }
    DisposableEffect(player) {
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
            player.close()
        }
    }
    return player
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
    fun close() = player.unbind(this)
}

@Composable
internal fun rememberListPlayback(player: ReviewPlayer, files: List<AudioFile>): ListPlayback {
    val state = player.state.collectAsState()
    val session = remember(player, files) { ListPlayback(player, state) }
    DisposableEffect(session) { onDispose { session.close() } }
    return session
}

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
    IconButton(onClick = { playback.toggle(file) }) {
        ActionIcon(if (action == "Pause") R.drawable.ic_listen_pause else R.drawable.ic_listen_play,
            "$action ${file.filename}")
    }
}

@Composable
internal fun ListPlaybackError(playback: ListPlayback, file: AudioFile) {
    val error by remember(playback, file.id) {
        derivedStateOf { playback.state.value.takeIf { it.uri == file.id }?.error }
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
}

@Composable
internal fun ListeningControls(player: ReviewPlayer, first: AudioFile, second: AudioFile? = null) {
    val state by player.state.collectAsState()
    val active = if (second != null && state.uri == second.id) second else first
    val bound = active.id == state.uri
    val ready = bound && state.ready
    val status = when {
        !bound -> "Loading"
        state.error != null -> "Playback unavailable"
        state.playing -> "Playing"
        !ready -> "Loading"
        state.position == 0L -> "Ready"
        else -> "Paused"
    }
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            val side = if (second == null) "" else if (active == first) " · Version A" else " · Version B"
            Text(status + side, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(active.filename, style = MaterialTheme.typography.titleMedium)
            if (second != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(active == first, { player.select(first.id) }, { Text("Listen to A") })
                    FilterChip(active == second, { player.select(second.id) }, { Text("Listen to B") })
                }
                Row(Modifier.fillMaxWidth().toggleable(state.linked, role = Role.Switch, onValueChange = player::setLinked)
                    .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (state.linked) "Switch at the same time" else "Remember each position",
                        Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(checked = state.linked, onCheckedChange = null)
                }
            }
            if (bound) state.error?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error) }
            var dragging by remember(active.id) { mutableStateOf<Float?>(null) }
            val duration = if (bound) state.duration else 0L
            val value = dragging ?: (if (bound) state.position else 0L).toFloat()
            val upper = duration.coerceAtLeast(1).toFloat()
            Slider(value = value.coerceIn(0f, upper), onValueChange = { dragging = it },
                valueRange = 0f..upper, enabled = ready && duration > 0,
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Playback position"
                    stateDescription = if (duration > 0) "${clockTime(value.toLong())} of ${clockTime(duration)}"
                        else clockTime(value.toLong())
                },
                onValueChangeFinished = {
                    dragging?.let { player.seek(active.id, it.toLong()) }
                    dragging = null
                })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(clockTime(value.toLong()), style = MaterialTheme.typography.labelMedium)
                Text(if (duration > 0) clockTime(duration) else "–:––", style = MaterialTheme.typography.labelMedium)
            }
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically) {
                TextButton({ player.skip(active.id, -5000) }, enabled = ready,
                    modifier = Modifier.semantics { contentDescription = "Back five seconds" }) { Text("−5 s") }
                Button({ player.toggle(active.id) }, enabled = bound) {
                    val pausing = bound && state.wantsPlay
                    Icon(painterResource(if (pausing) R.drawable.ic_listen_pause else R.drawable.ic_listen_play),
                        null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (pausing) "Pause" else if (state.error != null) "Retry" else "Play")
                }
                TextButton({ player.skip(active.id, 5000) }, enabled = ready,
                    modifier = Modifier.semantics { contentDescription = "Forward five seconds" }) { Text("+5 s") }
            }
        }
    }
}

private fun clockTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
}
