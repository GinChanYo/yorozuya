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
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


// A normal .lrc file is a few KB; anything above this is surely not lyrics
private const val MAX_LRC_BYTES = 1_000_000L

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
                // Disk work off the main thread
                val loaded = withContext(Dispatchers.IO) {
                    // "*/*" lets the user pick any file: refuse big ones (an mp3) before reading them as text.
                    // A normal .lrc is a few KB
                    val size = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
                    if (size > MAX_LRC_BYTES) error("File is too large")
                    val stream = context.contentResolver.openInputStream(uri) ?: error("Can't open file")
                    // UTF-8 only: old Shift-JIS/GBK files come out garbled
                    stream.bufferedReader().use { it.readText() }
                }
                replaceText(loaded)
            } catch (e: CancellationException) {
                // Never swallow cancellation, the coroutine must be able to stop
                throw e
            } catch (e: Exception) {
                showMessage("Can't open file: ${e.message}")
            }
        }
    }

    // Shared by both export paths (lyrics folder and "Save as" dialog). Local function: sees track, text
    // and context like a closure; errors are handled by the caller, which also shows the message
    suspend fun writeLrc(uri: Uri) {
        val lrc = buildLrcFile(track.title, track.artist, track.album, text)
        // Writing a file is blocking disk work - move it off the main (UI) thread
        withContext(Dispatchers.IO) {
            val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Can't open file")
            stream.use { it.write(lrc.toByteArray()) }
        }
    }

    // System "Save as" dialog for .lrc; octet-stream so the provider doesn't append .txt.
    val lrcExportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                writeLrc(uri)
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
        val fileName = track.fileName.substringBeforeLast('.') + ".lrc"
        val folder = lyricsFolderUri?.let { DocumentFile.fromTreeUri(context, it) }
        if (folder == null) {
            lrcExportLauncher.launch(fileName)
            return
        }
        scope.launch {
            try {
                // Document provider calls (canWrite/findFile/createFile/name) are queries to another process
                // and can block, so all of them run on IO. "to" builds a Pair (like a C# tuple),
                // destructured into two vals right away
                val (target, folderName) = withContext(Dispatchers.IO) {
                    val file = if (!folder.canWrite()) null
                    else folder.findFile(fileName)
                        ?: folder.createFile("application/octet-stream", fileName)
                    file to folder.name
                }
                if (target == null) {
                    showMessage("Lyrics folder unavailable")
                    lrcExportLauncher.launch(fileName)
                } else {
                    writeLrc(target.uri)
                    showMessage("Saved to $folderName/$fileName")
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(requestClose) {
                Icon(painterResource(R.drawable.ic_close), contentDescription = "Close")
            }
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                SegmentedButton(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
                ) { Text("Plain") }
                SegmentedButton(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
                ) { Text("Synced") }
            }
            IconButton(onClick = requestSave) {
                Icon(painterResource(R.drawable.ic_check), contentDescription = "Apply")
            }
        }
        when (tab) {
            0 -> Column(Modifier.weight(1f)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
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
                    IconButton(onClick = { showSearch = true }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_search),
                            contentDescription = "Search lyrics"
                        )
                    }
                    IconButton(onClick = {
                        // getClipEntry is a suspend function, so it runs in a coroutine started from onClick
                        scope.launch {
                            val pasted = clipboard.getClipEntry()?.clipData?.getItemAt(0)?.text?.toString()
                            if (pasted.isNullOrBlank()) showMessage("Clipboard is empty")
                            else replaceText(pasted)
                        }
                    }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_content_paste),
                            contentDescription = "Paste from clipboard"
                        )
                    }
                    // .lrc has no standard MIME type, so any file is allowed
                    IconButton(onClick = { lrcImportLauncher.launch(arrayOf("*/*")) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder_open),
                            contentDescription = "Open .lrc file"
                        )
                    }
                    IconButton(
                        onClick = { exportLrc() },
                        enabled = text.isNotBlank()
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_save),
                            contentDescription = "Save .lrc file"
                        )
                    }
                    // Clear sits on the far right, away from the other buttons, so it's harder to hit by accident
                    Spacer(Modifier.weight(1f))
                    IconButton(onClick = { replaceText("") }, enabled = text.isNotEmpty()) {
                        Icon(
                            painter = painterResource(R.drawable.ic_clear_all),
                            contentDescription = "Clear"
                        )
                    }
                }
            }

            // Synced tab: lines on top, player controls at the bottom (Plain doesn't need them)
            1 -> Column(Modifier.weight(1f)) {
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
                            onToggleAdjust = { adjustIndex = if (adjustIndex == index) null else index },
                            onSelect = { activeIndex = index },
                            onStamp = {
                                text = editorLinesToText(lines.withTime(index, player.currentPositionNow()))
                                activeIndex = index + 1
                            },
                            onPlay = {
                                line.timeMs?.let { player.seekTo(it) }
                                if (!player.isPlaying) player.togglePlayPause()
                            },
                            onShift = { delta ->
                                val current = line.timeMs ?: return@EditorLineCard
                                val newTime = (current + delta).coerceAtLeast(0L)
                                text = editorLinesToText(lines.withTime(index, newTime))
                            },
                        )
                    }
                }
                EditorPlayerBar(
                    player = player,
                    active = active,
                    onStart = {
                        if (player.playFromStart(track.id)) started = true
                        else showMessage("Track is not in the queue")
                    }
                )
            }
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
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text("Discard changes?") },
            text = { Text("Your edits to the lyrics will be lost.") },
            confirmButton = {
                TextButton(onClick = {
                    showDiscardDialog = false
                    onClose()
                }) {
                    Text("Discard")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text("Keep editing")
                }
            }
        )
    }

    if (showUnstampedDialog) {
        val unstampedCount = lines.count { it.timeMs == null }
        AlertDialog(
            onDismissRequest = { showUnstampedDialog = false },
            title = { Text("Unstamped lines") },
            text = {
                Text(if(unstampedCount == 1) "1 line has" else "$unstampedCount lines have no timestamp and won't be shown in synced lyrics.")
            },
            confirmButton = {
                TextButton(onClick = {
                    showUnstampedDialog = false
                    onSave(text)
                }) {
                    Text("Save anyway")
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    val firstUnstamped = lines.indexOfFirst { it.timeMs == null }
                    showUnstampedDialog = false
                    tab = 1
                    if (firstUnstamped >= 0) {
                        activeIndex = firstUnstamped
                    }
                    adjustIndex = null
                }) {
                    Text("Stamp them")
                }
            }
        )
    }
    // Lists only the differing fields ("Artist: yoasobi → YOASOBI"); Replace saves them as tag corrections
    if (pendingTagChanges.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { pendingTagChanges = emptyList() },
            title = { Text("Use tags from LRCLIB?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    pendingTagChanges.forEach { c ->
                        Text("${c.field.label}: ${c.old ?: "—"} → ${c.new}")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    // New value for a changed field, the current one for the rest (null tag -> "", i.e. no correction)
                    fun valueOf(field: TagField, current: String?) =
                        pendingTagChanges.find { it.field == field }?.new ?: current ?: ""
                    val newTitle = valueOf(TagField.TITLE, track.title)
                    val newArtist = valueOf(TagField.ARTIST, track.artist)
                    val newAlbum = valueOf(TagField.ALBUM, track.album)
                    pendingTagChanges = emptyList()
                    onApplyTags(newTitle, newArtist, newAlbum)
                }) {
                    Text("Replace")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingTagChanges = emptyList() }) {
                    Text("Keep")
                }
            }
        )
    }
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
