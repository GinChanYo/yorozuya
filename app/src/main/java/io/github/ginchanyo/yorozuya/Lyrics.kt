package io.github.ginchanyo.yorozuya

import android.util.Log
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

private val USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"

// Created once on first access; OkHttpClient holds a connection pool, so one instance is shared app-wide.
private val httpClient by lazy { OkHttpClient() }

// Own parser: backupJson's settings are for the backup format, here only unknown keys matter
private val lyricsJson = Json { ignoreUnknownKeys = true }

// Response model for LRCLIB /api/get; default values prevent crashes if optional fields are omitted.
@Serializable
data class LrcLibResponse(
    val id: Long = 0,
    val trackName: String = "",
    val artistName: String = "",
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null
)

// Lyrics loading states; the compiler enforces exhaustive handling in when expressions.
sealed interface LyricsResult {
    data object Loading : LyricsResult
    data object NotFound : LyricsResult
    data object Instrumental : LyricsResult
    data class Found(val plain: String?, val synced: String?) : LyricsResult
    data class Error(val message: String) : LyricsResult
}

// Loads lyrics from LRCLIB by name, artist, duration and (optionally) album
suspend fun fetchLyrics(track: Track): LyricsResult {
    if (track.artist == null) return LyricsResult.NotFound

    return withContext(Dispatchers.IO) {
        Log.d("Lyrics", "Fetching: ${track.title}")

        // HttpUrl.Builder automatically URL-encodes spaces, '&', and special characters in query parameters.
        val urlBuilder = "https://lrclib.net/api/get".toHttpUrl().newBuilder()
            .addQueryParameter("track_name", track.title)
            .addQueryParameter("artist_name", track.artist)
            .addQueryParameter("duration", (track.duration / 1000).toString())

        if (track.album != null) {
            urlBuilder.addQueryParameter("album_name", track.album)
        }

        val request = Request.Builder()
            .url(urlBuilder.build())
            .header("User-Agent", USER_AGENT)
            .build()

        try {
            // .use {} closes the Response body and returns the connection to the pool (like 'using' in C#).
            httpClient.newCall(request).execute().use { response ->
                when {
                    response.code == 404 -> LyricsResult.NotFound
                    !response.isSuccessful -> LyricsResult.Error("HTTP ${response.code}")
                    else -> {
                        val bodyText = response.body.string()
                        val data = lyricsJson.decodeFromString<LrcLibResponse>(bodyText)
                        when {
                            data.instrumental -> LyricsResult.Instrumental
                            data.plainLyrics.isNullOrBlank() && data.syncedLyrics.isNullOrBlank() -> LyricsResult.NotFound
                            else -> LyricsResult.Found(data.plainLyrics, data.syncedLyrics)
                        }
                    }
                }
            }
        } catch (e: IOException) {
            LyricsResult.Error(e.message ?: "Network error")
        } catch (e: SerializationException) {
            LyricsResult.Error(e.message ?: "Parse error")
        }
    }
}
