package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

// A track whose cover from the files (embedded in the audio file, or the folder's cover.jpg) the user hid:
// the app shows ♪ instead, the notification included. The files themselves are never touched - removing
// embedded art needs tag writing (0.6), and a cover.jpg belongs to every track of its folder.
// Priority: custom cover > hidden > file cover, and the first two are independent: a picked or fetched cover
// shows over a hidden one, and removing it later brings back ♪, not the hidden file cover.
// For Fetch all a hidden cover counts as missing - that is the point: fix the tags, hide the wrong cover,
// and Fetch all looks the right one up by the new tags
@Entity(tableName = "hidden_artwork")
data class HiddenArtworkEntity(
    @PrimaryKey val trackId: Long,
)

@Dao
interface HiddenArtworkDao {
    // Ids of every track with a hidden cover; emits again on each change (allTracks, the service)
    @Query("SELECT trackId FROM hidden_artwork")
    fun observeIds(): Flow<List<Long>>

    @Query("SELECT * FROM hidden_artwork")
    suspend fun getAll(): List<HiddenArtworkEntity>

    // A list: "Apply to whole album" hides every track of it at once. IGNORE - an already hidden one stays as is
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun hideAll(rows: List<HiddenArtworkEntity>)

    // Backup restore; -1 when the track was hidden already
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(row: HiddenArtworkEntity): Long

    // "Show file cover" (for the whole album too); Room expands the list into IN (1, 2, 3)
    @Query("DELETE FROM hidden_artwork WHERE trackId IN (:ids)")
    suspend fun showAll(ids: List<Long>)

    // Deleting the song from the device
    @Query("DELETE FROM hidden_artwork WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)
}
