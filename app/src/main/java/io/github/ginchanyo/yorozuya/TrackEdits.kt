package io.github.ginchanyo.yorozuya

import android.content.Context
import java.io.IOException

// Changes the user makes to a track: the "Edit tags & cover" dialog, and the cleanup after deleting it
// from the device. Runs on the caller's dispatcher (the UI scope): LyricsCache is a main-thread map;
// Room and ArtworkStorage switch to IO by themselves.
// The Flows in AppScaffold bring every change into allTracks by themselves - nothing here touches UI state

// Save of the "Edit tags & cover" dialog. entity null = no tag corrections left (Reset or every field back to
// the file tag) -> row deleted; tags are written only when tagsChanged. cover null = cover untouched.
// library - allTracks (corrections and covers applied); rawTrack - the same track with the file's own tags.
// Returns a line for the snackbar, or null when there is nothing to say
suspend fun saveTrackEdit(
    context: Context,
    db: YorozuyaDatabase,
    id: Long,
    entity: TrackOverrideEntity?,
    tagsChanged: Boolean,
    cover: CoverEdit?,
    library: List<Track>,
    rawTrack: Track?,
): String? {
    // As shown right now; null while the library is still loading
    val track = library.firstOrNull { it.id == id }

    if (tagsChanged) {
        // Album artist and genre take no part in the LRCLIB search, so a change of only those must not
        // throw cached lyrics away. withOverride on the raw track gives the tags as they will be after
        // the write; null track (library still loading) -> play it safe and drop the cache
        val after = rawTrack?.withOverride(entity)
        val lyricsTagsChanged = track == null || after == null ||
                after.title != track.title ||
                after.artist != track.artist ||
                after.album != track.album
        // Before the write: a cached NotFound must be gone by the time the new tags reach the Now screen,
        // so its lyrics restart (keys = tags) and search LRCLIB again
        if (lyricsTagsChanged) LyricsCache.remove(id)
        if (entity == null) {
            db.trackOverrideDao().remove(id)
        } else {
            db.trackOverrideDao().set(entity)
        }
    }

    if (cover == null || track == null) return null
    return saveCover(context, db, track, cover, library)
}

// The cover half of the save: one track or the whole album; a picked image, the custom cover removed,
// the file's cover hidden or shown again - in any combination the dialog produced
private suspend fun saveCover(
    context: Context,
    db: YorozuyaDatabase,
    track: Track,
    cover: CoverEdit,
    library: List<Track>,
): String? {
    val artworkDao = db.customArtworkDao()
    val ids = if (cover.wholeAlbum) library.sameAlbum(track).map { it.id } else listOf(track.id)
    cover.releaseGroupMbid?.let { mbid ->
        ids.forEach { trackId -> db.trackReleaseInfoDao().setMbid(trackId, mbid) }
    }
    // Hiding needs no file work and is independent of the custom cover, so it is written first
    when (cover.hideFileCover) {
        true -> db.hiddenArtworkDao().hideAll(ids.map { HiddenArtworkEntity(it) })
        false -> db.hiddenArtworkDao().showAll(ids)
        null -> Unit
    }
    // Nothing to do with the custom cover itself (only hidden / shown)
    if (cover.newCover == null && !cover.removeCustom) return null

    // Old file names before the write: afterwards the rows already point to the new file
    val oldFiles = artworkDao.getAll()
        .filter { it.trackId in ids }
        .map { it.fileName }
        .distinct()

    return try {
        // Null when the cover was removed; otherwise the file every row below points at
        val savedName = if (cover.newCover != null) {
            // Copy first, rows second: a failed copy leaves the old cover in place
            val name = ArtworkStorage.save(context, cover.newCover)
            artworkDao.setAll(ids.map { CustomArtworkEntity(it, name) })
            name
        } else {
            artworkDao.removeAll(ids)
            null
        }
        // A file still used by other tracks (album) stays
        oldFiles.forEach { fileName -> ArtworkStorage.deleteIfUnused(context, artworkDao, fileName) }
        if (savedName != null && cover.releaseGroupMbid != null) {
            spreadCoverOverAlbum(db, library, track, ids, cover.releaseGroupMbid, savedName)
        } else {
            null
        }
    } catch (_: IOException) {
        "Couldn't save the image"
    }
}

// Bonus after a cover picked from MusicBrainz: the same image for the artist's other songs that belong to
// the same release. The release's track list comes from MusicBrainz, because the album tag is exactly what
// tends to be missing or wrong here; titles are compared through titleKey (case and punctuation differ a lot).
// The image file is already on disk, so the extra tracks need one row each - several rows may share one file.
// Tracks that already have a cover of their own are left alone: an explicit choice is never overwritten.
// Returns the line for the snackbar, or null when nothing was added
private suspend fun spreadCoverOverAlbum(
    db: YorozuyaDatabase,
    library: List<Track>,
    track: Track,
    ids: List<Long>,
    mbid: String,
    fileName: String,
): String? {
    val titles = when (val result = fetchReleaseTrackTitles(mbid)) {
        // The cover itself is already saved; a failed bonus does not deserve a message of its own
        is TrackTitlesResult.Error -> return null
        is TrackTitlesResult.Success -> result.titles
    }
    val wanted = titles.map { titleKey(it) }.toSet()
    val extraIds = library
        .filter { other ->
            other.id !in ids &&
                    other.customArtwork == null &&
                    other.artist.equals(track.artist, ignoreCase = true) &&
                    titleKey(other.title) in wanted
        }
        .map { it.id }
    if (extraIds.isEmpty()) return null
    db.customArtworkDao().setAll(extraIds.map { CustomArtworkEntity(it, fileName) })
    val plural = if (extraIds.size == 1) "track" else "tracks"
    return "Cover applied to ${extraIds.size} more $plural"
}

// Cleanup after the system deleted the file: every row of ours that pointed at the track, and its cover
// image when no other track uses it. The image's name is read from the database, not from AppScaffold's
// observed list: the system may recreate the activity behind its confirmation dialog, the observed list
// can still be empty right after that, and the image used to stay behind as an orphan
suspend fun forgetDeletedTrack(context: Context, db: YorozuyaDatabase, trackId: Long) {
    val artworkFile = db.customArtworkDao().get(trackId)?.fileName
    db.removeTrackRows(trackId)
    // After the rows are gone, or countByFile would still count this track's own row
    artworkFile?.let { ArtworkStorage.deleteIfUnused(context, db.customArtworkDao(), it) }
}
