package io.github.ginchanyo.yorozuya

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import io.github.ginchanyo.yorozuya.ui.theme.NowBackground
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.Locale
import kotlin.time.Duration.Companion.milliseconds

// "Now" tab: big artwork, title/artist/album, seek bar and all playback controls.
// track is nullable - before anything was played there is no current track
@Composable
fun NowPlayingScreen(
    player: PlayerState,
    track: Track?,
    // Shows a short bubble at the bottom (Snackbar in AppScaffold) - called from onClick, never from drawing code
    showMessage: (String) -> Unit,
    isFavorite: Boolean,
    onToggleFavorite: () -> Unit,
    offsetMs: Long,
    onOffsetChange: (Long) -> Unit,
    onEditLyrics: () -> Unit,
    onEditTags: () -> Unit,
    loadUserLyrics: suspend (Long) -> UserLyricsEntity?,
    showLyrics: Boolean,
    onToggleLyrics: () -> Unit,
    onShowInfo: () -> Unit,
    background: NowBackground,
    // Fetch all: running flag (spinner), the action, and a counter bumped after it refreshed the lyrics cache
    fetching: Boolean,
    onFetchAll: () -> Unit,
    lyricsReload: Int,
    modifier: Modifier = Modifier
) {
    // Early return from a composable: draw the empty state and skip the rest.
    // After this "if", Kotlin smart-casts track to non-null Track, so track.title below needs no "?."
    if (track == null) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing is playing")
        }
        return
    }

    val artwork = rememberArtwork(track)
    // takeIf - the artwork only in Color mode, null otherwise, so Palette doesn't walk the pixels for nothing
    val artworkColor = rememberArtworkColor(artwork.takeIf { background == NowBackground.COLOR } )
    // Smooth color change between tracks; Transparent (no artwork) fades out instead of jumping
    val animatedColor by animateColorAsState(
        targetValue = artworkColor ?: Color.Transparent,
        animationSpec = tween(durationMillis = 600),
        label = "nowBackground"
    )
    // Poll the position faster while lyrics are shown, so the highlight doesn't lag behind.
    // DisposableEffect, not LaunchedEffect: onDispose resets the flag when the screen leaves composition
    // (tab switch), otherwise fast polling would stay on forever
    DisposableEffect(showLyrics) {
        player.fastPolling = showLyrics
        onDispose { player.fastPolling = false }
    }

    // Loads lyrics asynchronously; track.id cancels the previous request and refetches on track change.
    // initialValue from the cache: coming back to the tab shows cached lyrics on the first frame, no "Loading" flash
    val lyrics by produceState<LyricsResult>(
        initialValue = LyricsCache.get(track.id) ?: LyricsResult.Loading,
        // Tags are keys too: after "Edit tags" the id stays the same, but LRCLIB must be searched with the new tags
        // (the cache entry is already dropped by the save). lyricsReload: Fetch all put fresh lyrics into the cache,
        // the restart reads them
        track.id, track.title, track.artist, track.album, lyricsReload
    ) {
        val cached = LyricsCache.get(track.id)

        if (cached != null) {
            value = cached
            // Labeled return: leaves only this lambda, not the whole NowPlayingScreen
            return@produceState
        }
        // The key restarts only the coroutine, the state keeps the previous track's value.
        // Reset it, or the old lyrics stay on screen until the new ones arrive
        value = LyricsResult.Loading
        // Back on the main thread after fetchLyrics, so touching LyricsCache here is safe
        val user = loadUserLyrics(track.id)
        // User lyrics saved from the editor win over LRCLIB
        if (user != null) {
            val userResult = LyricsResult.Found(plain = user.plain, synced = user.synced)
            LyricsCache.put(track.id, userResult)
            value = userResult
            return@produceState
        }
        val result = fetchLyrics(track)
        LyricsCache.put(track.id, result)
        value = result
    }
    val hasSynced = (lyrics as? LyricsResult.Found)?.synced != null

    // Box children are drawn in declaration order, each on top of the previous one:
    // background (artwork color or blurred artwork) -> scrim -> screen content.
    // matchParentSize - layers take the Box size without affecting it, the Column decides how big the Box is
    Box(modifier = modifier.fillMaxSize()) {
        // when over an enum must cover every entry (NONE -> {} included): a new entry won't compile until handled.
        when (background) {
            NowBackground.COLOR -> {
                Box(Modifier
                    .matchParentSize()
                    .background(animatedColor))
            }
            NowBackground.BLUR -> if (artwork != null) {
                Image(
                    bitmap = artwork,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .matchParentSize()
                        .blur(40.dp)
                )
            }
            NowBackground.NONE -> {}
        }

        // Scrim: semi-transparent theme surface keeps theme text colors readable on any artwork,
        // darkens in dark mode, lightens in light mode. Drawn always - without artwork it's just the usual background
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f))
        )

        Column(
            Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        )
        {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // TODO: more text options in lyrics mode (alignment, font, size)
                if (showLyrics) {
                    IconButton(onClick = onEditLyrics) {
                        Icon(
                            painterResource(R.drawable.ic_edit),
                            contentDescription = "Edit lyrics"
                        )
                    }
                    // The offset moves only timed lines: hidden for plain lyrics and while nothing is loaded
                    if (hasSynced) {
                        // Offset controls: -/+ by 100 ms, tap on the value resets it to 0
                        IconButton(onClick = { onOffsetChange(offsetMs - 100) }) {
                            Icon(
                                painterResource(R.drawable.ic_remove),
                                contentDescription = "Decrease offset"
                            )
                        }
                        // %+.1f - always show the sign, one digit after the point: +0.3s, -0.5s
                        Text(
                            text = String.format(Locale.US, "%+.1fs", offsetMs / 1000.0),
                            modifier = Modifier
                                .clickable { onOffsetChange(0) }
                                .padding(horizontal = 4.dp)
                        )
                        IconButton(onClick = { onOffsetChange(offsetMs + 100) }) {
                            Icon(
                                painterResource(R.drawable.ic_add),
                                contentDescription = "Increase offset"
                            )
                        }
                    }
                }
                // Fetch all, in both modes. While running: a small spinner in place of the icon, button disabled
                IconButton(
                    onClick = onFetchAll,
                    enabled = !fetching
                ) {
                    if (fetching) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            painterResource(R.drawable.ic_sync),
                            contentDescription = "Fetch all"
                        )
                    }
                }
                IconButton(
                    onClick = onToggleLyrics
                ) {
                    Icon(
                        painterResource(R.drawable.ic_lyrics),
                        contentDescription = if (showLyrics) "Show artwork" else "Show lyrics"
                    )
                }
            }
            if (showLyrics) {
                // Lyrics replace the artwork: weight(1f) stretches them from the top row down to the track info.
                // Direct child of Column - weight exists only in ColumnScope/RowScope, not inside a Box
                LyricsView(
                    lyrics = lyrics,
                    positionMs = { player.position },
                    offsetMs = offsetMs,
                    onSeek = { ms ->
                        player.seekTo(ms)
                        player.position = ms
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            } else {
                // Artwork placeholder: square box that keeps its shape on any screen width
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        // aspectRatio(1f) - height = width
                        .aspectRatio(1f)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        // Tap toggles the lyrics, long press opens the "Track info" window
                        .combinedClickable(
                            onClick = onToggleLyrics,
                            onLongClick = onShowInfo,
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    if (artwork != null) {
                        Image(
                            bitmap = artwork,
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Text("♪", style = MaterialTheme.typography.displayLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineSmall,
                maxLines = 2,
                textAlign = TextAlign.Center,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.basicMarquee()
            )
            Text(
                text = track.artist ?: "Unknown Artist",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyLarge
            )
            Text(
                text = track.album ?: "",
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium
            )

            if (!showLyrics) {
                // Takes the space left between info and controls, keeps the controls at the bottom
                Spacer(modifier = Modifier.weight(1f))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onToggleFavorite) {
                    Icon(
                        painter = painterResource(
                            if (isFavorite) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                        ),
                        contentDescription = if (isFavorite) "Remove from favorites" else "Add to favorites"
                    )
                }
                IconButton(onClick = onEditTags) {
                    Icon(
                        painter = painterResource(R.drawable.ic_edit_tag),
                        contentDescription = "Edit tags"
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                // Buttons show icons, the message uses words - icon state alone is easy to misread
                IconButton(onClick = {
                    player.toggleShuffle()
                    showMessage(if (player.shuffleEnabled) "Shuffle: on" else "Shuffle: off")
                }) {
                    Icon(
                        painterResource(if (player.shuffleEnabled) R.drawable.ic_shuffle_on else R.drawable.ic_shuffle),
                        contentDescription = "Shuffle"
                    )
                }
                IconButton(onClick = {
                    player.cycleRepeat()
                    showMessage("Repeat: ${repeatModeName(player.repeatMode)}")
                }) {
                    Icon(
                        painterResource(
                            when (player.repeatMode) {
                                Player.REPEAT_MODE_ALL -> R.drawable.ic_repeat_on
                                Player.REPEAT_MODE_ONE -> R.drawable.ic_repeat_one_on
                                else -> R.drawable.ic_repeat
                            }
                        ),
                        contentDescription = "Repeat: ${repeatModeName(player.repeatMode)}"
                    )
                }
            }
            PlayerSeekBar(player = player)
            // SpaceEvenly - equal gaps between buttons and at both edges
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { player.previous() }) {
                    Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Previous")
                }
                // Bigger main button: size on IconButton - touch area, size on Icon - the drawn picture
                IconButton(onClick = { player.togglePlayPause() }, modifier = Modifier.size(64.dp)) {
                    Icon(
                        painterResource(if (player.isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (player.isPlaying) "Pause" else "Play",
                        modifier = Modifier.size(48.dp)
                    )
                }
                IconButton(onClick = { player.next() }) {
                    Icon(painterResource(R.drawable.ic_skip_next), contentDescription = "Next")
                }
            }
        }
    }
}

// Scrollable lyrics text with highlight and synced lines; tap on the synced line moves playback to that position;
// plain text as a backup if no synced was found; the caller decides size and padding via modifier
@Composable
fun LyricsView(
    lyrics: LyricsResult,
    positionMs: () -> Long,
    offsetMs: Long,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    when (lyrics) {
        LyricsResult.Loading -> Box(modifier) {
            Text("Loading lyrics...")
        }

        LyricsResult.NotFound -> Box(modifier) {
            Text("Lyrics not found")
        }

        LyricsResult.Instrumental -> Box(modifier) {
            Text("Instrumental")
        }

        is LyricsResult.Error -> Box(modifier) {
            Text("Error: ${lyrics.message}")
        }

        is LyricsResult.Found -> {
            if (!lyrics.synced.isNullOrBlank()) {
                val lines = remember(lyrics) { parseSyncedLyrics(lyrics.synced) }

                // Last line whose time has passed; -1 before the first line
                val currentIndex by remember(lines, offsetMs) {
                    derivedStateOf {
                        val pos = positionMs()
                        lines.indexOfLast { it.timeMs + offsetMs <= pos }
                    }
                }

                val listState = remember(lyrics) { LazyListState() }
                val isDragged by listState.interactionSource.collectIsDraggedAsState()
                var userScrolling by remember(lyrics) { mutableStateOf(false) }
                // Pause auto-scroll while the user drags the list and 3 s after, so they can read ahead.
                // isDragged and not isScrollInProgress because last one takes effect on our own animateScrollToItem
                LaunchedEffect(isDragged) {
                    if (isDragged) {
                        userScrolling = true
                    } else {
                        delay(3000.milliseconds)
                        userScrolling = false
                    }
                }

                LaunchedEffect(lyrics, currentIndex, userScrolling) {
                    if (!userScrolling && currentIndex >= 0) {
                        val height = snapshotFlow { listState.layoutInfo.viewportSize.height }
                            .first { it > 0 }
                        listState.animateScrollToItem(
                            index = currentIndex,
                            scrollOffset = -height / 3
                        )
                    }
                }

                LazyColumn(state = listState, modifier = modifier) {
                    itemsIndexed(lines) { index, line ->
                        val isCurrent = index == currentIndex
                        Text(
                            text = line.text.ifBlank { "♪" },
                            color = if (isCurrent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSeek((line.timeMs + offsetMs).coerceAtLeast(0)) }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            } else {
                Box(modifier = modifier.verticalScroll(rememberScrollState())) {
                    Text(text = lyrics.plain ?: "")
                }
            }
        }
    }
}
