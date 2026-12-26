package io.github.ginchanyo.yorozuya

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Automatic backups: when one is due, what the files are called, and which old ones to drop.
// Everything above writeAutoBackup is pure, so it is covered by a plain JVM test.
// "Keep N" counts every Yorozuya backup in the folder, manual exports included (user's choice
// 2026-12-26): the folder holds the limit, not only its automatic part. A manual export saved
// somewhere else is never seen - rotation only ever lists the backup folder
private const val BACKUP_PREFIX = "yorozuya-"
const val AUTO_BACKUP_PREFIX = "yorozuya-auto-"
const val BACKUP_EXTENSION = ".zip"

private const val MS_PER_DAY = 86_400_000L
private val BACKUP_NAME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")
private val BACKUP_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

// Name of an automatic backup
fun backupFileName(now: LocalDateTime): String =
    "$AUTO_BACKUP_PREFIX${now.format(BACKUP_NAME_FORMATTER)}$BACKUP_EXTENSION"

// Name offered by the manual export. With the time in it, exporting twice a day no longer makes
// the system add " (1)", " (2)" to a name that is already taken
fun manualBackupFileName(now: LocalDateTime): String =
    "$BACKUP_PREFIX${now.format(BACKUP_NAME_FORMATTER)}$BACKUP_EXTENSION"

// Any Yorozuya backup: automatic, manual, and the system's " (N)" copies of either.
// Everything else in the folder is foreign and never touched
fun isBackupName(name: String): Boolean =
    name.startsWith(BACKUP_PREFIX) && name.endsWith(BACKUP_EXTENSION)

// One file of the backup folder, as much of it as rotation needs. modifiedAt - DocumentFile.lastModified()
data class BackupEntry(val name: String, val modifiedAt: Long)

// Names of the backups to delete so that only the newest `keep` remain.
// Sorted by modification time, not by name: names stopped being comparable once manual exports
// count too - "yorozuya-2026-12-26 (10).zip" sorts before "(2)", and an old export has no time at all.
// The name only breaks ties (several files with the same timestamp).
// A provider that can't tell the time returns 0, which ranks the file as oldest - fine for the
// external storage provider this folder comes from, which always knows
fun oldBackupsToDelete(files: List<BackupEntry>, keep: Int): List<String> {
    if (keep <= 0) return emptyList()
    return files
        .filter { isBackupName(it.name) }
        // compareBy with two selectors - by the first, then by the second on a tie
        // (like OrderBy(...).ThenBy(...) in C# LINQ)
        .sortedWith(compareBy({ it.modifiedAt }, { it.name }))
        // dropLast - everything except the last `keep` items, i.e. all but the newest ones
        .dropLast(keep)
        .map { it.name }
}

// period.days is Int and MS_PER_DAY is Long, so the product is a Long:
// 30 * 86_400_000 as plain Ints would overflow
fun isBackupDue(lastAt: Long, period: BackupPeriod, now: Long): Boolean {
    if (period == BackupPeriod.OFF) return false
    if (lastAt == 0L) return true
    return now - lastAt >= period.days * MS_PER_DAY
}

// "Last backup" line in Settings. The zone is a parameter so a test can fix it
fun formatBackupTime(timestampMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    Instant.ofEpochMilli(timestampMs).atZone(zone).format(BACKUP_TIME_FORMATTER)

// Writes one archive into the chosen folder. Returns the file name. Rotation is NOT done here,
// see rotateBackups below.
// Takes a ready BackupFile instead of the DAOs: all the SAF work stays here, and the six DAOs
// stay at the call site, which holds them anyway for the manual export.
// Any failure is thrown - AppScaffold reports it and leaves lastBackupAt alone, so the next
// launch tries again
suspend fun writeAutoBackup(
    context: Context,
    folderUri: Uri,
    backup: BackupFile,
    artworkDir: File,
): String = withContext(Dispatchers.IO) {
    val dir = DocumentFile.fromTreeUri(context, folderUri) ?: error("Folder unavailable")
    if (!dir.canWrite()) error("Folder not writable")

    // Single SAF directory listing; avoid repeated findFile calls
    val files = dir.listFiles()
    val name = backupFileName(LocalDateTime.now())
    val target = files.firstOrNull { it.name == name }
        ?: dir.createFile("application/zip", name)
        ?: error("Failed to create backup file")

    // "wt" - truncate, so an overwritten file keeps no tail of the previous archive
    try {
        context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
            writeBackupArchive(out, backup, artworkDir)
        } ?: error("Failed to open backup output stream")
    } catch (e: Exception) {
        // A half-written archive is worse than none: it would survive the rotation and import as garbage
        target.delete()
        throw e
    }

    name
}

// Deletes the oldest backups until only `keep` of them are left in the folder.
// Deliberately separate from writing: "keep N" has to hold at all times, not only in the moment a new
// archive happens to be written. Files that arrived another way - copied in by hand, or left over after
// the number was lowered - are trimmed as well, and that is exactly what writing alone never did.
// Runs after a successful write too (AppScaffold keys the effect on lastBackupAt), so the fresh archive
// is already in the listing and deleting never leaves fewer backups than promised
suspend fun rotateBackups(context: Context, folderUri: Uri, keep: Int) {
    withContext(Dispatchers.IO) {
        val dir = DocumentFile.fromTreeUri(context, folderUri) ?: return@withContext
        val byName = dir.listFiles().mapNotNull { file -> file.name?.let { it to file } }.toMap()
        // lastModified() asks the provider once per file; a backup folder holds a handful, so it is cheap
        val entries = byName.map { (name, file) -> BackupEntry(name, file.lastModified()) }
        for (staleName in oldBackupsToDelete(entries, keep)) {
            byName[staleName]?.delete()
        }
    }
}
