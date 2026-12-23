package io.github.ginchanyo.yorozuya

import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.File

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
    // Cover picked by the user (copy in filesDir/artwork), null = none. Filled by withCustomArtwork, not by
    // loadTracks: the default keeps every other place that builds a Track unchanged
    val customArtwork: File? = null,
    // Album-level artist and genre tags from MediaStore; defaulted to null so existing Track(...) call sites stay valid
    val albumArtist: String? = null,
    val genre: String? = null,
)

// Metadata is used by the media notification and external controllers (Bluetooth, lock screen);
// non-null fields set here override tags embedded in the audio file, while null leaves file tags untouched
fun Track.toMediaItem(): MediaItem {
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        // Custom cover file if present, otherwise the audio file URI for TrackBitmapLoader (embedded art or cover.jpg)
        .setArtworkUri(customArtwork?.let { Uri.fromFile(it) } ?: uri)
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
        album = o.album ?: album,
        albumArtist = o.albumArtist ?: albumArtist,
        genre = o.genre ?: genre,
    )

// The whole library with user corrections applied; used by AppScaffold (allTracks) and PlaybackService (queue metadata).
// No corrections -> the same list object, so nothing that depends on it recomputes
fun List<Track>.withOverrides(overrides: List<TrackOverrideEntity>): List<Track> {
    if (overrides.isEmpty()) return this
    val byId = overrides.associateBy { it.trackId }
    return map { it.withOverride(byId[it.id]) }
}

// User-picked covers applied on top of the library (same scheme as withOverrides); used by AppScaffold (allTracks).
// dir - ArtworkStorage.dir(context): rows keep only file names. No rows -> the same list object
fun List<Track>.withCustomArtwork(rows: List<CustomArtworkEntity>, dir: File): List<Track> {
    if (rows.isEmpty()) return this
    val byId = rows.associateBy { it.trackId }
    return map { track ->
        val row = byId[track.id]
        if (row == null) track else track.copy(customArtwork = File(dir, row.fileName))
    }
}

// What Coil loads for this track: the custom file if any, else embedded art / cover.jpg via TrackArtworkFetcher.
// Any (C# object): Coil accepts any model and picks the fetcher by its type - File is built in, TrackArtwork is ours.
// The priority "custom > embedded > cover.jpg" lives in this one line
fun Track.artworkModel(): Any = customArtwork ?: TrackArtwork(uri)

// Tracks of the same album: same album and artist (the corrected tags, as shown). Artist too, so two different
// "Greatest Hits" don't merge. Blank album -> only the track itself
fun List<Track>.sameAlbum(track: Track): List<Track> {
    if (track.album.isNullOrBlank()) return listOf(track)
    return filter { it.album == track.album && it.artist == track.artist }
}
