package io.github.ginchanyo.yorozuya

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.IOException

// MusicBrainz release-group search + Cover Art Archive image URLs, for "Find cover" in Edit tags & cover.
// Release group = an album regardless of editions (CD, vinyl, reissues), so one result per album.
// Limit: 1 request per second per client - search only on a button press, never per keystroke

// Fetch all saves a cover without asking, so only confident matches (MusicBrainz score 0-100).
// const - compile-time constant, like C# const
const val AUTO_COVER_MIN_SCORE = 90

// Own parser: other Json instances have domain-specific settings, here only unknown keys matter
private val mbJson = Json { ignoreUnknownKeys = true }

// Raw response models, private: nothing outside this file sees MusicBrainz's format, only CoverCandidate.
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

// One search result for the cover grid. year - first 4 chars of first-release-date; type - "Album", "Single", ...
data class CoverCandidate(
    val mbid: String,
    val title: String,
    val artist: String,
    val year: String?,
    val type: String?,
    val score: Int,
)

// Same shape as LyricsSearchResult: a list (maybe empty) or an error text for the dialog / Fetch all message
sealed interface CoverSearchResult {
    data class Success(val items: List<CoverCandidate>) : CoverSearchResult
    data class Error(val message: String) : CoverSearchResult
}

// Pure parser so unit tests can verify JSON mapping without network calls
fun parseReleaseGroups(body: String): List<CoverCandidate> {
    val parsed = mbJson.decodeFromString<MbSearchResponse>(body)
    return parsed.releaseGroups.map { rg ->
        CoverCandidate(
            mbid = rg.id,
            title = rg.title,
            artist = rg.artistCredit.joinToString("") { it.name + it.joinphrase },
            year = rg.firstReleaseDate?.take(4)?.takeIf { it.isNotBlank() },
            type = rg.primaryType,
            score = rg.score,
        )
    }
}

// Candidates Fetch all tries, in MusicBrainz order: score >= AUTO_COVER_MIN_SCORE, at most 3
// (many groups have no image, the next one may; 3 caps the downloads)
fun pickAutoCandidates(items: List<CoverCandidate>): List<CoverCandidate> =
    items.filter { it.score >= AUTO_COVER_MIN_SCORE }.take(3)

// Inside a quoted Lucene phrase only \ and " are special. Backslash first, or the escapes added for quotes double
private fun escapeLucenePhrase(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

// Lucene query for the release-group search: releasegroup:"Album" AND artist:"Artist"; blank artist -> album part only.
// "?: return" - Elvis with return: no artist -> leave the function with the album part right away
fun buildReleaseGroupQuery(album: String, artist: String?): String {
    val albumPart = """releasegroup:"${escapeLucenePhrase(album)}""""
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return albumPart
    return """$albumPart AND artist:"${escapeLucenePhrase(cleanArtist)}""""
}

// Cover Art Archive front image URL for a release group (e.g. 250 for thumbnails, 500 for saving)
fun coverArtUrl(mbid: String, size: Int): String =
    "https://coverartarchive.org/release-group/$mbid/front-$size"

// Release-group search, at most 12 results. addQueryParameter encodes spaces and quotes itself.
// Non-2xx (503 when MusicBrainz is busy) and network / parse failures -> Error, never an exception
suspend fun searchCovers(query: String): CoverSearchResult = withContext(Dispatchers.IO) {
    try {
        val url = "https://musicbrainz.org/ws/2/release-group".toHttpUrl().newBuilder()
            .addQueryParameter("query", query)
            .addQueryParameter("fmt", "json")
            .addQueryParameter("limit", "12")
            .build()

        httpClient.newCall(appRequest(url)).execute().use { response ->
            when {
                // 503 = MusicBrainz overloaded / search server down (lookups may still work); retry later
                response.code == 503 -> CoverSearchResult.Error("MusicBrainz is busy, try again later")
                !response.isSuccessful -> CoverSearchResult.Error("HTTP ${response.code}")
                else -> CoverSearchResult.Success(parseReleaseGroups(response.body.string()))
            }
        }
    } catch (e: IOException) {
        CoverSearchResult.Error(e.message ?: "Network error")
    } catch (e: SerializationException) {
        CoverSearchResult.Error(e.message ?: "Parse error")
    }
}
