package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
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

    @Upsert
    suspend fun set(entity: TrackOverrideEntity)

    // Reset / all fields cleared
    @Query("DELETE FROM track_overrides WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
