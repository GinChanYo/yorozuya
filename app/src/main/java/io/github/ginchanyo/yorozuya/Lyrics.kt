package io.github.ginchanyo.yorozuya

import kotlinx.serialization.Serializable

private val USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"

//  Response of LRCLIB /api/get. Defaults keep parsing from failing if the API omits a field
@Serializable
data class LrcLibResponse(
    val id: Long = 0,
    val trackName: String = "",
    val artistName: String = "",
    val instrumental: Boolean = false,
    val plainLyrics: String? = null,
    val syncedLyrics: String? = null
)

// Lyrics loading state. A when over it is checked by the compiler to cover every variant
sealed interface LyricsResult {
    data object Loading : LyricsResult
    data object NotFound : LyricsResult
    data object Instrumental : LyricsResult
    data class Found(val plain: String?, val synced: String?) : LyricsResult
    data class Error(val message: String) : LyricsResult
}