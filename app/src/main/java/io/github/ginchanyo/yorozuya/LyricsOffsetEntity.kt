package io.github.ginchanyo.yorozuya

import androidx.room3.Entity
import androidx.room3.PrimaryKey

// Manual lyrics offset for one track, > 0 = lyrics appear later.
// No row = offset 0: the row is deleted when the offset goes back to 0, so the table holds only real adjustments
@Entity(tableName = "lyrics_offsets")
data class LyricsOffsetEntity(
    @PrimaryKey val trackId: Long,
    val offsetMs: Long
)