package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// The Search button stays frozen this long after a request: MusicBrainz answers 503 when clients hammer it,
// and one press can cost three requests (the fallback chain), each with up to two retries
private const val SEARCH_COOLDOWN_SEC = 5

// Album = search by the tags we have; Artist = look the artist up, then browse their discography.
// The second way is the only one that survives a wrong, missing or differently scripted album tag
private enum class CoverSearchMode(val label: String) {
    ALBUM("Album"),
    ARTIST("Artist"),
}

// How a cell's thumbnail request ended. Cover Art Archive answers "no image" with a 404 in ~0.4 s, while a
// cover that exists takes 5-10 s through its redirects - so a cross appears almost at once and a spinner
// means there is something to wait for. Before this, both looked like an empty cell
private enum class ThumbState {
    LOADING,
    LOADED,
    MISSING,
}

// "Find cover" over Edit tags & cover: MusicBrainz search, a grid of Cover Art Archive thumbnails,
// a tap picks one (onPick). Fields instead of Lucene syntax. Successful answers are cached for the life of
// the dialog, so going back to a query already seen costs nothing and ignores the cooldown.
// Race conditions are closed by the loading/cooldown guard rather than manual job cancellation.
// Nothing is sent on open: the fields come prefilled from the tags, and tags are often wrong exactly here
// (a placeholder album like "New Music Folder" would only find a wrong release) - the user checks them first
@Composable
fun CoverSearchDialog(
    initialAlbum: String,
    initialArtist: String,
    initialTitle: String,
    onPick: (CoverCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    var mode by remember { mutableStateOf(CoverSearchMode.ALBUM) }

    // Album mode: the three query fields and what came back. null = not searched yet
    var album by remember { mutableStateOf(initialAlbum) }
    var artist by remember { mutableStateOf(initialArtist) }
    var song by remember { mutableStateOf(initialTitle) }
    var result by remember { mutableStateOf<CoverSearchResult?>(null) }
    // Triple has value-based equals/hashCode, so it works as a map key out of the box
    val cache = remember { mutableMapOf<Triple<String, String, String>, CoverSearchResult>() }

    // Artist mode: the name, the artists it matched, the chosen one and their discography
    var artistQuery by remember { mutableStateOf(initialArtist) }
    var artists by remember { mutableStateOf<ArtistSearchResult?>(null) }
    var chosenArtist by remember { mutableStateOf<ArtistCandidate?>(null) }
    var discography by remember { mutableStateOf<CoverSearchResult?>(null) }
    val artistCache = remember { mutableMapOf<String, ArtistSearchResult>() }
    val discographyCache = remember { mutableMapOf<String, CoverSearchResult>() }
    // Kept across artists on purpose: whoever looks for singles keeps looking for singles
    var typeFilter by remember { mutableStateOf(ReleaseTypeFilter.ALL) }

    // Shared by both modes: the rate limit is one for all of MusicBrainz, so is the freeze
    var loading by remember { mutableStateOf(false) }
    var cooldown by remember { mutableIntStateOf(0) }

    val scope = rememberCoroutineScope()

    // Restarts on every change, which makes a ticking counter without a loop of our own
    LaunchedEffect(cooldown) {
        if (cooldown > 0) {
            delay(1_000)
            cooldown--
        }
    }

    // The bookkeeping every request shares. loading is set before launch, not inside: the coroutine body
    // starts on the next frame, so a second trigger within this one would slip past the guards below
    fun launchRequest(block: suspend () -> Unit) {
        loading = true
        scope.launch {
            try {
                block()
            } finally {
                loading = false
                cooldown = SEARCH_COOLDOWN_SEC
            }
        }
    }

    fun triggerAlbumSearch() {
        val cleanAlbum = album.trim()
        val cleanArtist = artist.trim()
        val cleanSong = song.trim()
        if (cleanAlbum.isEmpty() && cleanSong.isEmpty()) return

        val key = Triple(cleanAlbum, cleanArtist, cleanSong)
        cache[key]?.let { cached ->
            result = cached
            return
        }

        if (loading || cooldown > 0) return
        launchRequest {
            val response = searchCovers(
                album = cleanAlbum,
                artist = cleanArtist.ifEmpty { null },
                title = cleanSong,
            )
            result = response
            // Errors are not cached: a network hiccup must not stick until the dialog closes
            if (response is CoverSearchResult.Success) {
                cache[key] = response
            }
        }
    }

    // A new artist search drops the artist picked before it, otherwise the grid would belong to a stale name
    fun triggerArtistSearch() {
        val cleanName = artistQuery.trim()
        if (cleanName.isEmpty()) return

        artistCache[cleanName]?.let { cached ->
            artists = cached
            chosenArtist = null
            discography = null
            return
        }

        if (loading || cooldown > 0) return
        launchRequest {
            val response = searchArtists(cleanName)
            artists = response
            chosenArtist = null
            discography = null
            if (response is ArtistSearchResult.Success) {
                artistCache[cleanName] = response
            }
        }
    }

    // Tapping an artist costs a request too, but it is not a search: the cooldown guards the Search button,
    // a tap only waits for a running request. An ignored tap changes nothing, so the list stays usable
    fun openArtist(candidate: ArtistCandidate) {
        discographyCache[candidate.mbid]?.let { cached ->
            chosenArtist = candidate
            discography = cached
            return
        }

        if (loading) return
        chosenArtist = candidate
        discography = null
        launchRequest {
            val response = browseArtistReleaseGroups(candidate.mbid)
            discography = response
            if (response is CoverSearchResult.Success) {
                discographyCache[candidate.mbid] = response
            }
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
                // Segmented buttons: one connected row of options, exactly one selected
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    CoverSearchMode.entries.forEachIndexed { index, item ->
                        SegmentedButton(
                            selected = mode == item,
                            onClick = { mode = item },
                            // itemShape rounds only the outer corners of the first and last button
                            shape = SegmentedButtonDefaults.itemShape(index, CoverSearchMode.entries.size),
                        ) { Text(item.label) }
                    }
                }

                when (mode) {
                    CoverSearchMode.ALBUM -> {
                        SearchField("Album", album, { album = it }, ::triggerAlbumSearch)
                        SearchField("Artist", artist, { artist = it }, ::triggerAlbumSearch)
                        SearchField("Song", song, { song = it }, ::triggerAlbumSearch)
                    }

                    CoverSearchMode.ARTIST -> {
                        SearchField("Artist", artistQuery, { artistQuery = it }, ::triggerArtistSearch)
                        // Back to the list of matched artists; their names stay in "artists"
                        chosenArtist?.let { chosen ->
                            TextButton(
                                onClick = {
                                    chosenArtist = null
                                    discography = null
                                },
                            ) {
                                Text("← ${chosen.name}")
                            }
                        }
                    }
                }

                if (loading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator()
                    }
                } else when (mode) {
                    // Before the first search: a hint instead of an empty space under the fields
                    CoverSearchMode.ALBUM -> if (result == null) {
                        Text(
                            text = "Check the fields, then press Search",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        CoverResults(result, onPick)
                    }
                    // One artist chosen -> their covers, otherwise the artists to choose from
                    CoverSearchMode.ARTIST -> if (chosenArtist == null) {
                        ArtistResults(artists) { candidate -> openArtist(candidate) }
                    } else {
                        DiscographyResults(
                            result = discography,
                            filter = typeFilter,
                            onFilterChange = { typeFilter = it },
                            onPick = onPick,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    when (mode) {
                        CoverSearchMode.ALBUM -> triggerAlbumSearch()
                        CoverSearchMode.ARTIST -> triggerArtistSearch()
                    }
                },
                enabled = !loading && cooldown == 0,
            ) {
                Text(if (cooldown > 0) "Search ($cooldown)" else "Search")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

// One query field; Enter on the keyboard searches, the same as the Search button
@Composable
private fun SearchField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

// Grid of covers, shared by album search results and a browsed discography.
// "when (result)" smart-casts because result is a plain parameter here, not a delegated var
@Composable
private fun CoverResults(
    result: CoverSearchResult?,
    onPick: (CoverCandidate) -> Unit,
) {
    when (result) {
        // Not searched yet
        null -> {}

        is CoverSearchResult.Error -> Text(
            text = result.message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )

        is CoverSearchResult.Success -> {
            val candidates = result.items
            if (candidates.isEmpty()) {
                Text(
                    text = "Nothing found",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    result.step?.let { step ->
                        Text(
                            text = step.label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    // LazyColumn in 3 columns. heightIn is required: a lazy list inside a dialog
                    // needs a bounded height, otherwise Compose fails on infinite constraints
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(3),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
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
        }
    }
}

// A browsed discography: the type chips, the "cut off" note and the grid. Filtering happens here, on the
// list we already have, so switching Album / Single costs no request - only fewer cells asking for covers
@Composable
private fun DiscographyResults(
    result: CoverSearchResult?,
    filter: ReleaseTypeFilter,
    onFilterChange: (ReleaseTypeFilter) -> Unit,
    onPick: (CoverCandidate) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (result is CoverSearchResult.Success && result.items.isNotEmpty()) {
            // horizontalScroll so four chips never get squeezed on a narrow screen
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                ReleaseTypeFilter.entries.forEach { item ->
                    FilterChip(
                        selected = filter == item,
                        onClick = { onFilterChange(item) },
                        label = { Text(item.label) },
                    )
                }
            }
            // Browse answers are capped, so say so instead of pretending this is the whole discography
            if (result.items.size == BROWSE_LIMIT) {
                Text(
                    text = "First $BROWSE_LIMIT releases only",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // An error, nothing searched yet or an artist without releases has nothing to filter
        if (result !is CoverSearchResult.Success) {
            CoverResults(result, onPick)
        } else {
            val shown = result.items.filterByType(filter)
            if (shown.isEmpty() && result.items.isNotEmpty()) {
                Text(
                    text = "No ${filter.label} releases",
                    style = MaterialTheme.typography.bodyMedium,
                )
            } else {
                CoverResults(result.copy(items = shown), onPick)
            }
        }
    }
}

// The artists a name matched. Never auto-picked even when a single one comes back: the best score may well
// be the wrong entity (searching "Anri" puts a Synthesizer V character above the singer 杏里)
@Composable
private fun ArtistResults(
    result: ArtistSearchResult?,
    onPick: (ArtistCandidate) -> Unit,
) {
    when (result) {
        null -> Text(
            text = "Type an artist and press Search",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        is ArtistSearchResult.Error -> Text(
            text = result.message,
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.bodyMedium,
        )

        is ArtistSearchResult.Success -> if (result.items.isEmpty()) {
            Text(
                text = "No artists found",
                style = MaterialTheme.typography.bodyMedium,
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp),
            ) {
                items(result.items, key = { it.mbid }) { candidate ->
                    ArtistRow(candidate) { onPick(candidate) }
                }
            }
        }
    }
}

// One artist: the name as MusicBrainz keeps it (often the original script), with the latin sort-name,
// what it is known for, country and type underneath - that is what tells one same-named artist from another
@Composable
private fun ArtistRow(
    candidate: ArtistCandidate,
    onClick: () -> Unit,
) {
    val meta = listOfNotNull(
        candidate.sortName.takeIf { it.isNotBlank() && it != candidate.name },
        candidate.disambiguation.takeIf { it.isNotBlank() },
        candidate.country,
        candidate.type,
    ).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Text(
            text = candidate.name,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (meta.isNotEmpty()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

// One grid cell: square thumbnail (front-250) with a spinner under it while it loads and a cross when there
// is none, title, then "artist · year · type". Many release groups have no image in Cover Art Archive, and
// some artists have none at all, so a cell is clickable only once its image is really there
@Composable
private fun CoverCandidateCell(
    candidate: CoverCandidate,
    onClick: () -> Unit,
) {
    // Keyed by the mbid: a recycled cell must not inherit the previous candidate's state
    var state by remember(candidate.mbid) { mutableStateOf(ThumbState.LOADING) }
    val meta = listOfNotNull(
        candidate.artist.takeIf { it.isNotBlank() },
        listOfNotNull(candidate.year, candidate.type).joinToString(" · ").takeIf { it.isNotBlank() },
    ).joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = state == ThumbState.LOADED, onClick = onClick),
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
            when (state) {
                ThumbState.LOADING -> CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                )

                // 404 (no image in the archive) or a 500 from archive.org: nothing to wait for
                ThumbState.MISSING -> Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "No cover",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )

                ThumbState.LOADED -> {}
            }
            AsyncImage(
                model = coverArtUrl(candidate.mbid, 250),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                onLoading = { state = ThumbState.LOADING },
                onSuccess = { state = ThumbState.LOADED },
                onError = { state = ThumbState.MISSING },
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
