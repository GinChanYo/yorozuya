package io.github.ginchanyo.yorozuya

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
    autoBackup: AutoBackupSettings,
    backupFolderName: String?,
    onPickBackupFolder: () -> Unit,
    onClearBackupFolder: () -> Unit,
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
        SettingsSection("Backup") {
            BackupSettings(
                onImport = onImport,
                onExport = onExport,
                autoBackup = autoBackup,
                folderName = backupFolderName,
                onPickFolder = onPickBackupFolder,
                onClearFolder = onClearBackupFolder
            )
        }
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

// Content of the "Backup" section: the folder and schedule of automatic backups, then import/export.
// The rows only report the tap - the system file dialogs (launchers) and the backup logic live in AppScaffold.
// autoBackup is passed as the object, not as value + callback per setting: it is @Stable Compose state,
// so writing to it recomposes this section by itself.
// ListItem - Material row with slots (headline, supporting text, leading icon); gives its own padding/height
@Composable
private fun BackupSettings(
    onImport: () -> Unit,
    onExport: () -> Unit,
    autoBackup: AutoBackupSettings,
    folderName: String?,
    onPickFolder: () -> Unit,
    onClearFolder: () -> Unit
) {
    // Same row as "Lyrics folder": tap to pick, the clear button appears only when one is set.
    // IconButton consumes its own tap, so clearing doesn't also open the picker
    ListItem(
        headlineContent = { Text("Backup folder") },
        supportingContent = { Text(folderName ?: "Not set") },
        leadingContent = {
            Icon(
                painter = painterResource(R.drawable.ic_folder_open),
                contentDescription = null
            )
        },
        trailingContent = {
            if (folderName != null) {
                IconButton(onClick = onClearFolder) {
                    Icon(
                        painter = painterResource(R.drawable.ic_clear),
                        contentDescription = "Clear backup folder"
                    )
                }
            }
        },
        modifier = Modifier.clickable(onClick = onPickFolder)
    )

    Column(
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Auto backup", style = MaterialTheme.typography.titleMedium)
        // One line about the state: a schedule without a folder does nothing, so that comes first
        Text(
            text = when {
                folderName == null -> "Pick a folder first"
                autoBackup.lastBackupAt == 0L -> "No backup yet"
                else -> "Last backup: ${formatBackupTime(autoBackup.lastBackupAt)}"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        // Segmented buttons: one connected row, exactly one selected (same as "Mode" in AppearanceSettings)
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            BackupPeriod.entries.forEachIndexed { index, period ->
                SegmentedButton(
                    selected = autoBackup.period == period,
                    onClick = { autoBackup.updatePeriod(period) },
                    shape = SegmentedButtonDefaults.itemShape(index, BackupPeriod.entries.size)
                ) { Text(period.label) }
            }
        }
        // Hidden while auto backup is off: there is nothing to rotate then
        if (autoBackup.period != BackupPeriod.OFF) {
            Text("Keep backups", style = MaterialTheme.typography.titleMedium)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                KEEP_OPTIONS.forEachIndexed { index, count ->
                    SegmentedButton(
                        selected = autoBackup.keep == count,
                        onClick = { autoBackup.updateKeep(count) },
                        shape = SegmentedButtonDefaults.itemShape(index, KEEP_OPTIONS.size)
                    ) { Text("$count") }
                }
            }
        }
    }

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
private fun AboutSettings() {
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
private fun LibrarySettings(stats: LibraryStats) {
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
private fun LyricsSettings(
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
