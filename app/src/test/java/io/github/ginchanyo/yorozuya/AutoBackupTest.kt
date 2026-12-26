package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

// Rules of the automatic backup. All of it is pure, so no Room, no SAF and no Context here
class AutoBackupTest {

    private val day = 86_400_000L

    private fun autoName(stamp: String) = "$AUTO_BACKUP_PREFIX$stamp$BACKUP_EXTENSION"

    @Test
    fun `auto backup name is zero-padded`() {
        val january = backupFileName(LocalDateTime.of(2026, 1, 2, 3, 4))
        val december = backupFileName(LocalDateTime.of(2026, 12, 26, 14, 30))

        assertEquals("yorozuya-auto-2026-01-02-0304.zip", january)
        assertEquals("yorozuya-auto-2026-12-26-1430.zip", december)
        assertTrue(january < december)
    }

    @Test
    fun `manual export name carries the time too`() {
        assertEquals("yorozuya-2026-12-26-2159.zip", manualBackupFileName(LocalDateTime.of(2026, 12, 26, 21, 59)))
    }

    @Test
    fun `every Yorozuya backup is recognised, nothing else`() {
        assertTrue(isBackupName(autoName("2026-12-26-1430")))
        assertTrue(isBackupName("yorozuya-2026-12-26-2159.zip"))
        // Older manual exports and the system's numbered copies of them
        assertTrue(isBackupName("yorozuya-2026-12-26.zip"))
        assertTrue(isBackupName("yorozuya-2026-12-26 (8).zip"))

        assertFalse(isBackupName("holiday-photos.zip"))
        assertFalse(isBackupName("yorozuya-2026-12-26.txt"))
        assertFalse(isBackupName("my-yorozuya-2026-12-26.zip"))
    }

    // modifiedAt in minutes, so the order is easy to read
    private fun entry(name: String, minute: Long) = BackupEntry(name, minute * 60_000)

    @Test
    fun `rotation counts manual exports and keeps the newest`() {
        // The device case: nine manual exports of one day, keep = 5
        val files = listOf(entry("yorozuya-2026-12-26.zip", 0)) +
            (1..8).map { entry("yorozuya-2026-12-26 ($it).zip", it.toLong()) }

        val deleted = oldBackupsToDelete(files, keep = 5)

        assertEquals(
            listOf(
                "yorozuya-2026-12-26.zip",
                "yorozuya-2026-12-26 (1).zip",
                "yorozuya-2026-12-26 (2).zip",
                "yorozuya-2026-12-26 (3).zip",
            ),
            deleted
        )
    }

    @Test
    fun `order comes from the time, not from the name`() {
        // By name "(10)" sorts before "(2)" and "auto" before a date; only the time is right
        val files = listOf(
            entry("yorozuya-2026-12-26 (10).zip", 3),
            entry("yorozuya-2026-12-26 (2).zip", 1),
            entry(autoName("2026-12-25-0900"), 2),
        )

        assertEquals(listOf("yorozuya-2026-12-26 (2).zip"), oldBackupsToDelete(files, keep = 2))
    }

    @Test
    fun `foreign files are never deleted`() {
        val files = listOf(
            entry("notes.txt", 0),
            entry("holiday-photos.zip", 1),
            entry(autoName("2026-12-01-1000"), 2),
            entry("yorozuya-2026-12-02-1000.zip", 3),
        )

        assertEquals(listOf(autoName("2026-12-01-1000")), oldBackupsToDelete(files, keep = 1))
    }

    @Test
    fun `lowering the limit drops everything above it at once`() {
        val files = (1..9).map { entry(autoName("2026-12-0$it-1000"), it.toLong()) }

        val deleted = oldBackupsToDelete(files, keep = 5)

        assertEquals((1..4).map { autoName("2026-12-0$it-1000") }, deleted)
    }

    @Test
    fun `rotation does nothing while there are fewer backups than kept`() {
        val files = listOf(entry(autoName("2026-12-01-1000"), 1), entry("yorozuya-2026-12-02-1000.zip", 2))

        assertTrue(oldBackupsToDelete(files, keep = 5).isEmpty())
        assertTrue(oldBackupsToDelete(emptyList(), keep = 5).isEmpty())
    }

    @Test
    fun `a non-positive keep deletes nothing instead of everything`() {
        val files = listOf(entry(autoName("2026-12-01-1000"), 1), entry(autoName("2026-12-02-1000"), 2))

        assertTrue(oldBackupsToDelete(files, keep = 0).isEmpty())
        assertTrue(oldBackupsToDelete(files, keep = -3).isEmpty())
    }

    @Test
    fun `Off never backs up`() {
        assertFalse(isBackupDue(lastAt = 0L, period = BackupPeriod.OFF, now = 10 * day))
        assertFalse(isBackupDue(lastAt = 1L, period = BackupPeriod.OFF, now = 10 * day))
    }

    @Test
    fun `the first backup is always due`() {
        assertTrue(isBackupDue(lastAt = 0L, period = BackupPeriod.DAILY, now = 1L))
    }

    @Test
    fun `a backup is due once the period has passed`() {
        val lastAt = 100 * day

        assertFalse(isBackupDue(lastAt, BackupPeriod.DAILY, lastAt + day - 1))
        assertTrue(isBackupDue(lastAt, BackupPeriod.DAILY, lastAt + day))

        assertFalse(isBackupDue(lastAt, BackupPeriod.WEEKLY, lastAt + 6 * day))
        assertTrue(isBackupDue(lastAt, BackupPeriod.WEEKLY, lastAt + 7 * day))

        // 30 * 86_400_000 overflows an Int; this fails if the Long is lost somewhere
        assertFalse(isBackupDue(lastAt, BackupPeriod.MONTHLY, lastAt + 29 * day))
        assertTrue(isBackupDue(lastAt, BackupPeriod.MONTHLY, lastAt + 30 * day))
    }

    @Test
    fun `the last backup time is shown without seconds`() {
        val utc = ZoneId.of("UTC")
        // 2026-12-26 14:30 UTC
        val stamp = LocalDateTime.of(2026, 12, 26, 14, 30).atZone(utc).toInstant().toEpochMilli()

        assertEquals("2026-12-26 14:30", formatBackupTime(stamp, utc))
    }
}
