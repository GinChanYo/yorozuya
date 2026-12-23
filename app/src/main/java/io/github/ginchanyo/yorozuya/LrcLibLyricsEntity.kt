package io.github.ginchanyo.yorozuya

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "lrclib_lyrics")
data class LrcLibLyricsEntity(
    @PrimaryKey val trackId: Long,
    // Tags the row was fetched with: it stays valid only while they match the track
    val title: String,
    val artist: String?,
    val album: String?,
    val durationSec: Int,
    val plain: String?,
    val synced: String?,
    val instrumental: Boolean,
    val fetchedAt: Long,
)
// The tags a stored answer is keyed by. A row is trusted only while they still match the track, so
// "Edit tags" or a retagged file makes it stale by itself - nothing has to invalidate anything explicitly
data class LyricsTags(
    val trackId: Long,
    val title: String,
    val artist: String?,
    val album: String?,
    val durationSec: Int,
)

// durationSec is exactly what fetchLyrics sends to LRCLIB, so a row and a request can never disagree
fun Track.lyricsTags(): LyricsTags = LyricsTags(
    trackId = id,
    title = title,
    artist = artist,
    album = album,
    durationSec = (duration / 1000).toInt(),
)

fun LrcLibLyricsEntity.matches(tags: LyricsTags): Boolean =
    trackId == tags.trackId &&
            title == tags.title &&
            artist == tags.artist &&
            album == tags.album &&
            durationSec == tags.durationSec

// Same mapping as LrcLibResponse.toLyricsResult: no text and not instrumental means "nothing found",
// which is stored on purpose - without it every restart would ask LRCLIB about the same track again
fun LrcLibLyricsEntity.toLyricsResult(): LyricsResult = when {
    instrumental -> LyricsResult.Instrumental
    plain == null && synced == null -> LyricsResult.NotFound
    else -> LyricsResult.Found(plain, synced)
}

// A stored "nothing found" is worth one more try after a month: LRCLIB keeps growing
const val NOT_FOUND_RETRY_MS = 30L * 24 * 60 * 60 * 1000

fun LrcLibLyricsEntity.isStaleNotFound(now: Long): Boolean =
    toLyricsResult() == LyricsResult.NotFound && now - fetchedAt >= NOT_FOUND_RETRY_MS

// Result -> row to store, or null for what must never be stored: an Error would stick to the track
// until the cache is cleared, and Loading is not an answer at all
fun LyricsResult.toCacheEntity(tags: LyricsTags, now: Long): LrcLibLyricsEntity? = when (this) {
    is LyricsResult.Error, LyricsResult.Loading -> null
    LyricsResult.NotFound -> tags.toRow(now, plain = null, synced = null, instrumental = false)
    LyricsResult.Instrumental -> tags.toRow(now, plain = null, synced = null, instrumental = true)
    is LyricsResult.Found -> tags.toRow(now, plain = plain, synced = synced, instrumental = false)
}

private fun LyricsTags.toRow(
    now: Long,
    plain: String?,
    synced: String?,
    instrumental: Boolean,
): LrcLibLyricsEntity = LrcLibLyricsEntity(
    trackId = trackId,
    title = title,
    artist = artist,
    album = album,
    durationSec = durationSec,
    plain = plain,
    synced = synced,
    instrumental = instrumental,
    fetchedAt = now,
)
