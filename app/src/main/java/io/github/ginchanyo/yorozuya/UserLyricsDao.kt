package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface UserLyricsDao {
    // null when the user hasn't saved lyrics for this track
    @Query("SELECT * FROM user_lyrics WHERE trackId = :trackId")
    suspend fun get(trackId: Long): UserLyricsEntity?

    // Every saved lyrics row, for the backup
    @Query("SELECT * FROM user_lyrics")
    suspend fun getAll(): List<UserLyricsEntity>

    @Upsert
    suspend fun set(entity: UserLyricsEntity)

    // Backup import: existing lyrics win. Returns -1 when the track already had a row (nothing inserted)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(entity: UserLyricsEntity): Long

    @Query("DELETE FROM user_lyrics WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
