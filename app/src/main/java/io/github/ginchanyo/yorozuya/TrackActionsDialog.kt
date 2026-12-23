package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun TrackActionsDialog(
    track: Track,
    isFavorite: Boolean,
    playlists: List<PlaylistEntity>,
    onToggleFavorite: () -> Unit,
    onAddTo: (PlaylistEntity) -> Unit,
    onEditTags: () -> Unit,
    onInfo: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(track.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        text = {
            LazyColumn {
                item {
                    ActionRow(
                        text = if (isFavorite) "Remove from favorites" else "Add to favorites",
                        onClick = onToggleFavorite,
                    )
                }
                item { ActionRow(text = "Edit tags & cover", onClick = onEditTags) }
                item { ActionRow(text = "Track info", onClick = onInfo) }
                if (playlists.isNotEmpty()) {
                    item { HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp)) }
                }
                items(playlists, key = { it.id }) { playlist ->
                    ActionRow(text = "Add to ${playlist.name}", onClick = { onAddTo(playlist) })
                }
                item {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
                    ActionRow(
                        text = "Delete from device",
                        color = MaterialTheme.colorScheme.error,
                        onClick = onDelete,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}

@Composable
private fun ActionRow(
    text: String,
    color: Color = Color.Unspecified,
    onClick: () -> Unit,
) {
    Text(
        text = text,
        color = color,
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
    )
}
