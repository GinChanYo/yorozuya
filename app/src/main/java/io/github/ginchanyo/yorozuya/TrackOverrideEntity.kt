package io.github.ginchanyo.yorozuya

import androidx.room3.Entity
import androidx.room3.PrimaryKey

// Tag corrections set by the user ("Edit tags");
// the audio file is never changed.
// One row per track, null field = tag from the file
@Entity(tableName = "track_overrides")
data class TrackOverrideEntity(
    @PrimaryKey val trackId: Long,
    val title: String?,
    val artist: String?,
    val album: String?
)
