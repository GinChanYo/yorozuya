package io.github.ginchanyo.yorozuya

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Reading and writing .lrc files for the lyrics editor: a picked file to open, the "Save as" target and the
// lyrics folder. Blocking disk and document-provider work, all of it on Dispatchers.IO.
// Failures are thrown; the editor turns them into a message

// A normal .lrc file is a few KB; anything above this is surely not lyrics
private const val MAX_LRC_BYTES = 1_000_000L

// The export's file name: the audio file's own name with .lrc ("01 Song.flac" -> "01 Song.lrc")
fun lrcFileName(audioFileName: String): String = audioFileName.substringBeforeLast('.') + ".lrc"

// The text of a picked .lrc file. The picker allows any file (.lrc has no standard MIME type), so big ones
// (an mp3) are refused before being read as text. UTF-8 only: old Shift-JIS/GBK files come out garbled
suspend fun readLrcFile(context: Context, uri: Uri): String = withContext(Dispatchers.IO) {
    val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    if (size > MAX_LRC_BYTES) error("File is too large")
    val stream = context.contentResolver.openInputStream(uri) ?: error("Can't open file")
    stream.bufferedReader().use { it.readText() }
}

// Writes finished .lrc text (buildLrcFile) into a file. "wt" truncates, so an older, longer export leaves no tail
suspend fun writeLrcFile(context: Context, uri: Uri, lrc: String) {
    withContext(Dispatchers.IO) {
        val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Can't open file")
        stream.use { it.write(lrc.toByteArray()) }
    }
}

// Where an export lands inside the lyrics folder, plus the folder's name for the "Saved to" message
data class LrcFolderTarget(val uri: Uri, val folderName: String?)

// song.lrc in the lyrics folder - the existing file (an older export is overwritten) or a new one.
// null when the folder can't be written to (deleted, access revoked): the editor falls back to "Save as".
// Document provider calls are queries to another process and can block, hence IO for all of them
suspend fun lyricsFolderTarget(context: Context, folderUri: Uri, fileName: String): LrcFolderTarget? =
    withContext(Dispatchers.IO) {
        val folder = DocumentFile.fromTreeUri(context, folderUri) ?: return@withContext null
        if (!folder.canWrite()) return@withContext null
        val file = folder.findFile(fileName)
            ?: folder.createFile("application/octet-stream", fileName)
            ?: return@withContext null
        LrcFolderTarget(file.uri, folder.name)
    }
