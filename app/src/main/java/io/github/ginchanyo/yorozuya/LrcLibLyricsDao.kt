package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Upsert

// Lyrics downloaded from LRCLIB, kept so the app has them offline and asks the server once per track.
// No Flow here: the rows are read inside the suspend chain (loadLyrics), not from composition
@Dao
interface LrcLibLyricsDao {
    @Query("SELECT * FROM lrclib_lyrics WHERE trackId = :trackId")
    suspend fun get(trackId: Long): LrcLibLyricsEntity?

    // Upsert: one row per track, a refetch replaces the previous answer
    @Upsert
    suspend fun set(entity: LrcLibLyricsEntity)

    // Track deleted from the device
    @Query("DELETE FROM lrclib_lyrics WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)

    // Settings -> "Clear lyrics cache"
    @Query("DELETE FROM lrclib_lyrics")
    suspend fun clear()
}
