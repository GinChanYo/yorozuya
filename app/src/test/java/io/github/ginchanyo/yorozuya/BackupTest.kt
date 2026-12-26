package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Small pure helpers of the backup format (Backup.kt)
class BackupTest {

    private val ref = BackupTrackRef(fileName = "one.mp3", relativePath = "Music/", title = "One")

    @Test
    fun `a backup with nothing in it is empty`() {
        assertTrue(BackupFile().isEmpty())
    }

    @Test
    fun `any single entry makes a backup worth writing`() {
        // Each list on its own: forgetting one in isEmpty() would make the auto backup skip real data
        val nonEmpty = listOf(
            BackupFile(favorites = listOf(ref)),
            BackupFile(playlists = listOf(BackupPlaylist(name = "P", createdAt = 0))),
            BackupFile(lyrics = listOf(BackupLyrics(ref, plain = "text", synced = null))),
            BackupFile(offsets = listOf(BackupOffset(ref, offsetMs = 100))),
            BackupFile(overrides = listOf(BackupOverride(ref, title = "Fixed"))),
            BackupFile(artwork = listOf(BackupArtwork(ref, file = "a.jpg"))),
            BackupFile(hiddenArtwork = listOf(ref)),
        )
        nonEmpty.forEach { assertFalse(it.isEmpty()) }
    }

    @Test
    fun `restore summary mentions covers only when some were linked`() {
        assertEquals(
            "Restored 2 playlists, 10 tracks, 1 not found",
            RestoreResult(matched = 10, missing = 1, playlists = 2, covers = 0).summary()
        )
        assertEquals(
            "Restored 2 playlists, 10 tracks, 1 not found, 3 covers",
            RestoreResult(matched = 10, missing = 1, playlists = 2, covers = 3).summary()
        )
    }
}
