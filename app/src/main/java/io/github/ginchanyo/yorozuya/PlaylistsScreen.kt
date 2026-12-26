package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Alignment

// The "Lists" tab as a whole: the list of playlists, or one opened list (Favorites or a playlist).
// It decides what an opened list allows - Favorites can't be renamed or deleted - and leaves the database
// to AppScaffold: every change goes out as a callback carrying the list it belongs to
@Composable
fun PlaylistsTab(
    opened: PlaylistTarget?,
    playlists: List<PlaylistEntity>,
    favoritesCount: Int,
    counts: Map<Long, Int>,
    openedTracks: List<Track>,
    player: PlayerState,
    detailListState: LazyListState,
    // null = back to the list of playlists
    onOpen: (PlaylistTarget?) -> Unit,
    onCreate: (String) -> Unit,
    onDelete: (PlaylistTarget.Custom) -> Unit,
    onRemoveTrack: (PlaylistTarget, Track) -> Unit,
    onRename: (PlaylistTarget.Custom, String) -> Unit,
    onReorder: (PlaylistTarget, List<Long>) -> Unit,
) {
    if (opened == null) {
        PlaylistsScreen(
            playlists = playlists,
            favoritesCount = favoritesCount,
            onOpen = onOpen,
            onCreate = onCreate,
            counts = counts
        )
        return
    }
    // as? - safe cast: the playlist itself, or null for Favorites. A null callback hides the action
    val custom = opened as? PlaylistTarget.Custom
    PlaylistDetailScreen(
        title = opened.title(playlists),
        tracks = openedTracks,
        source = opened.queueSource,
        player = player,
        listState = detailListState,
        onBack = { onOpen(null) },
        onDelete = if (custom != null) { { onDelete(custom) } } else null,
        onRemoveTrack = { track -> onRemoveTrack(opened, track) },
        onRename = if (custom != null) { { name -> onRename(custom, name) } } else null,
        onReorder = { ids -> onReorder(opened, ids) },
    )
}

// "Lists" tab: header, Favorites, custom playlists with track counts, "New Playlist".
// Knows nothing about the database: data comes in, taps go out as callbacks.
// Backup import/export moved to the Settings screen
@Composable
fun PlaylistsScreen(
    playlists: List<PlaylistEntity>,
    favoritesCount: Int,
    onOpen: (PlaylistTarget) -> Unit,
    onCreate: (String) -> Unit,
    counts: Map<Long, Int>,
    modifier: Modifier = Modifier
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    // Column - fixed header on top, the list takes the rest (weight below)
    Column(modifier = modifier.fillMaxSize()) {
        // Header: title only; Row + weight(1f) kept so buttons can be added at the right edge later.
        // heightIn(min = 48.dp) - same height as when it held IconButtons, so the list doesn't jump
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "Playlists",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
        }
        // weight(1f) - the list gets all height left under the header and scrolls inside it
        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                PlaylistRow(
                    name = "Favorites",
                    subtitle = "$favoritesCount tracks",
                    onClick = { onOpen(PlaylistTarget.Favorites) }
                )
            }
            items(playlists, key = { it.id }) { playlist ->
                val count = counts[playlist.id] ?: 0
                PlaylistRow(
                    name = playlist.name,
                    subtitle = "$count ${if (count == 1) "track" else "tracks"}",
                    onClick = { onOpen(PlaylistTarget.Custom(playlist.id)) }
                )
            }
            item {
                TextButton(
                    onClick = { showCreateDialog = true },
                    modifier = Modifier.padding(horizontal = 8.dp)
                ) { Text("+ New Playlist") }
            }
        }
        if (showCreateDialog) {
            PlaylistNameDialog(
                title = "New playlist",
                confirmLabel = "Create",
                onConfirm = { name ->
                    showCreateDialog = false
                    onCreate(name)
                },
                onDismiss = { showCreateDialog = false }
            )
        }
    }
}

@Composable
private fun PlaylistRow(name: String, subtitle: String?, onClick: () -> Unit){
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ){
        Text(name, style = MaterialTheme.typography.bodyLarge)
        if (subtitle != null){
            Text(subtitle, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun PlaylistNameDialog(
    title: String,
    confirmLabel: String,
    initialName: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember {mutableStateOf(initialName)}
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {Text(title)},
        text = {OutlinedTextField(
            value = name,
            onValueChange = { name = it},
            singleLine = true,
            placeholder = {Text("Name")}
        )},
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim())},
                enabled = name.isNotBlank()
            ) {Text(confirmLabel)}
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {Text("Cancel")}
        }
    )
}
