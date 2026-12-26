package io.github.ginchanyo.yorozuya

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers

@Database(
    entities = [
        FavoriteEntity::class,
        PlaylistEntity::class,
        PlaylistTrackEntity::class,
        LyricsOffsetEntity::class,
        UserLyricsEntity::class,
        TrackOverrideEntity::class,
        CustomArtworkEntity::class,
        TrackReleaseInfoEntity::class,
        LrcLibLyricsEntity::class,
        HiddenArtworkEntity::class,
    ],
    version = 11,
    // Whole upgrade chain: an installation on any older version is migrated step by step.
    // 2->3: position column in favorites (for reordering)
    // 3->4: lyrics_offsets table
    // 4->5: user_lyrics table
    // 5->6: track_overrides table
    // 6->7: custom_artwork table
    // 7->8: albumArtist + genre columns in track_overrides
    // 8->9: track_release_info table
    // 9->10: lrclib_lyrics table (offline lyrics)
    // 10->11: hidden_artwork table (cover from the files hidden by the user)
    autoMigrations = [
        AutoMigration(from = 1, to = 2),
        AutoMigration(from = 2, to = 3),
        AutoMigration(from = 3, to = 4),
        AutoMigration(from = 4, to = 5),
        AutoMigration(from = 5, to = 6),
        AutoMigration(from = 6, to = 7),
        AutoMigration(from = 7, to = 8),
        AutoMigration(from = 8, to = 9),
        AutoMigration(from = 9, to = 10),
        AutoMigration(from = 10, to = 11),
    ]
)
abstract class YorozuyaDatabase : RoomDatabase() {
    abstract fun favoriteDao(): FavoriteDao
    abstract fun playlistDao(): PlaylistDao
    abstract fun lyricsOffsetDao(): LyricsOffsetDao
    abstract fun userLyricsDao(): UserLyricsDao
    abstract fun trackOverrideDao(): TrackOverrideDao
    abstract fun customArtworkDao(): CustomArtworkDao
    abstract fun trackReleaseInfoDao(): TrackReleaseInfoDao
    abstract fun lrcLibLyricsDao(): LrcLibLyricsDao
    abstract fun hiddenArtworkDao(): HiddenArtworkDao

    companion object {
        @Volatile
        private var instance: YorozuyaDatabase? = null

        fun get(context: Context): YorozuyaDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context.applicationContext).also { instance = it }
            }

        private fun build(appContext: Context): YorozuyaDatabase =
            Room.databaseBuilder<YorozuyaDatabase>(
                context = appContext,
                name = appContext.getDatabasePath("yorozuya.db").absolutePath
            )
                .setDriver(BundledSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
    }
}

// Every table that keys on a track id. A new table like that must be added here too,
// or deleting a song from the device leaves its rows behind. Extension function on the database:
// called like a method, db.removeTrackRows(id), without being part of the Room class itself
suspend fun YorozuyaDatabase.removeTrackRows(trackId: Long) {
    customArtworkDao().remove(trackId)
    trackOverrideDao().remove(trackId)
    trackReleaseInfoDao().remove(trackId)
    userLyricsDao().remove(trackId)
    lrcLibLyricsDao().remove(trackId)
    lyricsOffsetDao().remove(trackId)
    favoriteDao().remove(trackId)
    playlistDao().removeTrackEverywhere(trackId)
    hiddenArtworkDao().remove(trackId)
}
