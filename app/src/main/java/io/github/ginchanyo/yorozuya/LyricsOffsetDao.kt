package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface LyricsOffsetDao {

    // Long? - null when the track has no row (offset 0); emits again on every change of the table
    @Query("SELECT offsetMs FROM lyrics_offsets WHERE trackId = :trackId")
    fun observe(trackId: Long): Flow<Long?>

    // Every saved offset, for the backup
    @Query("SELECT * FROM lyrics_offsets")
    suspend fun getAll(): List<LyricsOffsetEntity>

    // Upsert = insert, or update the existing row with the same trackId
    @Upsert
    suspend fun set(entity: LyricsOffsetEntity)

    // Backup import: an offset already set on this device wins
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: LyricsOffsetEntity)

    @Query("DELETE FROM lyrics_offsets WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
