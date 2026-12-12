package io.github.ginchanyo.yorozuya

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri

// Folder for exported .lrc files, picked once with OpenDocumentTree. Same pattern as ThemeSettings:
// Compose state with a private setter + SharedPreferences written on every change.
// Only the Uri is stored here; the persistable permission for it is taken/released in AppScaffold
@Stable
class LyricsFolderSettings(private val prefs: SharedPreferences) {
    // Tree Uri (content://...tree/...), not a file path; null = no folder chosen.
    // toUri() - core-ktx extension, String -> Uri
    var uri: Uri? by mutableStateOf(prefs.getString("uri", null)?.toUri())
        private set

    fun update(value: Uri?) {
        uri = value
        if (value == null) {
            prefs.edit().remove("uri").apply()
        } else {
            prefs.edit().putString("uri", value.toString()).apply()
        }
    }
}

@Composable
fun rememberLyricsFolderSettings(): LyricsFolderSettings {
    val context = LocalContext.current
    return remember {
        LyricsFolderSettings(context.getSharedPreferences("lyrics", Context.MODE_PRIVATE))
    }
}
