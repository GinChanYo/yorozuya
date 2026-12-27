package io.github.ginchanyo.yorozuya

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile

// "or" - bitwise OR on Int (Kotlin has no | operator), combines both flags
private const val FOLDER_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

// A folder the app keeps access to across restarts (the .lrc folder, the backup folder): what Settings shows
// and the two things it can do. name - display name; null = not set, "Folder unavailable" when one is set
// but can't be read (deleted, access revoked in system settings) - still clearable
class PersistedFolder(val name: String?, val pick: () -> Unit, val clear: () -> Unit)

// The system folder picker plus the permission bookkeeping, written once for both folders.
// The picker grants access only until the app process dies; takePersistableUriPermission keeps it across
// restarts - the system stores the grant, the caller stores the Uri.
// current / onChange - the stored Uri and how to store a new one (LyricsFolderSettings, AutoBackupSettings).
// rememberLauncherForActivityResult always calls the newest lambda it was given, so the callback below
// sees the current Uri even though the launcher itself is created once
@Composable
fun rememberPersistedFolder(current: Uri?, onChange: (Uri?) -> Unit): PersistedFolder {
    val context = LocalContext.current

    // Releasing a grant we no longer hold (folder deleted, access revoked) throws SecurityException;
    // nothing to release then, so the error is ignored. Only SecurityException: anything else is a real bug.
    // "_" - the exception object isn't used; try is an expression, here it yields Unit like the lambda
    val release: (Uri) -> Unit = { folder ->
        try {
            context.contentResolver.releasePersistableUriPermission(folder, FOLDER_FLAGS)
        } catch (_: SecurityException) {
        }
    }

    // OpenDocumentTree - system folder picker; returns a tree Uri, or null if cancelled.
    // Old grant released first: an app can hold only a limited number of persisted grants
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        current?.let(release)
        context.contentResolver.takePersistableUriPermission(uri, FOLDER_FLAGS)
        onChange(uri)
    }

    // Recomputed only when the Uri changes (key of remember)
    val name = remember(current) {
        current?.let { DocumentFile.fromTreeUri(context, it)?.name ?: "Folder unavailable" }
    }

    return PersistedFolder(
        name = name,
        // null - no initial location, the picker opens wherever it wants
        pick = { launcher.launch(null) },
        clear = {
            current?.let(release)
            onChange(null)
        },
    )
}
