package io.github.ginchanyo.yorozuya

import android.os.SystemClock
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

// MusicBrainz release-group, recording & artist search + Cover Art Archive image URLs, for "Find cover" and Fetch all.
// Release group = an album regardless of editions (CD, vinyl, reissues), so one result per album.
// Limit: 1 request per second per client - enforced in mbGet via Mutex + monotonic clock.

// Fetch all saves a cover without asking, so only confident matches (MusicBrainz score 0-100).
// const - compile-time constant, like C# const
const val AUTO_COVER_MIN_SCORE = 90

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

// Own parser: other Json instances have domain-specific settings, here only unknown keys matter
private val mbJson = Json { ignoreUnknownKeys = true }

// Raw response models, private: nothing outside this file sees MusicBrainz's format, only domain models.
// @SerialName - JSON key differs from the Kotlin name (dashes aren't allowed in names), like C# [JsonPropertyName].
// Defaults: MusicBrainz omits fields it has no data for
@Serializable
private data class MbSearchResponse(
    @SerialName("release-groups")
    val releaseGroups: List<MbReleaseGroup> = emptyList(),
)

@Serializable
private data class MbReleaseGroup(
    val id: String,
    val title: String,
    // How well the result matches the query, 0-100
    val score: Int = 0,
    @SerialName("primary-type")
    val primaryType: String? = null,
    @SerialName("first-release-date")
    val firstReleaseDate: String? = null,
    @SerialName("artist-credit")
    val artistCredit: List<MbArtistCredit> = emptyList(),
)

// One credited artist; joinphrase glues it to the next one (" feat. ", " & "), "" for the last
@Serializable
private data class MbArtistCredit(
    val name: String,
    val joinphrase: String = "",
)

// Recording search (last step of the chain): every recording carries the releases it appears on, and only
// their release group matters here (one album, all editions). The score sits on the recording, not on the group
@Serializable
private data class MbRecordingResponse(
    val recordings: List<MbRecording> = emptyList(),
)

@Serializable
private data class MbRecording(
    val score: Int = 0,
    val releases: List<MbRelease> = emptyList(),
)

@Serializable
private data class MbRelease(
    @SerialName("release-group")
    val releaseGroup: MbReleaseGroup? = null,
)

@Serializable
private data class MbArtistSearchResponse(
    val artists: List<MbArtist> = emptyList(),
)

@Serializable
private data class MbArtist(
    val id: String,
    val name: String,
    @SerialName("sort-name")
    val sortName: String = "",
    val disambiguation: String = "",
    val country: String? = null,
    val type: String? = null,
    val score: Int = 0,
)

@Serializable
private data class MbGenre(
    val name: String,
    val count: Int = 0,
)

@Serializable
private data class MbReleaseGroupDetail(
    @SerialName("primary-type")
    val primaryType: String? = null,
    @SerialName("first-release-date")
    val firstReleaseDate: String? = null,
    val genres: List<MbGenre> = emptyList(),
)

@Serializable
private data class MbReleaseBrowseResponse(
    val releases: List<MbReleaseFull> = emptyList(),
)

@Serializable
private data class MbReleaseFull(
    val date: String? = null,
    val country: String? = null,
    @SerialName("label-info")
    val labelInfo: List<MbLabelInfo> = emptyList(),
)

@Serializable
private data class MbLabelInfo(
    val label: MbLabel? = null,
)

@Serializable
private data class MbLabel(
    val name: String? = null,
)

// Track list of a release group: every edition (release) carries its media, every medium its tracks.
// A track's own title can differ from the recording's ("Airbag (remastered)"), so both are collected
@Serializable
private data class MbReleaseTracksResponse(
    val releases: List<MbReleaseTracks> = emptyList(),
)

@Serializable
private data class MbReleaseTracks(
    val media: List<MbMedium> = emptyList(),
)

@Serializable
private data class MbMedium(
    val tracks: List<MbTrack> = emptyList(),
)

@Serializable
private data class MbTrack(
    val title: String = "",
    val recording: MbRecordingTitle? = null,
)

@Serializable
private data class MbRecordingTitle(
    val title: String = "",
)

// One search result for the cover grid. year - first 4 chars of first-release-date; type - "Album", "Single", ...
data class CoverCandidate(
    val mbid: String,
    val title: String,
    val artist: String,
    val year: String?,
    val type: String?,
    val score: Int,
)

// One row of the artist list. name is what MusicBrainz stores (often the original script), sortName is
// usually its latin form, disambiguation separates same-named artists ("Japanese city pop singer")
data class ArtistCandidate(
    val mbid: String,
    val name: String,
    val sortName: String,
    val disambiguation: String,
    val country: String?,
    val type: String?,
    val score: Int,
)

// Same shape as CoverSearchResult, for the artist lookup that precedes a discography browse
sealed interface ArtistSearchResult {
    data class Success(val items: List<ArtistCandidate>) : ArtistSearchResult
    data class Error(val message: String) : ArtistSearchResult
}

data class ReleaseInfo(
    val date: String?,
    val country: String?,
    val label: String?,
    val primaryType: String?,
    val genre: String?,
)

sealed interface TrackTitlesResult {
    data class Success(val titles: List<String>) : TrackTitlesResult
    data class Error(val message: String) : TrackTitlesResult
}

sealed interface ReleaseInfoResult {
    data class Success(val info: ReleaseInfo) : ReleaseInfoResult
    data class Error(val message: String) : ReleaseInfoResult
}

// Which step of the chain produced the results; the label goes above the grid, so the user sees
// how far the search had to stretch for them
enum class CoverSearchStep(val label: String) {
    EXACT("Exact album match"),
    LOOSE("Loose album match"),
    SONG("Found by song"),
    ARTIST("Artist discography"),
}

// Same shape as LyricsSearchResult: a list (maybe empty, step = null) or an error text for the dialog / Fetch all
sealed interface CoverSearchResult {
    data class Success(val items: List<CoverCandidate>, val step: CoverSearchStep?) : CoverSearchResult
    data class Error(val message: String) : CoverSearchResult
}

// Shared by both parsers; the score comes from outside, since a release group nested in a release carries none
private fun MbReleaseGroup.toCandidate(score: Int): CoverCandidate = CoverCandidate(
    mbid = id,
    title = title,
    artist = artistCredit.joinToString("") { it.name + it.joinphrase },
    year = firstReleaseDate?.take(4)?.takeIf { it.isNotBlank() },
    type = primaryType,
    score = score,
)

// Pure parser so unit tests can verify JSON mapping without network calls
fun parseReleaseGroups(body: String): List<CoverCandidate> {
    val parsed = mbJson.decodeFromString<MbSearchResponse>(body)
    return parsed.releaseGroups.map { rg -> rg.toCandidate(rg.score) }
}

// Recording search returns many editions of the same album; keep the first (highest-scoring) per release-group
fun parseRecordingReleaseGroups(body: String): List<CoverCandidate> {
    val parsed = mbJson.decodeFromString<MbRecordingResponse>(body)
    return parsed.recordings
        .flatMap { recording ->
            recording.releases.mapNotNull { release ->
                release.releaseGroup?.toCandidate(recording.score)
            }
        }
        .distinctBy { it.mbid }
        .take(12)
}

// Pure parser for /ws/2/artist, tested without network like the others
fun parseArtists(body: String): List<ArtistCandidate> {
    val parsed = mbJson.decodeFromString<MbArtistSearchResponse>(body)
    return parsed.artists.map { artist ->
        ArtistCandidate(
            mbid = artist.id,
            name = artist.name,
            sortName = artist.sortName,
            disambiguation = artist.disambiguation,
            country = artist.country,
            type = artist.type,
            score = artist.score,
        )
    }
}

// Allowlist for Fetch all: only album-level search steps can auto-save by score.
// SONG scores reflect recording match (could be a compilation), and ARTIST browse has no score / is manual.
fun pickAutoCandidates(items: List<CoverCandidate>, step: CoverSearchStep?): List<CoverCandidate> =
    if (step == CoverSearchStep.EXACT || step == CoverSearchStep.LOOSE) {
        items.filter { it.score >= AUTO_COVER_MIN_SCORE }.take(3)
    } else {
        emptyList()
    }

// Sort discography newest-first by year (missing year at the end), then alphabetically by title
fun sortDiscography(items: List<CoverCandidate>): List<CoverCandidate> =
    items.sortedWith(compareByDescending<CoverCandidate> { it.year ?: "0000" }.thenBy { it.title })

// What a browsed discography can be narrowed to. ALL keeps everything, including compilations, live albums
// and groups with no primary type at all
enum class ReleaseTypeFilter(val label: String, val type: String?) {
    ALL("All", null),
    ALBUM("Album", "Album"),
    SINGLE("Single", "Single"),
    EP("EP", "EP"),
}

// Narrows an already browsed discography; no extra request, just fewer cells asking Cover Art Archive
fun List<CoverCandidate>.filterByType(filter: ReleaseTypeFilter): List<CoverCandidate> =
    if (filter.type == null) this else this.filter { it.type == filter.type }

// Inside a quoted Lucene phrase only \ and " are special. Backslash first, or the escapes added for quotes double
private fun escapeLucenePhrase(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

private fun phrase(field: String, value: String): String =
    """$field:"${escapeLucenePhrase(value)}""""

// Lucene query for the release-group search: releasegroup:"Album" AND artist:"Artist"; blank artist -> album part only.
// "?: return" - Elvis with return: no artist -> leave the function with the album part right away
fun buildReleaseGroupQuery(album: String, artist: String?): String {
    val albumPart = phrase("releasegroup", album)
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return albumPart
    return "$albumPart AND ${phrase("artist", cleanArtist)}"
}

// Tokenized fallback when punctuation/editions break an exact phrase; null if no alphanumeric tokens remain
fun buildLooseReleaseGroupQuery(album: String, artist: String?): String? {
    val tokens = album.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return null
    val albumPart = "releasegroup:(${tokens.joinToString(" ")})"
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return albumPart
    return "$albumPart AND ${phrase("artist", cleanArtist)}"
}

// Last step of the chain: the song itself, so a blank or wrong album tag still finds something
fun buildRecordingQuery(title: String, artist: String?): String {
    val titlePart = phrase("recording", title)
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return titlePart
    return "$titlePart AND ${phrase("artist", cleanArtist)}"
}

// Matches localized/scripted names via aliases and romanized sort-name (e.g. Japanese "杏里" <-> "Anri").
// Parentheses are mandatory because Lucene OR has lower precedence than adjacent clauses.
fun buildArtistQuery(name: String): String =
    "(${phrase("artist", name)} OR ${phrase("alias", name)} OR ${phrase("sortname", name)})"

// Cover Art Archive front image URL for a release group (e.g. 250 for thumbnails, 500 for saving)
fun coverArtUrl(mbid: String, size: Int): String =
    "https://coverartarchive.org/release-group/$mbid/front-$size"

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

// Every distinct song title of a release group, across all its editions
fun parseReleaseTrackTitles(body: String): List<String> =
    mbJson.decodeFromString<MbReleaseTracksResponse>(body)
        .releases
        .flatMap { release -> release.media }
        .flatMap { medium -> medium.tracks }
        .flatMap { track -> listOf(track.title, track.recording?.title.orEmpty()) }
        .filter { it.isNotBlank() }
        .distinct()

// Key for comparing a file's title with a MusicBrainz one: case, spaces and punctuation differ far too often
// ("Paranoid Android" / "paranoid android" / "Paranoid-Android"), everything else is left alone so that
// titles in any script still compare correctly
fun titleKey(title: String): String =
    title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")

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

// Fetches release-group metadata (genres, type, first-release-date) and earliest edition details
// (date, country, label) via two rate-limited MusicBrainz requests.
suspend fun fetchReleaseInfo(mbid: String): ReleaseInfoResult =
    mbSafe(error = ReleaseInfoResult::Error) {
        val groupBody = mbGet(releaseGroupDetailUrl(mbid))
        val group = mbJson.decodeFromString<MbReleaseGroupDetail>(groupBody)

        val releasesBody = mbGet(browseReleasesUrl(mbid))
        val releases = mbJson.decodeFromString<MbReleaseBrowseResponse>(releasesBody).releases

        val earliest = releases
            .sortedBy { it.date?.takeIf { d -> d.isNotBlank() } ?: "9999" }
            .firstOrNull()

        val topGenre = group.genres
            .filter { it.name.isNotBlank() }
            .maxByOrNull { it.count }
            ?.name

        val labelName = earliest
            ?.labelInfo
            ?.firstNotNullOfOrNull { it.label?.name?.takeIf { n -> n.isNotBlank() } }

        val date = earliest?.date?.takeIf { it.isNotBlank() }
            ?: group.firstReleaseDate?.takeIf { it.isNotBlank() }

        val country = earliest?.country?.takeIf { it.isNotBlank() }

        ReleaseInfoResult.Success(
            ReleaseInfo(
                date = date,
                country = country,
                label = labelName,
                primaryType = group.primaryType?.takeIf { it.isNotBlank() },
                genre = topGenre,
            )
        )
    }
