package io.github.ginchanyo.yorozuya

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

// The backup file itself: a zip holding backup.json plus the custom cover images under artwork/.
// Zip rather than base64 inside the JSON - images are copied stream to stream, so memory stays flat
// however many covers there are, while one big base64 string would be held whole.
// Only java.io here, no Android: Backup.kt stays pure and both can be tested in a plain JVM test

// First four bytes of every zip ("PK\u0003\u0004"). A backup from an older version is bare JSON
// and starts with '{', which is how an import tells the two formats apart
private val ZIP_MAGIC = byteArrayOf(0x50, 0x4B, 0x03, 0x04)

// backup - what backup.json contained. extracted - names of the images this read actually wrote into
// the artwork folder; a name that was already there is left out, that file was not ours to clean up
data class ArchiveContent(
    val backup: BackupFile,
    val extracted: List<String>,
)

// Writes the whole backup into output. Blocking IO - call it on Dispatchers.IO
fun writeBackupArchive(
    output: OutputStream,
    backup: BackupFile,
    artworkDir: File,
) {
    // ZipOutputStream closes the underlying stream on use{}, so callers pass a fresh OutputStream
    ZipOutputStream(output).use { zip ->
        zip.putNextEntry(ZipEntry("backup.json"))
        zip.write(backupJson.encodeToString(backup).toByteArray())
        zip.closeEntry()

        // Deduplicate by file name so shared album covers are written to the archive once
        val artworkFiles = backup.artwork.map { it.file }.distinct()
        for (name in artworkFiles) {
            val file = File(artworkDir, name)
            if (!file.isFile) continue
            zip.putNextEntry(ZipEntry("artwork/$name"))
            file.inputStream().use { input -> input.copyTo(zip) }
            zip.closeEntry()
        }
    }
}

// Reads a backup from input: a zip, or a bare .json exported by an older version.
// Cover images are unpacked into artworkDir right here; linking them to tracks is restoreBackup's job.
// Blocking IO - call it on Dispatchers.IO. The caller owns input and closes it
fun readBackupArchive(
    input: InputStream,
    artworkDir: File,
): ArchiveContent {
    // mark/reset - peek at the first bytes and give them back, so the parser below sees the whole stream
    val buffered = BufferedInputStream(input)
    buffered.mark(4)
    val header = ByteArray(4)
    val read = buffered.read(header)
    buffered.reset()

    val isZip = read == 4 && header.contentEquals(ZIP_MAGIC)

    if (!isZip) {
        val text = buffered.bufferedReader().readText()
        val backup = backupJson.decodeFromString<BackupFile>(text)
        return ArchiveContent(backup = backup, extracted = emptyList())
    }

    artworkDir.mkdirs()

    var backup: BackupFile? = null
    val extracted = mutableListOf<String>()

    // Not wrapped in use{}: closing a ZipInputStream closes the stream underneath it, which the caller owns.
    // Entries arrive in the order they were written, read until nextEntry returns null
    val zip = ZipInputStream(buffered)
    var entry = zip.nextEntry
    while (entry != null) {
        val name = entry.name
        when {
            !entry.isDirectory && name == "backup.json" -> {
                val jsonText = zip.readBytes().toString(Charsets.UTF_8)
                backup = backupJson.decodeFromString<BackupFile>(jsonText)
            }
            !entry.isDirectory && name.startsWith("artwork/") -> {
                // Entry names come from the file, so they are foreign data: keep the last path segment only
                // and refuse "..", or a crafted archive could write anywhere in the app's storage (Zip Slip)
                val fileName = name.substringAfterLast('/')
                if (fileName.isNotEmpty() && !fileName.contains("..")) {
                    val outFile = File(artworkDir, fileName)
                    // Names are random UUIDs, so the same name means the same bytes: keeping the local file
                    // makes importing the same backup twice a no-op
                    if (!outFile.exists()) {
                        outFile.outputStream().use { out -> zip.copyTo(out) }
                        extracted += fileName
                    }
                }
            }
        }
        zip.closeEntry()
        entry = zip.nextEntry
    }

    return ArchiveContent(
        backup = backup ?: error("No backup.json in archive"),
        extracted = extracted,
    )
}
