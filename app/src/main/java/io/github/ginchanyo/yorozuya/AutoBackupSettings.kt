package io.github.ginchanyo.yorozuya

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import androidx.core.net.toUri

// Settings of the automatic backup. Same pattern as LyricsFolderSettings: Compose state with a private
// setter, mirrored into SharedPreferences on every change (the project has no DataStore).
// Only the folder Uri is kept here; the persistable permission for it is taken/released in AppScaffold
private const val AUTO_BACKUP_PREFS = "backup"
private const val KEY_FOLDER = "folder"
private const val KEY_PERIOD = "period"
private const val KEY_KEEP = "keep"
private const val KEY_LAST_BACKUP_AT = "last_backup_at"

// How often an automatic backup is written. A month is 30 days, not a calendar month:
// the check only compares two timestamps, and nobody cares whether February counts as a month here.
// Kotlin enums can carry a constructor and fields, like in Java (unlike C#)
enum class BackupPeriod(val label: String, val days: Int) {
    OFF("Off", 0),
    DAILY("Daily", 1),
    WEEKLY("Weekly", 7),
    MONTHLY("Monthly", 30),
}

// How many archives are kept in the folder; the UI and the validation below read the same list
val KEEP_OPTIONS = listOf(5, 10, 15)

@Stable
class AutoBackupSettings(private val prefs: SharedPreferences) {
    var folder: Uri? by mutableStateOf(prefs.getString(KEY_FOLDER, null)?.toUri())
        private set

    var period: BackupPeriod by mutableStateOf(readPeriod(prefs))
        private set

    // A value stored by an older version may no longer be one of the options (list changed by hand,
    // or a future version), so it is validated on read as well as on write

    var keep: Int by mutableIntStateOf(
        prefs.getInt(KEY_KEEP, KEEP_OPTIONS.first()).takeIf { it in KEEP_OPTIONS }
            ?: KEEP_OPTIONS.first()
    )
        private set

    // 0 = never backed up. Written only after an archive was really saved
    var lastBackupAt: Long by mutableLongStateOf(prefs.getLong(KEY_LAST_BACKUP_AT, 0L))
        private set

    fun updateFolder(uri: Uri?) {
        folder = uri
        prefs.edit {
            if (uri == null) remove(KEY_FOLDER) else putString(KEY_FOLDER, uri.toString())
        }
    }

    fun updatePeriod(value: BackupPeriod) {
        period = value
        prefs.edit { putString(KEY_PERIOD, value.name) }
    }

    fun updateKeep(value: Int) {
        val valid = value.takeIf { it in KEEP_OPTIONS } ?: KEEP_OPTIONS.first()
        keep = valid
        prefs.edit { putInt(KEY_KEEP, valid) }
    }

    fun updateLastBackupAt(timestampMs: Long) {
        lastBackupAt = timestampMs
        prefs.edit { putLong(KEY_LAST_BACKUP_AT, timestampMs) }
    }
}

// Stored by name, so the prefs file stays readable. runCatching: valueOf throws on a name this
// version doesn't know (a constant renamed later), and a missing setting must not crash the app
private fun readPeriod(prefs: SharedPreferences): BackupPeriod {
    val raw = prefs.getString(KEY_PERIOD, null) ?: return BackupPeriod.OFF
    return runCatching { BackupPeriod.valueOf(raw) }.getOrDefault(BackupPeriod.OFF)
}

@Composable
fun rememberAutoBackupSettings(): AutoBackupSettings {
    val context = LocalContext.current
    return remember(context) {
        AutoBackupSettings(context.getSharedPreferences(AUTO_BACKUP_PREFS, Context.MODE_PRIVATE))
    }
}
