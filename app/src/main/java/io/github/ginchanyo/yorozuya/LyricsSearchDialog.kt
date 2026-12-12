package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

// LRCLIB search from the lyrics editor. Searches once on open with the prefilled query, then on the
// search icon or the keyboard's Search key. Knows nothing about the editor: the picked lyrics and the whole result (its tags) go out via onPick
@Composable
fun LyricsSearchDialog(
    initialQuery: String,
    trackDurationMs: Long,
    onPick: (lyrics: String, item: LrcLibResponse) -> Unit,
    onDismiss: () -> Unit
) {
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    // null = no search yet. Plain remember: the list can't go into a Bundle, after recreation it just searches again
    var result by remember { mutableStateOf<LyricsSearchResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    // The running search; a new one cancels it, so a slow old response can't overwrite newer results
    var searchJob by remember { mutableStateOf<Job?>(null) }
    // Tied to the dialog: closing it cancels a search in flight
    val scope = rememberCoroutineScope()

    val runSearch = {
        val q = query.trim()
        if (q.isNotEmpty()) {
            searchJob?.cancel()
            searchJob = scope.launch {
                loading = true
                result = searchLyrics(q)
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) {
        runSearch()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Search lyrics") },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = {
                        IconButton(onClick = { runSearch() }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = "Search"
                            )
                        }
                    },
                    // ImeAction only changes the keyboard's Enter key to a search icon; KeyboardActions handles the press
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() })
                )

                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                } else {
                    // Local copy: smart cast doesn't work on a delegated (by) property
                    when (val r = result) {
                        null -> Unit
                        is LyricsSearchResult.Error -> Text(
                            text = r.message,
                            color = MaterialTheme.colorScheme.error
                        )

                        is LyricsSearchResult.Success -> if (r.items.isEmpty()) {
                            Text("No results")
                        } else {
                            // AlertDialog doesn't scroll its content: without a height cap a long list
                            // pushes the Close button off the screen
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 400.dp)
                            ) {
                                items(r.items, key = { it.id }) { item ->
                                    SearchResultRow(item, trackDurationMs, onPick)
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}

// One search result: title + badge, then "artist · album · duration".
// Dimmed when it has no lyrics (not clickable) or its duration doesn't match the track
@Composable
private fun SearchResultRow(
    item: LrcLibResponse,
    trackDurationMs: Long,
    onPick: (lyrics: String, item: LrcLibResponse) -> Unit
) {
    // LRCLIB sometimes sends "" instead of null: treat blank as missing
    val synced = item.syncedLyrics?.takeIf { it.isNotBlank() }
    val plain = item.plainLyrics?.takeIf { it.isNotBlank() }
    val lyrics = synced ?: plain
    val durationMs = (item.duration * 1000).toLong()
    // Same rule as the automatic fallback (pickBestMatch): further off is likely another version
    // (TV size, live, remaster), so its times won't fit
    val mismatch = abs(item.duration - trackDurationMs / 1000.0) > MATCH_TOLERANCE_SEC
    val badge = when {
        synced != null -> "Synced"
        plain != null -> "Plain"
        item.instrumental -> "Instrumental"
        else -> "No lyrics"
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = lyrics != null) { lyrics?.let { onPick(it, item) } }
            .alpha(if (mismatch || lyrics == null) 0.5f else 1f)
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = item.trackName,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = badge,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            text = listOfNotNull(
                item.artistName.takeIf { it.isNotBlank() },
                item.albumName?.takeIf { it.isNotBlank() },
                formatTime(durationMs)
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
