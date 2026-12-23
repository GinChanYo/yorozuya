package io.github.ginchanyo.yorozuya

import androidx.room3.Entity
import androidx.room3.PrimaryKey

// Tag corrections set by the user ("Edit tags");
// the audio file is never changed.
// One row per track, null field = tag from the file
@Entity(tableName = "track_overrides")
data class TrackOverrideEntity(
    @PrimaryKey val trackId: Long,
    val title: String?,
    val artist: String?,
    val album: String?,
    val albumArtist: String? = null,
    val genre: String? = null,
)

// Field values (as typed in Edit tags, or taken from LRCLIB) -> a row for track_overrides.
// Compared against the file tags (original); null when nothing differs, so no empty row is stored.
// Shared by EditTagsDialog and the lyrics editor's "Use tags from LRCLIB?"
fun buildOverride(
    original: Track,
    title: String,
    artist: String,
    album: String,
    albumArtist: String,
    genre: String,
): TrackOverrideEntity? {
    val normTitle = normalized(title, original.title)
    val normArtist = normalized(artist, original.artist)
    val normAlbum = normalized(album, original.album)
    val normAlbumArtist = normalized(albumArtist, original.albumArtist)
    val normGenre = normalized(genre, original.genre)
    val fields = listOf(normTitle, normArtist, normAlbum, normAlbumArtist, normGenre)
    return if (fields.all { it == null }) {
        null
    } else {
        TrackOverrideEntity(
            trackId = original.id,
            title = normTitle,
            artist = normArtist,
            album = normAlbum,
            albumArtist = normAlbumArtist,
            genre = normGenre,
        )
    }
}

// Field text -> stored value: blank or equal to the file tag means "no correction" (null)
private fun normalized(value: String, original: String?): String? {
    val trimmed = value.trim()
    return trimmed.takeIf { it.isNotEmpty() && it != original }
}
