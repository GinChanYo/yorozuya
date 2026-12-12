package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

// "Edit tags": corrections stored in Room (track_overrides), the audio file is never touched.
// original = tags from the file (shown as placeholders), current = what the app shows now (initial field values).
// onSave(null) = no corrections left -> the row is deleted
@Composable
fun EditTagsDialog(
    original: Track,
    current: Track,
    hasOverride: Boolean,
    onSave: (TrackOverrideEntity?) -> Unit,
    onDismiss: () -> Unit
) {
    // rememberSaveable: typed text survives Activity recreation (dark mode switch etc.)
    var title by rememberSaveable { mutableStateOf(current.title) }
    var artist by rememberSaveable { mutableStateOf(current.artist ?: "") }
    var album by rememberSaveable { mutableStateOf(current.album ?: "") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit tags") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // label - floating name of the field; placeholder - shown only while the field is empty,
                // and an empty field means "use the file tag", so it shows exactly that tag
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    singleLine = true,
                    label = { Text("Title") },
                    placeholder = { Text(original.title) },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    singleLine = true,
                    label = { Text("Artist") },
                    placeholder = { Text(original.artist ?: "") },
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    singleLine = true,
                    label = { Text("Album") },
                    placeholder = { Text(original.album ?: "") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val normTitle = normalized(title, original.title)
                    val normArtist = normalized(artist, original.artist)
                    val normAlbum = normalized(album, original.album)
                    // Nothing changed compared to what is shown -> just close: no write, no lyrics re-fetch
                    val unchanged = (normTitle ?: original.title) == current.title &&
                        (normArtist ?: original.artist) == current.artist &&
                        (normAlbum ?: original.album) == current.album
                    if (unchanged) {
                        onDismiss()
                        return@TextButton
                    }
                    val override = if (normTitle == null && normArtist == null && normAlbum == null) {
                        null
                    } else {
                        TrackOverrideEntity(
                            trackId = original.id,
                            title = normTitle,
                            artist = normArtist,
                            album = normAlbum
                        )
                    }
                    onSave(override)
                }
            ) {
                Text("Save")
            }
        },
        // The slot takes one composable, so Reset and Cancel share a Row.
        // Reset saves "no corrections" right away; disabled when the track has none
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { onSave(null) },
                    enabled = hasOverride
                ) {
                    Text("Reset")
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        }
    )
}

// Field text -> stored value: blank or equal to the file tag means "no correction" (null)
private fun normalized(value: String, original: String?): String? {
    val trimmed = value.trim()
    return trimmed.takeIf { it.isNotEmpty() && it != original }
}
