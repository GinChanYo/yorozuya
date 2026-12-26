package io.github.ginchanyo.yorozuya

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// What the backup buttons and the automatic backup actually do: which tables go in, where the images live,
// what the user is told. Backup.kt, BackupArchive.kt and AutoBackup.kt hold the format and the rules;
// this file only wires them to the database and to the files the user picked, so AppScaffold keeps
// just the launchers and the snackbar.
// Runs on the caller's dispatcher (the UI scope): restoreBackup touches LyricsCache, a main-thread map.
// Room switches to IO by itself, and the file work below is wrapped in withContext(Dispatchers.IO)

// Everything a backup carries, read from the database. tracksById - the library with the file's own tags
// (rawTracksById): refs are matched by tags on another device, where the corrections don't exist yet
private suspend fun collectBackup(
    context: Context,
    db: YorozuyaDatabase,
    tracksById: Map<Long, Track>,
): BackupFile = buildBackup(
    db.favoriteDao(), db.playlistDao(), db.userLyricsDao(), db.lyricsOffsetDao(),
    db.trackOverrideDao(), db.customArtworkDao(), db.hiddenArtworkDao(), ArtworkStorage.dir(context), tracksById
)

// "Export backup": writes the archive into the file the user picked. Returns the line for the snackbar.
// try as an expression - its value is the last expression of whichever block ran (try or catch),
// so the function returns either the success or the failure text
suspend fun exportBackup(
    context: Context,
    db: YorozuyaDatabase,
    uri: Uri,
    tracksById: Map<Long, Track>,
    autoBackup: AutoBackupSettings,
): String = try {
    val backup = collectBackup(context, db, tracksById)
    // Writing the archive is blocking disk work - off the main (UI) thread
    withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Can't open file")
        stream.use { writeBackupArchive(it, backup, ArtworkStorage.dir(context)) }
    }
    // The export may have landed in the backup folder; the new file is the newest, so it stays.
    // Saved anywhere else, this finds nothing to do
    trimBackupFolder(context, autoBackup)
    "Backup saved"
} catch (e: CancellationException) {
    // A cancelled coroutine must stay cancelled, not turn into "Backup failed"
    throw e
} catch (e: Exception) {
    "Backup failed: ${e.message}"
}

// "Import backup": reads an archive (or a bare .json from an older version), merges it into the database
// and drops the images nobody ended up using. library - the file's own tags (rawTracks), same reason
// as in collectBackup. Returns the line for the snackbar
suspend fun importBackup(
    context: Context,
    db: YorozuyaDatabase,
    uri: Uri,
    library: List<Track>,
): String = try {
    val artworkDir = ArtworkStorage.dir(context)
    // Reading the file and unpacking the covers is blocking disk work - off the main (UI) thread.
    // readBackupArchive tells a zip from an old bare .json by its first bytes
    val content = withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openInputStream(uri) ?: error("Can't open file")
        stream.use { readBackupArchive(it, artworkDir) }
    }
    val result = restoreBackup(
        content.backup,
        db.favoriteDao(),
        db.playlistDao(),
        db.userLyricsDao(),
        db.lyricsOffsetDao(),
        db.trackOverrideDao(),
        db.customArtworkDao(),
        db.hiddenArtworkDao(),
        artworkDir,
        library
    )
    // Images unpacked for tracks this device doesn't have, or for tracks that already had a cover,
    // are referenced by no row - deleteIfUnused removes exactly those and keeps the rest
    for (name in content.extracted) {
        ArtworkStorage.deleteIfUnused(context, db.customArtworkDao(), name)
    }
    result.summary()
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    "Import failed: ${e.message}"
}

// The automatic backup, if one is due. Returns a message only on failure: nobody asked for this backup,
// so success stays silent - but a silently broken one (a released folder grant) is worse than noise.
// lastBackupAt is set only after a real write, so a failure is retried on the next launch.
// The caller must wait for the library: an early run would map no ids and write an empty backup
suspend fun runAutoBackupIfDue(
    context: Context,
    db: YorozuyaDatabase,
    settings: AutoBackupSettings,
    tracksById: Map<Long, Track>,
): String? {
    val folderUri = settings.folder ?: return null
    if (!isBackupDue(settings.lastBackupAt, settings.period, System.currentTimeMillis())) return null
    return try {
        val backup = collectBackup(context, db, tracksById)
        // A fresh install would otherwise collect identical empty archives
        if (backup.isEmpty()) return null
        writeAutoBackup(
            context = context,
            folderUri = folderUri,
            backup = backup,
            artworkDir = ArtworkStorage.dir(context),
        )
        settings.updateLastBackupAt(System.currentTimeMillis())
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        "Auto backup failed: ${e.message}"
    }
}

// "Keep backups" is a property of the folder, not a step of writing an archive: whatever puts a backup
// there - the automatic backup, a manual export, a copy by hand - is followed by this trim.
// Reads the settings when called, so it always sees the current folder and number
suspend fun trimBackupFolder(context: Context, settings: AutoBackupSettings) {
    val folderUri = settings.folder ?: return
    // Auto backup off - we don't touch that folder at all (the "Keep backups" row is hidden then too)
    if (settings.period == BackupPeriod.OFF) return
    try {
        rotateBackups(context, folderUri, settings.keep)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        // Silent: a folder we can't reach is already reported by the automatic backup,
        // and a failed cleanup costs nothing but disk space. "_" - the exception itself isn't needed
    }
}
