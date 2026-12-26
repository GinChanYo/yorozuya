package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface CustomArtworkDao {
    // Every custom cover, emits again on each change (allTracks, the service)
    @Query("SELECT * FROM custom_artwork")
    fun observeAll(): Flow<List<CustomArtworkEntity>>

    // A list: "Apply to whole album" writes a row per track at once; a single track is a list of one
    @Upsert
    suspend fun setAll(rows: List<CustomArtworkEntity>)

    // The cover of one track; null = none. Read straight from the table where the observed list may be stale
    @Query("SELECT * FROM custom_artwork WHERE trackId = :trackId LIMIT 1")
    suspend fun get(trackId: Long): CustomArtworkEntity?

    // ✕ on the thumbnail
    @Query("DELETE FROM custom_artwork WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)

    // How many tracks still use this file; 0 -> the file can be deleted
    @Query("SELECT COUNT(*) FROM custom_artwork WHERE filename = :fileName")
    suspend fun countByFile(fileName: String): Int

    @Query("SELECT * FROM custom_artwork")
    suspend fun getAll(): List<CustomArtworkEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: CustomArtworkEntity): Long

    // ✕ + "whole album": one query for all tracks; Room expands the list into IN (1, 2, 3)
    @Query("DELETE FROM custom_artwork WHERE trackId IN (:ids)")
    suspend fun removeAll(ids: List<Long>)
}
