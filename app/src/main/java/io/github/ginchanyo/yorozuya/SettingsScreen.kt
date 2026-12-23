package io.github.ginchanyo.yorozuya

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import io.github.ginchanyo.yorozuya.ui.theme.AppearanceSettings
import io.github.ginchanyo.yorozuya.ui.theme.ThemeSettings
import kotlinx.coroutines.launch

// Numbers for the "Library" section, computed in AppScaffold (where the data lives) and passed in as one object
// instead of six separate parameters. data class - like a C# record: equals/hashCode/toString/copy are generated
data class LibraryStats(
    val tracks: Int,
    val filteredTracks: Int,
    val folders: Int,
    val totalDurationMs: Long,
    val playlists: Int,
    val favorites: Int,
)

// Settings: shown over the tab content, not a tab of its own.
// Closed by the back arrow, system back (BackHandler) or tapping any tab in NavigationBar
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onImport: () -> Unit,
    onExport: () -> Unit,
    themeSettings: ThemeSettings,
    stats: LibraryStats,
    lyricsFolderName: String?,
    onPickLyricsFolder: () -> Unit,
    onClearLyricsFolder: () -> Unit,
    onClearLyricsCache: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onBack)
    // Column - header on top, sections below it.
    // verticalScroll - plain Column doesn't scroll; rememberScrollState keeps the scroll offset across recompositions.
    // Not LazyColumn: a few sections don't need lazy loading, and every section would need wrapping in item { }
    Column(modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = "Back")
            }
            Text("Settings", style = MaterialTheme.typography.titleLarge)
        }
        // Trailing lambda: the last parameter (content) is written outside the parentheses
        SettingsSection("Appearance") { AppearanceSettings(themeSettings) }
        SettingsSection("Lyrics") {
            LyricsSettings(
                lyricsFolderName = lyricsFolderName,
                onPickFolder = onPickLyricsFolder,
                onClearFolder = onClearLyricsFolder,
                onClearCache = onClearLyricsCache
            )
        }
        SettingsSection("Backup") { BackupSettings(onImport, onExport) }
        SettingsSection("Library") { LibrarySettings(stats) }
        SettingsSection("About") { AboutSettings() }
    }
}

// One block of the settings screen: colored title + whatever is passed as content (a "slot", like dragHandle).
// ColumnScope.() - receiver lambda: inside the block "this" is the Column's scope,
// so column-only modifiers (weight, align) work there as if written directly inside Column
@Composable
fun SettingsSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
        )
        // Called inside Column, so the receiver (ColumnScope) is provided by it
        content()
    }
}

// Content of the "Backup" section: two clickable rows. They only report the tap -
// the system file dialogs (launchers) and the backup logic live in AppScaffold.
// ListItem - Material row with slots (headline, supporting text, leading icon); gives its own padding/height
@Composable
fun BackupSettings(onImport: () -> Unit, onExport: () -> Unit) {
    ListItem(
        headlineContent = { Text("Import backup") },
        supportingContent = { Text("Restore favorites, playlists, lyrics and tag edits from a file") },
        leadingContent = { Icon(painterResource(R.drawable.ic_backup_restore), contentDescription = null) },
        modifier = Modifier.clickable(onClick = onImport)
    )
    ListItem(
        headlineContent = { Text("Export backup") },
        supportingContent = { Text("Save favorites, playlists, lyrics and tag edits to a file") },
        leadingContent = { Icon(painterResource(R.drawable.ic_backup), contentDescription = null) },
        modifier = Modifier.clickable(onClick = onExport)
    )
}

public const val REPO_URL = "https://github.com/GinChanYo/yorozuya"

// Content of the "About" section: app version and a link to the repository
@Composable
fun AboutSettings() {
    val uriHandler = LocalUriHandler.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()

    ListItem(
        headlineContent = { Text("Version") },
        supportingContent = { Text(BuildConfig.VERSION_NAME) },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_info), contentDescription = null
            )
        },
        modifier = Modifier.clickable {
            scope.launch {
                val clipEntry = ClipData.newPlainText("Version", BuildConfig.VERSION_NAME).toClipEntry()
                // setClipEntry - suspend-function (does not block UI), that's why launch coroutine from ordinary onClick
                clipboard.setClipEntry(clipEntry)
            }
        }
    )

    ListItem(
        headlineContent = { Text("Source code") },
        supportingContent = { Text(REPO_URL) },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_code),
                contentDescription = null
            )
        },
        modifier = Modifier.clickable {
            uriHandler.openUri(REPO_URL)
        }
    )
}

// Content of the "Library" section: one row per number, label on the left, value on the right (trailingContent).
// The folder filter row is a plain "if": when the filter hides nothing, the row isn't composed at all
@Composable
fun LibrarySettings(stats: LibraryStats) {
    ListItem(
        headlineContent = { Text("Tracks") },
        trailingContent = { Text("${stats.tracks}") }
    )

    if (stats.filteredTracks != stats.tracks) {
        ListItem(
            headlineContent = { Text("After folder filter") },
            trailingContent = { Text("${stats.filteredTracks}") }
        )
    }

    ListItem(
        headlineContent = { Text("Folders") },
        trailingContent = { Text("${stats.folders}") }
    )

    ListItem(
        headlineContent = { Text("Total duration") },
        trailingContent = { Text(formatTotalDuration(stats.totalDurationMs)) }
    )

    ListItem(
        headlineContent = { Text("Playlists") },
        trailingContent = { Text("${stats.playlists}") }
    )

    ListItem(
        headlineContent = { Text("Favorites") },
        trailingContent = { Text("${stats.favorites}") }
    )
}

// Content of the "Lyrics" section: the folder for exported .lrc files.
// Tap the row - pick a folder (system picker, launched in AppScaffold); the clear button appears only when one is set.
// IconButton consumes its own tap, so clearing doesn't also trigger the row's clickable
@Composable
fun LyricsSettings(
    lyricsFolderName: String?,
    onPickFolder: () -> Unit,
    onClearFolder: () -> Unit,
    onClearCache: () -> Unit
) {
    ListItem(
        headlineContent = { Text("Lyrics folder") },
        supportingContent = { Text(lyricsFolderName ?: "Not set") },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null
            )
        },
        trailingContent = {
            if (lyricsFolderName != null) {
                IconButton(onClick = onClearFolder) {
                    Icon(
                        painter = painterResource(R.drawable.ic_clear),
                        contentDescription = "Clear lyrics folder"
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onPickFolder)
    )
    // Downloaded lyrics are kept per track; dropping them only costs another download
    ListItem(
        headlineContent = { Text("Clear lyrics cache") },
        supportingContent = { Text("Downloaded lyrics will be fetched again") },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_clear_all),
                contentDescription = null
            )
        },
        modifier = Modifier.clickable(onClick = onClearCache)
    )
}
