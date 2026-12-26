package io.github.ginchanyo.yorozuya

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// The lyrics editor: Plain tab (free text, search, paste, open/save .lrc) and Synced tab (stamping lines while
// the track plays). Edits stay local until ✓; the file work is in LrcFiles.kt, the text rules in LyricsEditorModel.kt
@Composable
fun LyricsEditorScreen(
    track: Track,
    initialText: String,
    player: PlayerState,
    showMessage: (String) -> Unit,
    lyricsFolderUri: Uri?,
    onSave: (String) -> Unit,
    onApplyTags: (title: String, artist: String, album: String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier
) {
    // rememberSaveable differs from "remember" because it survives screen rotation and recreation in Activity
    var text by rememberSaveable { mutableStateOf(initialText) }
    val lines = remember(text) { textToEditorLines(text) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Tags of a picked search result that differ from the track's; empty = "Use tags from LRCLIB?" closed.
    // Plain remember: a list of data classes doesn't fit in a Bundle, after recreation the offer is just gone
    var pendingTagChanges by remember { mutableStateOf<List<TagChange>>(emptyList()) }
    // Editing session: started from the editor's own play button. Stamping and seeking work only while
    // the edited track is the one playing (the notification's "next" can still switch tracks)
    var started by rememberSaveable { mutableStateOf(false) }
    val active = started && player.currentTrackId == track.id
    var showSearch by rememberSaveable { mutableStateOf(false) }
    // The next awaited line
    var activeIndex by rememberSaveable { mutableIntStateOf(0) }
    var adjustIndex: Int? by rememberSaveable { mutableStateOf(null) }
    var showDiscardDialog by rememberSaveable { mutableStateOf(false) }
    var showUnstampedDialog by rememberSaveable { mutableStateOf(false) }
    // Search, paste, open file and clear all swap the whole text: old line indexes would point at other lines
    val replaceText: (String) -> Unit = { new ->
        text = new
        activeIndex = 0
        adjustIndex = null
    }
    // ✕ and back ask before dropping edits; unchanged text closes right away
    val requestClose: () -> Unit = {
        if (text != initialText) {
            showDiscardDialog = true
        } else {
            onClose()
        }
    }
    // ✓ warns when synced lyrics still have unstamped lines: Now drops lines without a timestamp
    val requestSave: () -> Unit = {
        val unstamped = lines.count { it.timeMs == null }
        if (lines.any { it.timeMs != null } && unstamped > 0) {
            showUnstampedDialog = true
        } else {
            onSave(text)
        }
    }

    BackHandler(onBack = requestClose)

    val clipboard = LocalClipboard.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // System file picker for .lrc files; lives here because only the editor uses it.
    // The lambda gets the chosen file's Uri, or null if the picker was cancelled
    val lrcImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                replaceText(readLrcFile(context, uri))
            } catch (e: CancellationException) {
                // Never swallow cancellation, the coroutine must be able to stop
                throw e
            } catch (e: Exception) {
                showMessage("Can't open file: ${e.message}")
            }
        }
    }

    // The file contents of an export, built from the text as it is at the moment of saving
    fun lrcContents() = buildLrcFile(track.title, track.artist, track.album, text)

    // System "Save as" dialog for .lrc; octet-stream so the provider doesn't append .txt
    val lrcExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                writeLrcFile(context, uri, lrcContents())
                showMessage("Lyrics exported")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Export failed: ${e.message}")
            }
        }
    }

    // Export button: with a lyrics folder set, writes song.lrc there directly (overwriting an older export);
    // no folder or no access to it -> the "Save as" dialog above
    fun exportLrc() {
        val fileName = lrcFileName(track.fileName)
        if (lyricsFolderUri == null) {
            lrcExportLauncher.launch(fileName)
            return
        }
        scope.launch {
            try {
                val target = lyricsFolderTarget(context, lyricsFolderUri, fileName)
                if (target == null) {
                    showMessage("Lyrics folder unavailable")
                    lrcExportLauncher.launch(fileName)
                } else {
                    writeLrcFile(context, target.uri, lrcContents())
                    showMessage("Saved to ${target.folderName}/$fileName")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Export failed: ${e.message}")
            }
        }
    }

    // Kept outside the tab "when": inside the Synced branch it would leave composition on switching
    // to Plain and the scroll position would reset. LaunchedEffect(activeIndex) below also uses it
    val listState = rememberLazyListState()
    // Key Unit - runs once when the editor appears, onDispose when it leaves
    DisposableEffect(Unit) {
        player.fastPolling = true
        onDispose { player.fastPolling = false }
    }
    // Derived from state, not set in onClick: while a session runs the track pauses at its end instead of
    // moving to the next one. Restarts on "started" change and after recreation (rotation), resets on close
    DisposableEffect(started) {
        if (started) player.setPauseAtEnd(true)
        onDispose { player.setPauseAtEnd(false) }
    }

    LaunchedEffect(activeIndex) {
        listState.animateScrollToItem((activeIndex - 1).coerceAtLeast(0))
    }

    Column(
        modifier
            .fillMaxSize()
            .imePadding()
    ) {
        EditorTopBar(tab = tab, onTabChange = { tab = it }, onClose = requestClose, onSave = requestSave)
        when (tab) {
            0 -> PlainTab(
                text = text,
                onTextChange = { text = it },
                onSearch = { showSearch = true },
                onPaste = {
                    // getClipEntry is a suspend function, so it runs in a coroutine started from onClick
                    scope.launch {
                        val pasted = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()
                        if (pasted.isNullOrBlank()) showMessage("Clipboard is empty")
                        else replaceText(pasted)
                    }
                },
                // .lrc has no standard MIME type, so any file is allowed
                onOpen = { lrcImportLauncher.launch(arrayOf("*/*")) },
                onExport = { exportLrc() },
                onClear = { replaceText("") },
                modifier = Modifier.weight(1f)
            )

            1 -> SyncedTab(
                lines = lines,
                listState = listState,
                activeIndex = activeIndex,
                adjustIndex = adjustIndex,
                active = active,
                player = player,
                onSelect = { index -> activeIndex = index },
                onToggleAdjust = { index -> adjustIndex = if (adjustIndex == index) null else index },
                onStamp = { index ->
                    text = editorLinesToText(lines.withTime(index, player.currentPositionNow()))
                    activeIndex = index + 1
                },
                onShift = { index, delta ->
                    lines[index].timeMs?.let { current ->
                        val newTime = (current + delta).coerceAtLeast(0L)
                        text = editorLinesToText(lines.withTime(index, newTime))
                    }
                },
                onStart = {
                    if (player.playFromStart(track.id)) started = true
                    else showMessage("Track is not in the queue")
                },
                modifier = Modifier.weight(1f)
            )
        }
    }

    if (showSearch) {
        LyricsSearchDialog(
            initialQuery = listOfNotNull(track.title, track.artist).joinToString(" "),
            trackDurationMs = track.duration,
            onPick = { picked, item ->
                replaceText(picked)
                showSearch = false
                // Offer the result's tags only when they differ; tags are never replaced silently
                pendingTagChanges = tagChanges(track.title, track.artist, track.album, item)
            },
            onDismiss = { showSearch = false }
        )
    }

    if (showDiscardDialog) {
        DiscardChangesDialog(
            onDiscard = {
                showDiscardDialog = false
                onClose()
            },
            onDismiss = { showDiscardDialog = false }
        )
    }

    if (showUnstampedDialog) {
        UnstampedLinesDialog(
            count = lines.count { it.timeMs == null },
            onSaveAnyway = {
                showUnstampedDialog = false
                onSave(text)
            },
            onStampThem = {
                val firstUnstamped = lines.indexOfFirst { it.timeMs == null }
                showUnstampedDialog = false
                tab = 1
                if (firstUnstamped >= 0) {
                    activeIndex = firstUnstamped
                }
                adjustIndex = null
            },
            onDismiss = { showUnstampedDialog = false }
        )
    }

    if (pendingTagChanges.isNotEmpty()) {
        UseLrcLibTagsDialog(
            changes = pendingTagChanges,
            onReplace = {
                val changes = pendingTagChanges
                pendingTagChanges = emptyList()
                onApplyTags(
                    changes.valueFor(TagField.TITLE, track.title),
                    changes.valueFor(TagField.ARTIST, track.artist),
                    changes.valueFor(TagField.ALBUM, track.album),
                )
            },
            onDismiss = { pendingTagChanges = emptyList() }
        )
    }
}

// ✕ | Plain / Synced | ✓
@Composable
private fun EditorTopBar(tab: Int, onTabChange: (Int) -> Unit, onClose: () -> Unit, onSave: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClose) {
            Icon(painterResource(R.drawable.ic_close), contentDescription = "Close")
        }
        SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
            SegmentedButton(
                selected = tab == 0,
                onClick = { onTabChange(0) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) { Text("Plain") }
            SegmentedButton(
                selected = tab == 1,
                onClick = { onTabChange(1) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) { Text("Synced") }
        }
        IconButton(onClick = onSave) {
            Icon(painterResource(R.drawable.ic_check), contentDescription = "Apply")
        }
    }
}

// Plain tab: the whole text in one field, tools below it
@Composable
private fun PlainTab(
    text: String,
    onTextChange: (String) -> Unit,
    onSearch: () -> Unit,
    onPaste: () -> Unit,
    onOpen: () -> Unit,
    onExport: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        OutlinedTextField(
            value = text,
            onValueChange = onTextChange,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(8.dp)
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onSearch) {
                Icon(painter = painterResource(R.drawable.ic_search), contentDescription = "Search lyrics")
            }
            IconButton(onClick = onPaste) {
                Icon(painter = painterResource(R.drawable.ic_content_paste), contentDescription = "Paste from clipboard")
            }
            IconButton(onClick = onOpen) {
                Icon(painter = painterResource(R.drawable.ic_folder_open), contentDescription = "Open .lrc file")
            }
            IconButton(onClick = onExport, enabled = text.isNotBlank()) {
                Icon(painter = painterResource(R.drawable.ic_save), contentDescription = "Save .lrc file")
            }
            // Clear sits on the far right, away from the other buttons, so it's harder to hit by accident
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onClear, enabled = text.isNotEmpty()) {
                Icon(painter = painterResource(R.drawable.ic_clear_all), contentDescription = "Clear")
            }
        }
    }
}

// Synced tab: lines on top, player controls at the bottom (Plain doesn't need them).
// Every change to the text goes up with the line's index; playing from a line needs only the player
@Composable
private fun SyncedTab(
    lines: List<EditorLine>,
    listState: LazyListState,
    activeIndex: Int,
    adjustIndex: Int?,
    active: Boolean,
    player: PlayerState,
    onSelect: (Int) -> Unit,
    onToggleAdjust: (Int) -> Unit,
    onStamp: (Int) -> Unit,
    onShift: (index: Int, deltaMs: Long) -> Unit,
    onStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            itemsIndexed(lines) { index, line ->
                EditorLineCard(
                    line = line,
                    isTarget = index == activeIndex,
                    active = active,
                    expanded = index == adjustIndex,
                    onToggleAdjust = { onToggleAdjust(index) },
                    onSelect = { onSelect(index) },
                    onStamp = { onStamp(index) },
                    onPlay = {
                        line.timeMs?.let { player.seekTo(it) }
                        if (!player.isPlaying) player.togglePlayPause()
                    },
                    onShift = { delta -> onShift(index, delta) },
                )
            }
        }
        EditorPlayerBar(player = player, active = active, onStart = onStart)
    }
}

@Composable
private fun DiscardChangesDialog(onDiscard: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Discard changes?") },
        text = { Text("Your edits to the lyrics will be lost.") },
        confirmButton = { TextButton(onClick = onDiscard) { Text("Discard") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep editing") } }
    )
}

// "Stamp them" jumps to the first unstamped line in the Synced tab; "Save anyway" keeps them as plain lines
// that Now won't show
@Composable
private fun UnstampedLinesDialog(
    count: Int,
    onSaveAnyway: () -> Unit,
    onStampThem: () -> Unit,
    onDismiss: () -> Unit
) {
    val subject = if (count == 1) "1 line has" else "$count lines have"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Unstamped lines") },
        text = { Text("$subject no timestamp and won't be shown in synced lyrics.") },
        confirmButton = { TextButton(onClick = onSaveAnyway) { Text("Save anyway") } },
        dismissButton = { TextButton(onClick = onStampThem) { Text("Stamp them") } }
    )
}

// Lists only the differing fields ("Artist: yoasobi → YOASOBI"); Replace saves them as tag corrections
@Composable
private fun UseLrcLibTagsDialog(changes: List<TagChange>, onReplace: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Use tags from LRCLIB?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                changes.forEach { c ->
                    Text("${c.field.label}: ${c.old ?: "—"} → ${c.new}")
                }
            }
        },
        confirmButton = { TextButton(onClick = onReplace) { Text("Replace") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Keep") } }
    )
}

// One line of the Synced tab: stopwatch + time | text | play from this line.
// isTarget - the line awaiting the next stamp (highlighted border); tap on the card makes it the target
@Composable
private fun EditorLineCard(
    line: EditorLine,
    isTarget: Boolean,
    active: Boolean,
    onSelect: () -> Unit,
    onStamp: () -> Unit,
    expanded: Boolean,
    onToggleAdjust: () -> Unit,
    onShift: (Long) -> Unit,
    onPlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect),
        border = if (isTarget) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
        else CardDefaults.outlinedCardBorder()
    ) {
        Column {
            // Everything inside these braces is the card's content
            Row(
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clickable(enabled = line.timeMs != null, onClick = onToggleAdjust)
                ) {
                    IconButton(onClick = onStamp, enabled = active) {
                        Icon(painterResource(R.drawable.ic_timer), contentDescription = "Stamp current time")
                    }
                    Text(
                        text = line.timeMs?.let { formatLrcTime(it) } ?: "--:--.--",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                VerticalDivider(Modifier
                    .height(40.dp)
                    .padding(horizontal = 8.dp))
                Text(
                    text = line.text.ifEmpty { "♪" },
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onPlay, enabled = active && line.timeMs != null) {
                    Icon(painterResource(R.drawable.ic_play), contentDescription = "Play from this line")
                }
            }
            if (expanded) {
                Row(
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { onShift(-100) }) {
                        Icon(painterResource(R.drawable.ic_remove), contentDescription = "Shift -100 ms")
                    }
                    IconButton(onClick = { onShift(100) }) {
                        Icon(painterResource(R.drawable.ic_add), contentDescription = "Shift +100 ms")
                    }
                }
            }
        }
    }
}

// Bottom controls of the Synced tab. Until a session is active only play works (it starts the edited track);
// seek bar and -/+5 s appear/enable once the edited track is playing
@Composable
private fun EditorPlayerBar(
    player: PlayerState,
    active: Boolean,
    onStart: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        if (active) PlayerSeekBar(player = player)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = { player.seekTo((player.position - 5_000).coerceAtLeast(0)) },
                enabled = active
            ) {
                Icon(painterResource(R.drawable.ic_fast_rewind), contentDescription = "Back 5 seconds")
            }
            IconButton(
                onClick = {
                    if (!active) onStart()
                    else {
                        // Paused at the end by pauseAtEndOfMediaItems: play() alone would move to the next track
                        val atEnd = player.duration > 0 && player.duration - player.position <= 500
                        if (!player.isPlaying && atEnd) player.seekTo(0)
                        player.togglePlayPause()
                    }
                }
            ) {
                Icon(
                    painterResource(if (active && player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                    contentDescription = if (active && player.isPlaying) "Pause" else "Play"
                )
            }
            IconButton(
                onClick = { player.seekTo(player.position + 5_000) },
                enabled = active
            ) {
                Icon(painterResource(R.drawable.ic_fast_forward), contentDescription = "Forward 5 seconds")
            }
        }
    }
}
