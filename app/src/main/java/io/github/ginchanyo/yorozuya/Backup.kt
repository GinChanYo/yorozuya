package io.github.ginchanyo.yorozuya

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

// Version of the file format, not of the app. Bumped only on an incompatible change,
// so a future import can tell "old file - read it the old way". New fields with defaults don't need it:
// old files read them as empty, and old app versions skip them (ignoreUnknownKeys)
const val BACKUP_VERSION = 1

@Serializable
data class BackupFile(
    val version: Int = BACKUP_VERSION,
    val exportedAt: Long = System.currentTimeMillis(),
    val favorites: List<BackupTrackRef> = emptyList(),
    val playlists: List<BackupPlaylist> = emptyList(),
    val lyrics: List<BackupLyrics> = emptyList(),
    val offsets: List<BackupOffset> = emptyList(),
    val overrides: List<BackupOverride> = emptyList(),
    val artwork: List<BackupArtwork> = emptyList(),
    // Tracks whose cover from the files the user hid; nothing but the track itself to carry
    val hiddenArtwork: List<BackupTrackRef> = emptyList()
)

// How a track is identified across devices: MediaStore id is useless on another phone,
// so the file is found by path + name first, and by tags as a fallback
@Serializable
data class BackupTrackRef(
    val fileName: String,
    val relativePath: String,
    val title: String,
    val artist: String? = null,
    val durationMs: Long = 0
)

@Serializable
data class BackupPlaylist(
    val name: String,
    val createdAt: Long,
    val tracks: List<BackupTrackRef> = emptyList()
)

// Lyrics saved from the editor; one of plain/synced is null, like in UserLyricsEntity
@Serializable
data class BackupLyrics(
    val track: BackupTrackRef,
    val plain: String?,
    val synced: String?
)

// Manual lyrics offset of a track (also for LRCLIB lyrics, so it is separate from BackupLyrics)
@Serializable
data class BackupOffset(
    val track: BackupTrackRef,
    val offsetMs: Long
)

// Tag corrections of a track (Edit tags); null field = the file's own tag, like in TrackOverrideEntity.
// Defaults let a file without some field still be read
@Serializable
data class BackupOverride(
    val track: BackupTrackRef,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null
)

// Custom cover of a track. file = name of the image inside the archive's artwork/ folder,
// the same name as in custom_artwork.filename (a random UUID, so album tracks can share one file)
@Serializable
data class BackupArtwork(
    val track: BackupTrackRef,
    val file: String
)

// Extension function: called like a method of Track - track.toRef().
// Expression body (= ...) instead of { return ... } - for a function that is a single expression
fun Track.toRef() = BackupTrackRef(
    fileName = fileName,
    relativePath = relativePath,
    title = title,
    artist = artist,
    durationMs = duration
)

// Collects favorites, playlists, user lyrics, offsets and tag corrections from the database into one BackupFile.
// tracksById - the library with the file's own tags (rawTracksById in AppScaffold): turns stored ids into file info.
// Not the corrected tags: refs are matched by tags on another device, where the corrections don't exist yet.
// Ids missing from the library (file deleted or moved) are skipped - there's nothing to identify them by.
// suspend - DAO calls are suspend, so this runs inside a coroutine (e.g. scope.launch on a button click)
suspend fun buildBackup(
    favoriteDao: FavoriteDao,
    playlistDao: PlaylistDao,
    lyricsDao: UserLyricsDao,
    offsetDao: LyricsOffsetDao,
    overrideDao: TrackOverrideDao,
    artworkDao: CustomArtworkDao,
    hiddenDao: HiddenArtworkDao,
    artworkDir: File,
    tracksById: Map<Long, Track>
): BackupFile {
    // getAll() is already sorted by position, so list order = favorites order; positions themselves aren't saved
    val favorites = favoriteDao.getAll().mapNotNull { tracksById[it.trackId]?.toRef() }
    val playlists = playlistDao.getAllPlaylists().map { playlist ->
        BackupPlaylist(
            name = playlist.name,
            createdAt = playlist.createdAt,
            tracks = playlistDao.getTrackIds(playlist.id).mapNotNull { tracksById[it]?.toRef() }
        )
    }
    // let - runs the block only for a non-null track, so rows of missing files are dropped by mapNotNull
    val lyrics = lyricsDao.getAll().mapNotNull { entity ->
        tracksById[entity.trackId]?.let { BackupLyrics(it.toRef(), entity.plain, entity.synced) }
    }
    val offsets = offsetDao.getAll().mapNotNull { entity ->
        tracksById[entity.trackId]?.let { BackupOffset(it.toRef(), entity.offsetMs) }
    }
    val overrides = overrideDao.getAll().mapNotNull { entity ->
        tracksById[entity.trackId]?.let {
            BackupOverride(
                track = it.toRef(),
                title = entity.title,
                artist = entity.artist,
                album = entity.album,
                albumArtist = entity.albumArtist,
                genre = entity.genre
            )
        }
    }
    // Rows whose image is gone from filesDir are dropped: there would be nothing to put into the archive.
    // entity.fileName is the image, Track.fileName the audio file - two different names, so entity is spelled out
    val artwork = artworkDao.getAll().mapNotNull { entity ->
        tracksById[entity.trackId]
            ?.takeIf { File(artworkDir, entity.fileName).isFile }
            ?.let { BackupArtwork(track = it.toRef(), file = entity.fileName) }
    }
    val hiddenArtwork = hiddenDao.getAll().mapNotNull { tracksById[it.trackId]?.toRef() }
    return BackupFile(
        favorites = favorites,
        playlists = playlists,
        lyrics = lyrics,
        offsets = offsets,
        overrides = overrides,
        artwork = artwork,
        hiddenArtwork = hiddenArtwork
    )
}

// True when there is nothing to back up at all; the automatic backup skips writing then
fun BackupFile.isEmpty(): Boolean =
    favorites.isEmpty() && playlists.isEmpty() && lyrics.isEmpty() &&
            offsets.isEmpty() && overrides.isEmpty() && artwork.isEmpty() && hiddenArtwork.isEmpty()

val backupJson = Json {
    encodeDefaults = true     // always write version, exportedAt, empty lists
    ignoreUnknownKeys = true  // a newer file with extra fields can still be read by this version
    prettyPrint = true        // readable file, easy to check by eye
}

// Finds which track in the current library each backup entry refers to.
// Three attempts, from strict to loose: same folder + same file name, then the file name alone
// (library was reorganised), then tags (file was renamed but is the same recording)
class TrackMatcher(library: List<Track>) {
    // associateBy - one value per key (folder + name is unique on a device).
    // groupBy - a list per key: several files may share a name ("01.mp3") or tags (same song in two qualities)
    private val byFullPath = library.associateBy { it.relativePath + it.fileName }
    private val byFileName = library.groupBy { it.fileName }
    private val byTags = library.groupBy { tagKey(it.title, it.artist, it.duration) }

    // ?: chain - try the next index only if the previous one gave null.
    // singleOrNull - take a candidate only if it's the only one; with several, skipping beats guessing wrong
    fun find(ref: BackupTrackRef): Track? =
        byFullPath[ref.relativePath + ref.fileName]
            ?: byFileName[ref.fileName]?.singleOrNull()
            ?: byTags[tagKey(ref.title, ref.artist, ref.durationMs)]?.singleOrNull()

    // lowercase - tags may differ in case; / 1000 - re-encoded copies differ by milliseconds
    private fun tagKey(title: String, artist: String?, durationMs: Long) =
        "${title.lowercase()}|${artist?.lowercase() ?: ""}|${durationMs / 1000}"
}

// matched / missing - counted over all entries (favorites, every playlist, lyrics, offsets, covers, hidden covers),
// shown to the user after import. covers - how many custom covers were really linked:
// a track that already had one keeps it, so it is not counted
data class RestoreResult(val matched: Int, val missing: Int, val playlists: Int, val covers: Int)

// The snackbar line after an import; covers are mentioned only when some were linked
fun RestoreResult.summary(): String {
    val coverPart = if (covers > 0) ", $covers covers" else ""
    return "Restored $playlists playlists, $matched tracks, $missing not found$coverPart"
}

// Merge, not replace: nothing existing is deleted. Favorites already present are skipped by IGNORE.
// A playlist with the same name is extended instead of duplicated, so importing twice changes nothing,
// and a re-import repairs links broken by a renamed file (the track with its new id is appended).
// Lyrics, offsets, tag overrides and custom covers already set on this device win over the file,
// so an old backup can't undo fresh edits
suspend fun restoreBackup(
    backup: BackupFile,
    favoriteDao: FavoriteDao,
    playlistDao: PlaylistDao,
    lyricsDao: UserLyricsDao,
    offsetDao: LyricsOffsetDao,
    overrideDao: TrackOverrideDao,
    artworkDao: CustomArtworkDao,
    hiddenDao: HiddenArtworkDao,
    artworkDir: File,
    library: List<Track>
): RestoreResult {
    val matcher = TrackMatcher(library)
    var matched = 0
    var missing = 0

    // Favorites: imported ones go above the existing ones, keeping the file's order.
    // topPosition() = current smallest position - 1, so the last imported track gets it and the rest go above
    val favoriteTracks = backup.favorites.mapNotNull { matcher.find(it) }
    matched += favoriteTracks.size
    missing += backup.favorites.size - favoriteTracks.size
    val start = favoriteDao.topPosition() - favoriteTracks.size + 1
    // forEachIndexed - like forEach, but also gives the index (for (i, x) in enumerate(...) in Python)
    favoriteTracks.forEachIndexed { index, track ->
        favoriteDao.add(FavoriteEntity(trackId = track.id, position = start + index))
    }

    // Existing playlists by name. If several share a name, the oldest one wins (getAllPlaylists is sorted by createdAt):
    // distinctBy keeps the first item for each key. toMutableMap - new playlists are added during the loop,
    // so two same-named playlists inside one backup end up merged too
    val byName = playlistDao.getAllPlaylists()
        .distinctBy { it.name }
        .associate { it.name to it.id }
        .toMutableMap()

    for (playlist in backup.playlists) {
        // getOrPut - returns the existing id, or runs the block, stores its result under the key and returns it
        val id = byName.getOrPut(playlist.name) {
            playlistDao.createPlaylist(PlaylistEntity(name = playlist.name, createdAt = playlist.createdAt))
        }
        val tracks = playlist.tracks.mapNotNull { matcher.find(it) }
        matched += tracks.size
        missing += playlist.tracks.size - tracks.size
        // Appended after what's already there, in the file's order. insertTrack, not addTrack - addTrack puts
        // a track on top. IGNORE returns -1 for a track already in the playlist: it keeps its place,
        // and the position counter moves only on a real insert, so there are no gaps
        var position = playlistDao.bottomPosition(id)
        for (track in tracks) {
            val inserted = playlistDao.insertTrack(PlaylistTrackEntity(playlistId = id, trackId = track.id, position = position))
            if (inserted != -1L) position++
        }
    }

    for (entry in backup.lyrics) {
        val track = matcher.find(entry.track)
        if (track == null) {
            missing++
            continue
        }
        matched++
        val inserted = lyricsDao.insertIfAbsent(UserLyricsEntity(trackId = track.id, plain = entry.plain, synced = entry.synced))
        // Now may hold LRCLIB lyrics for this track in the cache; drop them so the restored ones show without a restart.
        // Runs on the main thread like every LyricsCache call: restoreBackup is launched from the UI scope
        if (inserted != -1L) LyricsCache.remove(track.id)
    }

    // Offsets need no cache work: Now observes them through a Flow
    for (entry in backup.offsets) {
        val track = matcher.find(entry.track)
        if (track == null) {
            missing++
            continue
        }
        matched++
        offsetDao.insertIfAbsent(LyricsOffsetEntity(trackId = track.id, offsetMs = entry.offsetMs))
    }

    for (entry in backup.overrides) {
        val track = matcher.find(entry.track)
        if (track == null) {
            missing++
            continue
        }
        matched++
        val inserted = overrideDao.insertIfAbsent(
            TrackOverrideEntity(
                trackId = track.id,
                title = entry.title,
                artist = entry.artist,
                album = entry.album,
                albumArtist = entry.albumArtist,
                genre = entry.genre
            )
        )
        // Tags really changed: drop lyrics cached under the old ones, so Now searches LRCLIB again.
        // Lists, Now and the notification pick up the new row through the overrides Flow
        if (inserted != -1L) LyricsCache.remove(track.id)
    }
    // Custom covers: readBackupArchive has already unpacked the images into the artwork folder,
    // here they are only linked to tracks. insertIfAbsent, not setAll (@Upsert): a cover picked
    // on this device wins, the same rule as for lyrics, offsets and tag corrections
    var covers = 0
    for (entry in backup.artwork) {
        val track = matcher.find(entry.track)
        if (track == null) {
            missing++
            continue
        }
        matched++
        // A hand-edited archive can name an image that isn't inside it. A row pointing at a missing file
        // would show "no cover" forever and leave a dead entry in the database, so it is never written
        if (!File(artworkDir, entry.file).isFile) continue
        val inserted = artworkDao.insertIfAbsent(CustomArtworkEntity(trackId = track.id, fileName = entry.file))
        // No cache to invalidate: allTracks observes custom_artwork, and Coil is keyed by the model,
        // which changes from TrackArtwork(uri) to the file itself
        if (inserted != -1L) covers++
    }

    // Hidden file covers: a flag per track, nothing to merge - insertIfAbsent leaves one already hidden alone
    for (ref in backup.hiddenArtwork) {
        val track = matcher.find(ref)
        if (track == null) {
            missing++
            continue
        }
        matched++
        hiddenDao.insertIfAbsent(HiddenArtworkEntity(track.id))
    }

    return RestoreResult(
        matched = matched,
        missing = missing,
        playlists = backup.playlists.size,
        covers = covers
    )
}
