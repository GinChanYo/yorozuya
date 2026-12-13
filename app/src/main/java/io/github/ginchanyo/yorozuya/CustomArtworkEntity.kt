package io.github.ginchanyo.yorozuya

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

// Cover picked by the user (local file or downloaded), wins over embedded art and cover.jpg.
// One row per track; the image itself is a copy in filesDir/artwork.
// Only the file name is stored, not the full path: the path differs after a reinstall / on another device.
// Several rows may share one file ("Apply to whole album")
@Entity(tableName = "custom_artwork")
data class CustomArtworkEntity(
    @PrimaryKey
    val trackId: Long,
    // Column stays "filename": the DB was already migrated to version 7 with that name
    @ColumnInfo(name = "filename")
    val fileName: String
)
