package io.github.ginchanyo.yorozuya

import androidx.room3.Entity
import androidx.room3.PrimaryKey

// Lyrics saved from the editor; take priority over LRCLIB and the cache. One row per track.
@Entity(tableName = "user_lyrics")
data class UserLyricsEntity(
    @PrimaryKey val trackId: Long,
    val plain: String?,
    val synced: String?
)