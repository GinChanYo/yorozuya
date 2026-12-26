package io.github.ginchanyo.yorozuya

import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

// MusicBrainz release-group, recording & artist search, browse and lookups - for "Find cover", Fetch all and Track info.
// Release group = an album regardless of editions (CD, vinyl, reissues), so one result per album.
// Limit: 1 request per second per client - enforced in mbGet via Mutex + monotonic clock.
// This file is the network side only: the rate limit, retries, endpoint addresses and the suspend functions
// the UI calls. Domain types are in MusicBrainzModels.kt, queries in MusicBrainzQueries.kt, JSON in
// MusicBrainzParsing.kt

// Interval MusicBrainz asks every client to keep; SEARCH_MIN_SCORE cuts the noise an unquoted
// (loose) Lucene query drags in - below ~50 the titles barely overlap
private const val MB_MIN_INTERVAL_MS = 1000L
private const val SEARCH_MIN_SCORE = 50

// MusicBrainz answers 503 "server is currently busy" at random when its overall traffic is high - measured
// around half of the requests on a bad evening, search and browse alike. Two retries turn a ~50% chance
// into ~87%, and 1.5 s between attempts stays well inside the 1 req/s rule
private const val MB_RETRY_DELAY_MS = 1500L
private const val MB_MAX_RETRIES = 2

// Mutex - a suspending lock (C# SemaphoreSlim(1).WaitAsync(), not lock): requests queue up without
// blocking a thread, so the chain's steps and a double-tapped Fetch all space themselves out
private val mbLimiter = Mutex()
private var lastRequestAt = 0L

// Search URL for /ws/2/<resource>. addQueryParameter encodes spaces and quotes itself
private fun searchUrl(resource: String, query: String, limit: Int): HttpUrl =
    "https://musicbrainz.org/ws/2/$resource".toHttpUrl().newBuilder()
        .addQueryParameter("query", query)
        .addQueryParameter("fmt", "json")
        .addQueryParameter("limit", limit.toString())
        .build()

// Browse answers at most 100 items; a longer discography would need a second request with an offset.
// The dialog uses it to tell the user the list is cut off
const val BROWSE_LIMIT = 100

// Browse endpoint (relationship filter rather than Lucene search). inc=artist-credits is required so
// each release group keeps its artist-credit string in the grid cards
private fun browseReleaseGroupUrl(artistMbid: String): HttpUrl =
    "https://musicbrainz.org/ws/2/release-group".toHttpUrl().newBuilder()
        .addQueryParameter("artist", artistMbid)
        .addQueryParameter("inc", "artist-credits")
        .addQueryParameter("limit", BROWSE_LIMIT.toString())
        .addQueryParameter("fmt", "json")
        .build()

private fun releaseGroupDetailUrl(mbid: String): HttpUrl =
    "https://musicbrainz.org/ws/2/release-group/$mbid".toHttpUrl().newBuilder()
        .addQueryParameter("inc", "genres")
        .addQueryParameter("fmt", "json")
        .build()

// inc=labels only exists on /ws/2/release, not on /ws/2/release-group
private fun browseReleasesUrl(releaseGroupMbid: String): HttpUrl =
    "https://musicbrainz.org/ws/2/release".toHttpUrl().newBuilder()
        .addQueryParameter("release-group", releaseGroupMbid)
        .addQueryParameter("inc", "labels")
        .addQueryParameter("limit", BROWSE_LIMIT.toString())
        .addQueryParameter("fmt", "json")
        .build()

// Same browse endpoint as above, asking for the track lists instead of the labels. All editions at once:
// a deluxe edition's bonus tracks belong to the album just as much as the original ten
private fun browseReleaseTracksUrl(releaseGroupMbid: String): HttpUrl =
    "https://musicbrainz.org/ws/2/release".toHttpUrl().newBuilder()
        .addQueryParameter("release-group", releaseGroupMbid)
        .addQueryParameter("inc", "recordings")
        .addQueryParameter("limit", BROWSE_LIMIT.toString())
        .addQueryParameter("fmt", "json")
        .build()

// One attempt: waits out the rest of the 1 s interval, sends, and hands back the body.
// null = 503, the only answer worth retrying; anything else fails for good.
// elapsedRealtime - monotonic ms since boot; currentTimeMillis can jump backwards on a clock sync
private suspend fun mbSend(url: HttpUrl): String? {
    val wait = MB_MIN_INTERVAL_MS - (SystemClock.elapsedRealtime() - lastRequestAt)
    if (wait > 0) {
        delay(wait)
    }

    try {
        return httpClient.newCall(appRequest(url)).execute().use { response ->
            when {
                // 503 = MusicBrainz is overloaded; its lookups and our next try may still succeed
                response.code == 503 -> null
                !response.isSuccessful -> throw IOException("HTTP ${response.code}")
                else -> response.body.string()
            }
        }
    } finally {
        // Written even on a failure, so a dead request still counts towards the interval
        lastRequestAt = SystemClock.elapsedRealtime()
    }
}

// Every MusicBrainz request goes through here, one at a time: the Mutex keeps the rate limit for the whole
// app (chain steps, Fetch all, artist search, discography) and keeps the retries of one request together.
// withLock, repeat and let are all inline, so return@withLock out of the loop is allowed.
// The caller must already be on Dispatchers.IO: execute() blocks the thread
private suspend fun mbGet(url: HttpUrl): String = mbLimiter.withLock {
    repeat(MB_MAX_RETRIES) {
        mbSend(url)?.let { body -> return@withLock body }
        delay(MB_RETRY_DELAY_MS)
    }
    // Last attempt; still busy -> the message the dialog and Fetch all show
    mbSend(url) ?: throw IOException("MusicBrainz is busy, try again later")
}

// Shared error handling: runs block on the IO dispatcher and turns the two expected failures into the
// caller's own Error type. "error" is usually a constructor reference (CoverSearchResult::Error), <T> keeps
// the result types apart. Inside block an early exit is written as return@mbSafe (a local return from the
// lambda, so a non-inline function is fine)
private suspend fun <T> mbSafe(error: (String) -> T, block: suspend () -> T): T =
    withContext(Dispatchers.IO) {
        try {
            block()
        } catch (e: IOException) {
            error(e.message ?: "Network error")
        } catch (e: SerializationException) {
            error(e.message ?: "Parse error")
        }
    }

// Fallback chain: exact release-group -> scored loose release-group -> recording release-groups
suspend fun searchCovers(
    album: String,
    artist: String?,
    title: String,
): CoverSearchResult = mbSafe(error = CoverSearchResult::Error) {
    val cleanAlbum = album.trim()
    val cleanTitle = title.trim()
    val cleanArtist = artist?.takeIf { it.isNotBlank() }

    if (cleanAlbum.isNotEmpty()) {
        val exactBody = mbGet(searchUrl("release-group", buildReleaseGroupQuery(cleanAlbum, cleanArtist), 12))
        val exactItems = parseReleaseGroups(exactBody)
        if (exactItems.isNotEmpty()) {
            return@mbSafe CoverSearchResult.Success(exactItems, CoverSearchStep.EXACT)
        }

        val looseQuery = buildLooseReleaseGroupQuery(cleanAlbum, cleanArtist)
        if (looseQuery != null) {
            val looseBody = mbGet(searchUrl("release-group", looseQuery, 12))
            val looseItems = parseReleaseGroups(looseBody).filter { it.score >= SEARCH_MIN_SCORE }
            if (looseItems.isNotEmpty()) {
                return@mbSafe CoverSearchResult.Success(looseItems, CoverSearchStep.LOOSE)
            }
        }
    }

    if (cleanTitle.isNotEmpty()) {
        val songBody = mbGet(searchUrl("recording", buildRecordingQuery(cleanTitle, cleanArtist), 25))
        val songItems = parseRecordingReleaseGroups(songBody)
        if (songItems.isNotEmpty()) {
            return@mbSafe CoverSearchResult.Success(songItems, CoverSearchStep.SONG)
        }
    }

    CoverSearchResult.Success(emptyList(), null)
}

// Artist lookup for the dialog's Artist mode. A blank name would build artist:"" - never send that
suspend fun searchArtists(name: String): ArtistSearchResult {
    val cleanName = name.trim()
    if (cleanName.isEmpty()) return ArtistSearchResult.Success(emptyList())

    return mbSafe(error = ArtistSearchResult::Error) {
        val body = mbGet(searchUrl("artist", buildArtistQuery(cleanName), 12))
        ArtistSearchResult.Success(parseArtists(body))
    }
}

// The whole discography of one artist in a single request - the way out when the album tag is wrong,
// missing or written in another script than MusicBrainz uses. No score in the answer: the pick is manual
suspend fun browseArtistReleaseGroups(artistMbid: String): CoverSearchResult =
    mbSafe(error = CoverSearchResult::Error) {
        val body = mbGet(browseReleaseGroupUrl(artistMbid))
        val items = sortDiscography(parseReleaseGroups(body))
        CoverSearchResult.Success(items, CoverSearchStep.ARTIST)
    }

// Song titles of a release group, for spreading a picked cover over the artist's other tracks of that album
suspend fun fetchReleaseTrackTitles(mbid: String): TrackTitlesResult =
    mbSafe(error = TrackTitlesResult::Error) {
        TrackTitlesResult.Success(parseReleaseTrackTitles(mbGet(browseReleaseTracksUrl(mbid))))
    }

// Release-group metadata (genres, type, first-release-date) and the earliest edition's details
// (date, country, label): two rate-limited requests, then parseReleaseInfo puts them together
suspend fun fetchReleaseInfo(mbid: String): ReleaseInfoResult =
    mbSafe(error = ReleaseInfoResult::Error) {
        val groupBody = mbGet(releaseGroupDetailUrl(mbid))
        val releasesBody = mbGet(browseReleasesUrl(mbid))
        ReleaseInfoResult.Success(parseReleaseInfo(groupBody, releasesBody))
    }
