package io.github.ginchanyo.yorozuya
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

// Uri is the resource's address, just like URL, but more broad. It can point not only to a website, but
// rather anything inside a system. Since Android 10 app does not get direct access to /storage/.../music.mp3.
// Instead, system gives an address and uses it to give content, checking permissions.
data class Track(
    val id: Long,
    val uri: Uri,
    val title: String,
    val artist: String?,
    val album: String?,
    val duration: Long,
    val relativePath: String,
    // File name with extension ("song.mp3"). Together with relativePath it identifies the file across devices,
    // unlike id, which MediaStore assigns anew on every phone
    val fileName: String,
)

// Metadata is used by the media notification and external controllers (Bluetooth, lock screen);
// non-null fields set here override tags embedded in the audio file, while null leaves file tags untouched
fun Track.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        // The audio file itself, not an image: TrackBitmapLoader turns it into embedded art or cover.jpg
        .setArtworkUri(uri)
        .build()
    return MediaItem.Builder()
        .setUri(uri)
        // mediaId - our own label for the item (MediaStore id as text), so any
        // controller can tell which track is playing without relying on list indices
        .setMediaId(id.toString())
        .setMediaMetadata(metadata)
        .build()
}

// User tag correction ("Edit tags") applied on top of the file's tags.
// null override or null field = keep the file's tag. Expression body: the function is one "if" expression
fun Track.withOverride(o: TrackOverrideEntity?): Track =
    if (o == null) this
    else copy(
        title = o.title ?: title,
        artist = o.artist ?: artist,
        album = o.album ?: album
    )

// The whole library with user corrections applied; used by AppScaffold (allTracks) and PlaybackService (queue metadata).
// No corrections -> the same list object, so nothing that depends on it recomputes
fun List<Track>.withOverrides(overrides: List<TrackOverrideEntity>): List<Track> {
    if (overrides.isEmpty()) return this
    val byId = overrides.associateBy { it.trackId }
    return map { it.withOverride(byId[it.id]) }
}
