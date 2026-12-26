package io.github.ginchanyo.yorozuya

import android.content.Context
import androidx.core.net.toUri
import java.io.IOException

// Filling what a track is missing from MusicBrainz and LRCLIB: "Fill from MusicBrainz" in Track info and
// "Fetch all" on Now. The rule for both: fill only what is empty, never overwrite the user's own choice.
// Runs on the caller's dispatcher (the UI scope): LyricsCache is a main-thread map;
// Room, ArtworkStorage and the network calls switch threads by themselves

// "Fill from MusicBrainz" in Track info. A stored release-group mbid (saved when a cover was picked) means
// one lookup; without one the release group is searched the way Fetch all does it.
// currentGenre - the genre as shown (file tag or correction): MusicBrainz fills it only when it's empty.
// Returns a line for the snackbar, or null on success (the window shows the new values by itself)
suspend fun fillReleaseInfo(db: YorozuyaDatabase, track: Track, currentGenre: String?): String? {
    val infoDao = db.trackReleaseInfoDao()
    var mbid = infoDao.get(track.id)?.releaseGroupMbid

    if (mbid.isNullOrBlank()) {
        val searchResult = searchCovers(
            album = track.album.orEmpty().ifBlank { track.title },
            artist = track.artist,
            title = track.title,
        )
        // return inside when - leaves the whole function with the error text
        val candidate = when (searchResult) {
            is CoverSearchResult.Error -> return searchResult.message
            is CoverSearchResult.Success -> pickAutoCandidates(searchResult.items, searchResult.step).firstOrNull()
        } ?: return "Nothing found on MusicBrainz"
        mbid = candidate.mbid
        infoDao.setMbid(track.id, mbid)
    }

    val info = when (val infoResult = fetchReleaseInfo(mbid)) {
        is ReleaseInfoResult.Error -> return infoResult.message
        is ReleaseInfoResult.Success -> infoResult.info
    }
    infoDao.set(
        TrackReleaseInfoEntity(
            trackId = track.id,
            releaseGroupMbid = mbid,
            date = info.date,
            country = info.country,
            label = info.label,
            primaryType = info.primaryType,
        )
    )

    val fetchedGenre = info.genre?.takeIf { it.isNotBlank() }
    if (currentGenre.isNullOrBlank() && fetchedGenre != null) {
        val overrideDao = db.trackOverrideDao()
        val updatedOverride = overrideDao.get(track.id)?.copy(genre = fetchedGenre)
            ?: TrackOverrideEntity(
                trackId = track.id,
                title = null,
                artist = null,
                album = null,
                genre = fetchedGenre,
            )
        // No LyricsCache.remove here: genre takes no part in the LRCLIB search,
        // and dropping the cache would cost a pointless refetch (same rule as in saveTrackEdit)
        overrideDao.set(updatedOverride)
    }
    return null
}

// What one Fetch all run did: the snackbar line, and whether lyrics were loaded again -
// then Now has to re-read LyricsCache, which AppScaffold triggers by bumping lyricsReload
data class FetchAllResult(val message: String, val lyricsReloaded: Boolean)

// "Fetch all" on Now: fills only what the track is missing, never replaces.
// Cover - only without any (no custom, no embedded / cover.jpg) or when the file's cover is hidden.
// Lyrics - only when not Found / Instrumental
// (e.g. there was no network last time). One snackbar line with the outcome
suspend fun fetchAllMissing(context: Context, db: YorozuyaDatabase, track: Track): FetchAllResult {
    // Outcome pieces, joined into one message; += on a MutableList is add()
    val parts = mutableListOf<String>()

    // A hidden cover counts as missing: hiding a wrong file cover is how the user asks for a fresh one
    if (track.customArtwork == null && (track.artworkHidden || !hasFileArtwork(context, track.uri))) {
        parts += fetchMissingCover(context, db, track)
    }

    // null in the cache = not loaded yet or the last try failed (Error isn't cached)
    val cachedLyrics = LyricsCache.get(track.id)
    val lyricsReloaded = cachedLyrics !is LyricsResult.Found && cachedLyrics !is LyricsResult.Instrumental
    if (lyricsReloaded) {
        // refresh = true: skips both caches, so a stored "nothing found" gets another try.
        // loadLyrics writes the answer into memory and the table itself
        when (val result = loadLyrics(track, db.userLyricsDao(), db.lrcLibLyricsDao(), refresh = true)) {
            is LyricsResult.Found -> parts += "Lyrics found"
            LyricsResult.NotFound -> parts += "No lyrics found"
            is LyricsResult.Error -> parts += result.message
            // Loading / Instrumental can't come out of fetchLyrics here
            else -> Unit
        }
    }

    val message = if (parts.isEmpty()) "Nothing missing" else parts.joinToString(" · ")
    return FetchAllResult(message, lyricsReloaded)
}

// Cover half of Fetch all: MusicBrainz search, then the first confident candidate that really has an image
// in Cover Art Archive, saved as this track's custom cover. Blank album -> the title (for a single they are
// the same): only the album steps of the chain auto-save, a match found by song name may sit on a compilation
private suspend fun fetchMissingCover(context: Context, db: YorozuyaDatabase, track: Track): String {
    val searchResult = searchCovers(
        album = track.album.orEmpty().ifBlank { track.title },
        artist = track.artist,
        title = track.title,
    )
    val candidates = when (searchResult) {
        is CoverSearchResult.Error -> return searchResult.message
        is CoverSearchResult.Success -> pickAutoCandidates(searchResult.items, searchResult.step)
    }
    for (candidate in candidates) {
        try {
            val name = ArtworkStorage.save(context, coverArtUrl(candidate.mbid, 500).toUri())
            db.customArtworkDao().setAll(listOf(CustomArtworkEntity(track.id, name)))
            db.trackReleaseInfoDao().setMbid(track.id, candidate.mbid)
            return "Cover saved"
        } catch (_: IOException) {
            // 404 = this group has no image in Cover Art Archive (or the download failed):
            // try the next candidate. "_" - the exception itself isn't needed
        }
    }
    return "No cover found"
}
