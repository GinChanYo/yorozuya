package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File

// Round trip of the backup archive. No Room and no Track here: BackupFile is plain serializable data
// and BackupArchive.kt touches only java.io, so all of it runs in a normal JVM test
class BackupArchiveTest {

    // TemporaryFolder - JUnit rule that creates a directory before each test and deletes it after
    @get:Rule
    val temp = TemporaryFolder()

    private fun ref(name: String) = BackupTrackRef(
        fileName = name,
        relativePath = "Music/",
        title = name.substringBefore('.'),
        artist = "Artist",
        durationMs = 180_000,
    )

    // Writes an image into the source folder and returns its name
    private fun cover(dir: File, name: String, bytes: ByteArray = byteArrayOf(1, 2, 3)): String {
        File(dir, name).writeBytes(bytes)
        return name
    }

    private fun roundTrip(backup: BackupFile, source: File, target: File): ArchiveContent {
        val out = ByteArrayOutputStream()
        writeBackupArchive(out, backup, source)
        return readBackupArchive(ByteArrayInputStream(out.toByteArray()), target)
    }

    @Test
    fun `archive carries the json and the cover files`() {
        val source = temp.newFolder("source")
        val target = temp.newFolder("target")
        val name = cover(source, "a.jpg", byteArrayOf(7, 7, 7))
        val backup = BackupFile(
            favorites = listOf(ref("one.mp3")),
            artwork = listOf(BackupArtwork(ref("one.mp3"), name)),
        )

        val content = roundTrip(backup, source, target)

        assertEquals(1, content.backup.favorites.size)
        assertEquals("one.mp3", content.backup.favorites.single().fileName)
        assertEquals(listOf(name), content.backup.artwork.map { it.file })
        assertEquals(listOf(name), content.extracted)
        assertArrayEquals(byteArrayOf(7, 7, 7), File(target, name).readBytes())
    }

    @Test
    fun `a shared cover is stored once and unpacked once`() {
        val source = temp.newFolder("source")
        val target = temp.newFolder("target")
        val name = cover(source, "album.jpg")
        // "Apply to whole album": three rows, one file
        val backup = BackupFile(
            artwork = listOf(
                BackupArtwork(ref("one.mp3"), name),
                BackupArtwork(ref("two.mp3"), name),
                BackupArtwork(ref("three.mp3"), name),
            )
        )

        val content = roundTrip(backup, source, target)

        assertEquals(3, content.backup.artwork.size)
        assertEquals(listOf(name), content.extracted)
    }

    @Test
    fun `a cover already on this device is kept, not overwritten`() {
        val source = temp.newFolder("source")
        val target = temp.newFolder("target")
        val name = cover(source, "a.jpg", byteArrayOf(1))
        File(target, name).writeBytes(byteArrayOf(9, 9))
        val backup = BackupFile(artwork = listOf(BackupArtwork(ref("one.mp3"), name)))

        val content = roundTrip(backup, source, target)

        // Not reported as extracted: this import did not write it, so it must not be cleaned up either
        assertTrue(content.extracted.isEmpty())
        assertArrayEquals(byteArrayOf(9, 9), File(target, name).readBytes())
    }

    @Test
    fun `a backup from an older version is still read as plain json`() {
        val target = temp.newFolder("target")
        val json = backupJson.encodeToString(BackupFile(favorites = listOf(ref("one.mp3"))))

        val content = readBackupArchive(ByteArrayInputStream(json.toByteArray()), target)

        assertEquals(1, content.backup.favorites.size)
        assertTrue(content.backup.artwork.isEmpty())
        assertTrue(content.extracted.isEmpty())
    }

    @Test
    fun `an entry name cannot escape the artwork folder`() {
        val source = temp.newFolder("source")
        val target = temp.newFolder("target")
        val out = ByteArrayOutputStream()
        // Hand-built archive: a crafted name that would climb out of artworkDir (Zip Slip)
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("backup.json"))
            zip.write(backupJson.encodeToString(BackupFile()).toByteArray())
            zip.closeEntry()
            zip.putNextEntry(java.util.zip.ZipEntry("artwork/../../evil.jpg"))
            zip.write(byteArrayOf(6, 6, 6))
            zip.closeEntry()
        }

        val content = readBackupArchive(ByteArrayInputStream(out.toByteArray()), target)

        // The path is stripped, so the entry lands inside the artwork folder like any other name.
        // It belongs to no track, so the import's deleteIfUnused pass removes it afterwards
        assertEquals(listOf("evil.jpg"), content.extracted)
        assertTrue(File(target, "evil.jpg").isFile)
        // What matters: nothing was written outside the folder it was given
        assertFalse(File(target.parentFile, "evil.jpg").exists())
        assertFalse(File(source, "evil.jpg").exists())
    }

    @Test(expected = IllegalStateException::class)
    fun `an archive without backup json fails loudly`() {
        val target = temp.newFolder("target")
        val out = ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(out).use { zip ->
            zip.putNextEntry(java.util.zip.ZipEntry("artwork/a.jpg"))
            zip.write(byteArrayOf(1))
            zip.closeEntry()
        }

        readBackupArchive(ByteArrayInputStream(out.toByteArray()), target)
    }
}
