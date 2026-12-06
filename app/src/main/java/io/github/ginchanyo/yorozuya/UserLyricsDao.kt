package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

@Dao
interface UserLyricsDao {
    // null when the user hasn't saved lyrics for this track
    @Query("SELECT * FROM user_lyrics WHERE trackId = :trackId")
    suspend fun get(trackId: Long): UserLyricsEntity?

    @Upsert
    suspend fun set(entity: UserLyricsEntity)

    @Query("DELETE FROM user_lyrics WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
