package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TrackOverrideDao {
    // every correction, emits again on each change
    @Query("SELECT * FROM track_overrides")
    fun observeAll(): Flow<List<TrackOverrideEntity>>

    // for the service, reads once
    @Query("SELECT * FROM track_overrides WHERE trackId = :trackId")
    suspend fun get(trackId: Long): TrackOverrideEntity?

    // Upsert = insert, or update the existing row with the same trackId
    @Upsert
    suspend fun set(entity: TrackOverrideEntity)

    // Every correction, for the backup
    @Query("SELECT * FROM track_overrides")
    suspend fun getAll(): List<TrackOverrideEntity>

    // Backup import: a correction already made on this device wins; returns -1 when the row existed
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: TrackOverrideEntity): Long

    // Reset / all fields cleared
    @Query("DELETE FROM track_overrides WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
