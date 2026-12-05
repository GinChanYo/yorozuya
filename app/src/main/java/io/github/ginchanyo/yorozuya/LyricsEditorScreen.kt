package io.github.ginchanyo.yorozuya

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp


@Composable
fun LyricsEditorScreen(
    track: Track,
    initialText: String,
    player: PlayerState,
    showMessage: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onClose)

    // rememberSaveable differs from "remember" because it survives screen rotation and recreation in Activity
    var text by rememberSaveable { mutableStateOf(initialText) }
    val lines = remember(text) { textToEditorLines(text) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Editing session: started from the editor's own play button. Stamping and seeking work only while
    // the edited track is the one playing (the notification's "next" can still switch tracks)
    var started by rememberSaveable { mutableStateOf(false) }
    val active = started && player.currentTrackId == track.id

    // Key Unit - runs once when the editor appears, onDispose when it leaves
    DisposableEffect(Unit) {
        player.fastPolling = true
        onDispose { player.fastPolling = false }
    }
    // Derived from state, not set in onClick: while a session runs the track pauses at its end instead of
    // moving to the next one. Restarts on "started" change and after recreation (rotation), resets on close
    DisposableEffect(started) {
        if (started) player.setPauseAtEnd(true)
        onDispose { player.setPauseAtEnd(false) }
    }

    Column(
        modifier
            .fillMaxSize()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Close")
            }
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                SegmentedButton(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                ) { Text("Plain") }
                SegmentedButton(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                ) { Text("Synced") }
            }
            IconButton(onClose) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Apply")
            }
        }
        when (tab) {
            0 -> OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(8.dp)
            )

            // Synced tab: lines on top, player controls at the bottom (Plain doesn't need them)
            1 -> Column(Modifier.weight(1f)) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(lines) { line ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = line.timeMs?.let { formatLrcTime(it) } ?: "--:--.--",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = line.text.ifEmpty { "♪" },
                                style = MaterialTheme.typography.bodyLarge,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
                EditorPlayerBar(
                    player = player,
                    active = active,
                    onStart = {
                        if (player.playFromStart(track.id)) started = true
                        else showMessage("Track is not in the queue")
                    }
                )
            }
        }
    }
}

// Bottom controls of the Synced tab. Until a session is active only play works (it starts the edited track);
// seek bar and -/+5 s appear/enable once the edited track is playing
@Composable
private fun EditorPlayerBar(
    player: PlayerState,
    active: Boolean,
    onStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (active) PlayerSeekBar(player = player)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { player.seekTo((player.position - 5_000).coerceAtLeast(0)) },
                enabled = active
            ) {
                Icon(painterResource(R.drawable.ic_fast_rewind), contentDescription = "Back 5 seconds")
            }
            IconButton(
                onClick = {
                    if (!active) onStart()
                    else {
                        // Paused at the end by pauseAtEndOfMediaItems: play() alone would move to the next track
                        val atEnd = player.duration > 0 && player.duration - player.position <= 500
                        if (!player.isPlaying && atEnd) player.seekTo(0)
                        player.togglePlayPause()
                    }
                }
            ) {
                Icon(
                    painterResource(if (active && player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (active && player.isPlaying) "Pause" else "Play"
                )
            }
            IconButton(
                onClick = { player.seekTo(player.position + 5_000) },
                enabled = active
            ) {
                Icon(painterResource(R.drawable.ic_fast_forward), contentDescription = "Forward 5 seconds")
            }
        }
    }
}