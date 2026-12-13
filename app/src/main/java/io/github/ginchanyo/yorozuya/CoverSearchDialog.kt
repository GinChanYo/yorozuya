package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// "Find cover" over Edit tags & cover: MusicBrainz release-group search, a grid of Cover Art Archive thumbnails,
// a tap picks one (onPick). Same scheme as LyricsSearchDialog: auto-search on open, IME Search, previous search cancelled.
// Album + artist fields instead of one query string: nobody should need to know Lucene syntax
@Composable
fun CoverSearchDialog(
    initialAlbum: String,
    initialArtist: String,
    onPick: (CoverCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    var album by remember { mutableStateOf(initialAlbum) }
    var artist by remember { mutableStateOf(initialArtist) }
    // null = not searched yet
    var result by remember { mutableStateOf<CoverSearchResult?>(null) }
    var loading by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    var searchJob by remember { mutableStateOf<Job?>(null) }

    // Local function: sees the state above. A new search cancels the previous one, so a slow old answer
    // can't overwrite a newer one. Searches only on a button / IME press: MusicBrainz allows 1 request per second
    fun triggerSearch() {
        val cleanAlbum = album.trim()
        if (cleanAlbum.isEmpty()) return
        searchJob?.cancel()
        searchJob = scope.launch {
            loading = true
            result = searchCovers(buildReleaseGroupQuery(cleanAlbum, artist.trim().ifEmpty { null }))
            loading = false
        }
    }

    // Unit key - runs once, when the dialog appears
    LaunchedEffect(Unit) {
        if (initialAlbum.isNotBlank()) {
            triggerSearch()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Search cover") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = album,
                    onValueChange = { album = it },
                    singleLine = true,
                    label = { Text("Album") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = artist,
                    onValueChange = { artist = it },
                    singleLine = true,
                    label = { Text("Artist") },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { triggerSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )

                // when (val r = result) - fixes the value, so "is" smart-casts it (result is a delegated var,
                // the compiler can't smart-cast it directly). C# "switch (result) { case Error e: ... }"
                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else when (val r = result) {
                    is CoverSearchResult.Error -> {
                        Text(
                            text = r.message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    is CoverSearchResult.Success -> {
                        val candidates = r.items
                        if (candidates.isEmpty()) {
                            Text(
                                text = "Nothing found",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        } else {
                            // LazyColumn in 3 columns. heightIn is required: a lazy list inside a dialog
                            // needs a bounded height, otherwise Compose fails on infinite constraints
                            LazyVerticalGrid(
                                columns = GridCells.Fixed(3),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 400.dp),
                            ) {
                                items(candidates, key = { it.mbid }) { candidate ->
                                    CoverCandidateCell(
                                        candidate = candidate,
                                        onClick = { onPick(candidate) },
                                    )
                                }
                            }
                        }
                    }
                    null -> {}
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { triggerSearch() }) {
                Text("Search")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

// One grid cell: square thumbnail (front-250) over "♪", title, then "artist · year · type".
// Many release groups have no image in Cover Art Archive (404 -> "♪"), so a cell is clickable only once
// its image has loaded: a picked cover is always one that exists
@Composable
private fun CoverCandidateCell(
    candidate: CoverCandidate,
    onClick: () -> Unit,
) {
    var loaded by remember { mutableStateOf(false) }
    val meta = listOfNotNull(
        candidate.artist.takeIf { it.isNotBlank() },
        listOfNotNull(candidate.year, candidate.type).joinToString(" · ").takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = loaded, onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                // Square of the column's width
                .aspectRatio(1f)
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text("♪")
            AsyncImage(
                model = coverArtUrl(candidate.mbid, 250),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onSuccess = { loaded = true },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Text(
            text = candidate.title,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
