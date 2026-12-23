package io.github.ginchanyo.yorozuya

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import kotlinx.coroutines.flow.Flow

// Cached release/release-group metadata from MusicBrainz; nullable fields allow clean AutoMigration
// and let partial updates (like saving only releaseGroupMbid on cover pick) keep existing details.
@Entity(tableName = "track_release_info")
data class TrackReleaseInfoEntity(
    @PrimaryKey val trackId: Long,
    val releaseGroupMbid: String? = null,
    val date: String? = null,
    val country: String? = null,
    val label: String? = null,
    val primaryType: String? = null,
)

@Dao
interface TrackReleaseInfoDao {
    @Query("SELECT * FROM track_release_info")
    fun observeAll(): Flow<List<TrackReleaseInfoEntity>>

    @Query("SELECT * FROM track_release_info WHERE trackId = :trackId LIMIT 1")
    suspend fun get(trackId: Long): TrackReleaseInfoEntity?

    @Upsert
    suspend fun set(entity: TrackReleaseInfoEntity)

    @Query("DELETE FROM track_release_info WHERE trackId = :trackId")
    suspend fun remove(trackId: Long)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMbidIfAbsent(entity: TrackReleaseInfoEntity): Long

    @Query("UPDATE track_release_info SET releaseGroupMbid = :mbid WHERE trackId = :trackId")
    suspend fun updateMbid(trackId: Long, mbid: String)

    // Same insert-or-update pattern as PlaylistDao.addTrack so picking a cover does not wipe
    // previously fetched date/country/label/primaryType fields.
    @Transaction
    suspend fun setMbid(trackId: Long, mbid: String) {
        insertMbidIfAbsent(TrackReleaseInfoEntity(trackId = trackId, releaseGroupMbid = mbid))
        updateMbid(trackId, mbid)
    }
}
