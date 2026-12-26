package io.github.ginchanyo.yorozuya

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri

// Cover change from the dialog, applied on Save to one track or (wholeAlbum) every track of its album.
// newCover - picked image, copied into app storage on Save (replaces a custom cover); removeCustom - drop the
// custom cover; hideFileCover - true = hide the cover from the files, false = show it again, null = untouched.
// releaseGroupMbid - where a MusicBrainz pick came from. The custom cover and the hidden flag are independent
data class CoverEdit(
    val newCover: Uri? = null,
    val removeCustom: Boolean = false,
    val hideFileCover: Boolean? = null,
    val wholeAlbum: Boolean,
    val releaseGroupMbid: String? = null,
)

// "Edit tags & cover": corrections stored in Room (track_overrides + custom artwork), the audio file is never touched.
// original = tags from the file (shown as placeholders), current = what the app shows now (initial field values).
// onSave(override, tagsChanged, cover): tagsChanged false -> tags not written (no needless lyrics re-fetch),
// cover null -> cover untouched. Reset = onSave(null, true, null): tag corrections deleted, cover kept.
// albumSize - tracks with the same album + artist, for the "whole album" checkbox
@Composable
fun EditTagsDialog(
    original: Track,
    current: Track,
    hasOverride: Boolean,
    albumSize: Int,
    onSave: (TrackOverrideEntity?, Boolean, CoverEdit?) -> Unit,
    onDismiss: () -> Unit,
) {
    // rememberSaveable: typed text and cover choices survive Activity recreation (dark mode switch etc.)
    var title by rememberSaveable { mutableStateOf(current.title) }
    var artist by rememberSaveable { mutableStateOf(current.artist ?: "") }
    var album by rememberSaveable { mutableStateOf(current.album ?: "") }
    var albumArtist by rememberSaveable { mutableStateOf(current.albumArtist ?: "") }
    var genre by rememberSaveable { mutableStateOf(current.genre ?: "") }
    // Extra tags start collapsed, but open right away when this track already has a correction in them,
    // so a saved value is never hidden behind a tap (a field differs from the file tag = there is an override)
    var showMore by rememberSaveable {
        mutableStateOf(current.albumArtist != original.albumArtist || current.genre != original.genre)
    }
    // Release group the picked cover came from (MusicBrainz search only); travels in CoverEdit and is
    // stored on Save, so "Fill from MusicBrainz" later needs no search of its own
    var pickedMbid by rememberSaveable { mutableStateOf<String?>(null) }
    // Cover state: picked image (not saved yet), ✕ pressed, "whole album" checkbox. Uri is Parcelable -> saveable
    var pickedUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var removeCover by rememberSaveable { mutableStateOf(false) }
    // Whether the cover from the files will be hidden after Save; starts as it is now
    var hidden by rememberSaveable { mutableStateOf(current.artworkHidden) }
    var applyToAlbum by rememberSaveable { mutableStateOf(false) }
    // MusicBrainz search dialog open
    var showCoverSearch by rememberSaveable { mutableStateOf(false) }

    // System Photo Picker: no permission needed, the app gets temporary read access to the picked image only.
    // Enough for us: the image is copied into app storage on Save. uri null = picker closed without a choice
    val pickImage = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            pickedUri = uri
            removeCover = false
            // An image from the phone says nothing about a release group: forget an mbid picked before it,
            // or this cover would be stored together with someone else's release id
            pickedMbid = null
        }
    }

    // Whether the files hold a cover at all (embedded or cover.jpg) - only then is there something to hide.
    // Asked once per track: loadThumbnail is disk work, hasFileArtwork runs it on IO
    val context = LocalContext.current
    val hasFileArt by produceState(initialValue = false, current.uri) {
        value = hasFileArtwork(context, current.uri)
    }

    // The custom cover after Save: the picked image, else the saved one unless ✕ removed it
    val customAfterSave: Any? = pickedUri ?: current.customArtwork.takeIf { !removeCover }
    // Thumbnail shows what Save would give: the custom cover, else the file's own art - or ♪ when it's hidden
    val previewModel: Any? = customAfterSave ?: if (hidden) null else TrackArtwork(current.uri)
    // ✕ takes off the top layer: a picked image or the custom cover first; with neither, the cover from the files
    val showClearCover = customAfterSave != null || (!hidden && hasFileArt)
    // A hidden file cover can be brought back; it only matters while no custom cover sits on top of it
    val showRestoreFileCover = customAfterSave == null && hidden
    val hasCoverChange = pickedUri != null || removeCover || hidden != current.artworkHidden

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit tags & cover") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CoverRow(
                    previewModel = previewModel,
                    showClear = showClearCover,
                    onClear = {
                        if (customAfterSave != null) {
                            // One tap drops both a pending pick and the saved custom cover under it
                            pickedUri = null
                            removeCover = current.customArtwork != null
                        } else {
                            hidden = true
                        }
                    },
                    onFromPhone = {
                        pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    },
                    onMusicBrainz = { showCoverSearch = true },
                )

                if (showRestoreFileCover) {
                    TextButton(onClick = { hidden = false }) {
                        Text("Show file cover")
                    }
                }

                // Only with a pending cover change and an album of more than one track
                if (hasCoverChange && albumSize > 1) {
                    ApplyToAlbumRow(
                        checked = applyToAlbum,
                        albumSize = albumSize,
                        onCheckedChange = { applyToAlbum = it },
                    )
                }

                TagInput("Title", title, { title = it }, fileTag = original.title)
                TagInput("Artist", artist, { artist = it }, fileTag = original.artist)
                TagInput("Album", album, { album = it }, fileTag = original.album)

                TextButton(onClick = { showMore = !showMore }) {
                    Text(if (showMore) "Hide extra tags" else "More tags")
                }

                if (showMore) {
                    TagInput("Album artist", albumArtist, { albumArtist = it }, fileTag = original.albumArtist)
                    TagInput("Genre", genre, { genre = it }, fileTag = original.genre)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val override = buildOverride(original, title, artist, album, albumArtist, genre)
                    // Nothing changed compared to what is shown -> no tag write, no lyrics re-fetch
                    val tagsChanged = !showsSameTags(override, original, current)
                    // Pending cover change -> CoverEdit; nothing touched -> null
                    val cover = if (hasCoverChange) {
                        CoverEdit(
                            newCover = pickedUri,
                            removeCustom = removeCover && pickedUri == null,
                            hideFileCover = hidden.takeIf { it != current.artworkHidden },
                            wholeAlbum = applyToAlbum,
                            // Only with the pick it belongs to: ✕ on a MusicBrainz pick leaves pickedMbid behind
                            releaseGroupMbid = pickedMbid.takeIf { pickedUri != null },
                        )
                    } else {
                        null
                    }
                    if (!tagsChanged && cover == null) {
                        onDismiss()
                        return@TextButton
                    }
                    onSave(override, tagsChanged, cover)
                },
            ) {
                Text("Save")
            }
        },
        // The slot takes one composable, so Reset and Cancel share a Row.
        // Reset saves "no corrections" right away; disabled when the track has none
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(
                    onClick = { onSave(null, true, null) },
                    enabled = hasOverride,
                ) {
                    Text("Reset")
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel")
                }
            }
        },
    )

    // Opens over this dialog, its fields prefilled with what this form says now (a just-corrected album
    // included); the search itself starts only from its Search button. A blank album is no problem - the search
    // falls back to the song (Song field). The pick goes into the same pickedUri as a phone image:
    // preview in the thumbnail, downloaded and saved on Save. 500px - enough for the Now screen
    if (showCoverSearch) {
        CoverSearchDialog(
            initialAlbum = album,
            initialTitle = title,
            initialArtist = artist,
            onPick = { candidate ->
                pickedUri = coverArtUrl(candidate.mbid, 500).toUri()
                pickedMbid = candidate.mbid
                // A release group's title is the album's name, so picking its cover fills the field too -
                // the value is only typed into the form, Save is still what stores it, Cancel still drops it.
                // Singles are named after the song itself, which in an album tag is just noise
                if (!candidate.type.equals("Single", ignoreCase = true)) {
                    album = candidate.title
                }
                removeCover = false
                showCoverSearch = false
            },
            onDismiss = { showCoverSearch = false },
        )
    }
}

// True when saving this override would show exactly the tags shown now: every field is either corrected to
// the same value or falls back to a file tag equal to the current one. null override = all file tags
private fun showsSameTags(override: TrackOverrideEntity?, original: Track, current: Track): Boolean =
    (override?.title ?: original.title) == current.title &&
            (override?.artist ?: original.artist) == current.artist &&
            (override?.album ?: original.album) == current.album &&
            (override?.albumArtist ?: original.albumArtist) == current.albumArtist &&
            (override?.genre ?: original.genre) == current.genre

// Cover row: thumbnail with ✕ in the corner, stacked source buttons on the right.
// previewModel - what Save would give (Coil model: picked Uri, file or TrackArtwork; null = ♪)
@Composable
private fun CoverRow(
    previewModel: Any?,
    showClear: Boolean,
    onClear: () -> Unit,
    onFromPhone: () -> Unit,
    onMusicBrainz: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            ArtworkThumb(model = previewModel, size = 72.dp)
            if (showClear) {
                IconButton(
                    onClick = onClear,
                    // Round semi-transparent backing keeps the ✕ visible on any cover
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .size(24.dp)
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f), CircleShape),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "Remove cover",
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CoverSourceButton(R.drawable.ic_folder_open, "From phone", onFromPhone)
            CoverSourceButton(R.drawable.ic_search, "MusicBrainz", onMusicBrainz)
        }
    }
}

// Outlined button with a small icon before its text
@Composable
private fun CoverSourceButton(@DrawableRes icon: Int, text: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        // Standard gap between a button's icon and its text
        Spacer(Modifier.size(ButtonDefaults.IconSpacing))
        Text(text)
    }
}

// clickable on the whole Row: tapping the text toggles the checkbox too
@Composable
private fun ApplyToAlbumRow(checked: Boolean, albumSize: Int, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheckedChange)
        Text(
            text = "Apply to whole album ($albumSize tracks)",
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

// One tag field. label - floating name of the field; placeholder - shown only while the field is empty,
// and an empty field means "use the file tag", so it shows exactly that tag
@Composable
private fun TagInput(label: String, value: String, onValueChange: (String) -> Unit, fileTag: String?) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(label) },
        placeholder = { Text(fileTag ?: "") },
        modifier = Modifier.fillMaxWidth(),
    )
}
