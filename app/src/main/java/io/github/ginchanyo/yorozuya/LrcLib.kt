package io.github.ginchanyo.yorozuya

import android.util.Log
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

// The LRCLIB client: exact lookup by tags with a fuzzy search as the fallback, the editor's free-text search,
// and picking the best of several results. The chain that decides when to ask LRCLIB at all (memory, the
// user's lyrics, the stored answer) is loadLyrics in Lyrics.kt

// Own parser: backupJson's settings are for the backup format, here only unknown keys matter
private val lyricsJson = Json { ignoreUnknownKeys = true }

// Response model for LRCLIB /api/get, /api/search; default values prevent crashes if optional fields are omitted.
@Serializable
data class LrcLibResponse(
    val id: Long = 0,
    val trackName: String = "",
    val artistName: String = "",
    val albumName: String? = null,
    val duration: Double = 0.0,
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null
)

// Result of /api/search; an empty list in Success means "nothing found"
sealed interface LyricsSearchResult {
    data class Success(val items: List<LrcLibResponse>) : LyricsSearchResult
    data class Error(val message: String) : LyricsSearchResult
}

// Maps an LRCLIB track payload to a domain LyricsResult, treating blank lyrics as absent
fun LrcLibResponse.toLyricsResult(): LyricsResult {
    val plain = plainLyrics?.takeIf { it.isNotBlank() }
    val synced = syncedLyrics?.takeIf { it.isNotBlank() }
    return when {
        instrumental -> LyricsResult.Instrumental
        plain == null && synced == null -> LyricsResult.NotFound
        else -> LyricsResult.Found(plain, synced)
    }
}

// Shared by the editor's free-text search and the fetchLyrics fallback.
// No 404 branch: nothing found = 200 with "[]"
private suspend fun runSearch(url: HttpUrl): LyricsSearchResult = withContext(Dispatchers.IO) {
    try {
        httpClient.newCall(appRequest(url)).execute().use { response ->
            when {
                !response.isSuccessful -> LyricsSearchResult.Error("HTTP ${response.code}")
                else -> LyricsSearchResult.Success(parseSearchResponse(response.body.string()))
            }
        }
    } catch (e: IOException) {
        LyricsSearchResult.Error(e.message ?: "Network error")
    } catch (e: SerializationException) {
        LyricsSearchResult.Error(e.message ?: "Parse error")
    }
}

// Loads lyrics from LRCLIB by name, artist, duration and (optionally) album,
// falling back to /api/search when exact lookup is skipped or returns 404
suspend fun fetchLyrics(track: Track): LyricsResult {
    return withContext(Dispatchers.IO) {
        Log.d("Lyrics", "Fetching: ${track.title}")

        val artist = track.artist?.takeIf { it.isNotBlank() }
        val exactResult: LyricsResult = if (artist == null) {
            LyricsResult.NotFound
        } else {
            // HttpUrl.Builder automatically URL-encodes spaces, '&', and special characters in query parameters.
            val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
                .addQueryParameter("track_name", track.title)
                .addQueryParameter("artist_name", artist)
                .addQueryParameter("duration", (track.duration / 1000).toString())

            if (track.album != null) {
                urlBuilder.addQueryParameter("album_name", track.album)
            }

            val request = appRequest(urlBuilder.build())

            try {
                // .use {} closes the Response body and returns the connection to the pool (like 'using' in C#).
                httpClient.newCall(request).execute().use { response ->
                    when {
                        response.code == 404 -> LyricsResult.NotFound
                        !response.isSuccessful -> LyricsResult.Error("HTTP ${response.code}")
                        else -> {
                            val bodyText = response.body.string()
                            lyricsJson.decodeFromString<LrcLibResponse>(bodyText).toLyricsResult()
                        }
                    }
                }
            } catch (e: IOException) {
                LyricsResult.Error(e.message ?: "Network error")
            } catch (e: SerializationException) {
                LyricsResult.Error(e.message ?: "Parse error")
            }
        }

        if (exactResult !is LyricsResult.NotFound) {
            return@withContext exactResult
        }

        // Fuzzy search by fields. Without an artist it goes by title alone: a common title ("Intro") could pick
        // another song of the same length, accepted as rare
        Log.d("Lyrics", "Exact lookup found nothing, searching: ${track.title}")
        val searchUrlBuilder = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", track.title)
        if (artist != null) {
            searchUrlBuilder.addQueryParameter("artist_name", artist)
        }

        when (val searchResult = runSearch(searchUrlBuilder.build())) {
            is LyricsSearchResult.Success -> {
                pickBestMatch(searchResult.items, track.duration / 1000.0)?.toLyricsResult()
                    ?: LyricsResult.NotFound
            }
            is LyricsSearchResult.Error -> LyricsResult.Error(searchResult.message)
        }
    }
}

// Free-text search on LRCLIB for the editor's search dialog
suspend fun searchLyrics(query: String): LyricsSearchResult {
    val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder()
        .addQueryParameter("q", query)
        .build()
    return runSearch(url)
}

// /api/search returns a JSON array. Pure function (no network) so it can be unit-tested;
// throws SerializationException on broken JSON, the caller handles it
fun parseSearchResponse(body: String): List<LrcLibResponse> {
    return lyricsJson.decodeFromString<List<LrcLibResponse>>(body)
}

// How far (seconds) a search result's length may be from the track's. Chosen wider than LRCLIB's own ±2 s
// on purpose: more near matches get used; a small drift of synced times is fixed with the offset
const val MATCH_TOLERANCE_SEC = 5.0

// Picks a candidate within MATCH_TOLERANCE_SEC that has non-blank lyrics: synced first, then the closest length
fun pickBestMatch(items: List<LrcLibResponse>, durationSec: Double): LrcLibResponse? {
    return items
        .filter { item ->
            val hasLyrics = !item.syncedLyrics.isNullOrBlank() || !item.plainLyrics.isNullOrBlank()
            hasLyrics && abs(item.duration - durationSec) <= MATCH_TOLERANCE_SEC
        }
        .sortedWith(
            compareBy(
                { it.syncedLyrics.isNullOrBlank() },
                { abs(it.duration - durationSec) }
            )
        )
        .firstOrNull()
}
