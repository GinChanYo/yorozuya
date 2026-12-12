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
import okhttp3.OkHttpClient
import okhttp3.Request

private val USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"

// Created once on first access; OkHttpClient holds a connection pool, so one instance is shared app-wide.
private val httpClient by lazy { OkHttpClient() }

// Own parser: backupJson's settings are for the backup format, here only unknown keys matter
private val lyricsJson = Json { ignoreUnknownKeys = true }

// [mm:ss.xx] text -> groups: minutes, seconds, fraction, text
private val LRC_LINE = Regex("""^\[(\d+):(\d+)\.(\d+)]\s*(.*)$""")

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

// Lyrics loading states; the compiler enforces exhaustive handling in when expressions.
sealed interface LyricsResult {
    data object Loading : LyricsResult
    data object NotFound : LyricsResult
    data object Instrumental : LyricsResult
    data class Found(val plain: String?, val synced: String?) : LyricsResult
    data class Error(val message: String) : LyricsResult
}

// Empty text means pause
data class LyricLine(
    val timeMs: Long,
    val text: String
)

// In-memory lyrics cache by track id. object = singleton (like a static class in C#): created on first
// access and lives as long as the app process, so it survives the Now screen leaving composition on tab switch.
// Plain mutableMapOf is not thread-safe: use it only from the main thread (the produceState body),
// never from inside fetchLyrics, which runs on Dispatchers.IO
object LyricsCache {
    private val cache = mutableMapOf<Long, LyricsResult>()

    // cache[id] returns null when the key is missing (like TryGetValue, without the out parameter)
    fun get(trackId: Long): LyricsResult? = cache[trackId]

    // The "what to cache" rule lives here, so callers can't break it. Error is never stored: one lost
    // connection would stick to the track until restart. NotFound is stored - the database won't change in a minute
    fun put(trackId: Long, result: LyricsResult) {
        if (result is LyricsResult.Error || result == LyricsResult.Loading) {
            return
        }
        cache[trackId] = result
    }

    fun remove(trackId: Long) {
        cache.remove(trackId)
    }
}

// Every LRCLIB request carries the app's User-Agent (LRCLIB asks clients to identify themselves)
private fun lrcLibRequest(url: HttpUrl): Request {
    return Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .build()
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
        httpClient.newCall(lrcLibRequest(url)).execute().use { response ->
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

            val request = lrcLibRequest(urlBuilder.build())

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

// Parses one LRC line; null if it has no timestamp
fun parseLrcLine(line: String): LyricLine? {
    return LRC_LINE.find(line)?.let { match ->
        val (min, sec, frac, text) = match.destructured

        // ".34" = centiseconds, ".345" = milliseconds: normalize both to 3 digits
        val ms = frac.padEnd(3, '0').take(3).toLong()
        val timestamp = min.toLong() * 60_000 + sec.toLong() * 1000 + ms

        LyricLine(timeMs = timestamp, text = text.trim())
    }
}

// Line without tag ([ar: ...], trash) gets thrown away
fun parseSyncedLyrics(synced: String): List<LyricLine> {
    return synced.lines().mapNotNull(::parseLrcLine)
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
