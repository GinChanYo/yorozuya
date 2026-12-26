package io.github.ginchanyo.yorozuya

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.documentfile.provider.DocumentFile
import coil3.ImageLoader
import coil3.compose.setSingletonImageLoaderFactory
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import io.github.ginchanyo.yorozuya.ui.theme.ThemeSettings
import io.github.ginchanyo.yorozuya.ui.theme.YorozuyaTheme
import io.github.ginchanyo.yorozuya.ui.theme.rememberThemeSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDateTime

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            // One app-wide ImageLoader (shared memory cache) that knows how to load embedded track covers.
            // Every AsyncImage / imageLoader call in the app uses it
            setSingletonImageLoaderFactory { context ->
                ImageLoader.Builder(context)
                    .components {
                        add(TrackArtworkKeyer())
                        add(TrackArtworkFetcher.Factory())
                        // http(s) images (Cover Art Archive) through our shared OkHttpClient; disk cache is on by default
                        add(OkHttpNetworkFetcherFactory(callFactory = { httpClient }))
                    }
                    // Fade the cover in instead of popping; skipped on memory cache hits
                    .crossfade(true)
                    .build()
            }
            val themeSettings = rememberThemeSettings()
            YorozuyaTheme(
                theme = themeSettings.theme,
                mode = themeSettings.mode,
                amoled = themeSettings.amoled
            ) {
                AppScaffold(themeSettings = themeSettings)
            }
        }
    }
}

// Root of the UI: bottom navigation + the screen of the selected tab.
// State that more than one tab needs (player, track list, permission) lives here and is passed down -
// "state goes down, events go up". Tab screens leave composition when switched away, so anything kept
// only inside them is lost; anything kept here survives tab switches
@Composable
fun AppScaffold(themeSettings: ThemeSettings) {
    var currentTab by rememberSaveable { mutableStateOf(Tab.QUEUE) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    // ID of the track whose lyrics are being edited; null = editor closed.
    // An id, not Track: rememberSaveable can keep only what fits in a Bundle
    var lyricsEditorTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    // ID of the track in the "Edit tags" dialog; null = dialog closed (an id for the same reason as above)
    var editTagsTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    // ID of the track shown in the "Track info" window; null = closed (an id, same reason as above)
    var infoTrackId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Hoisted so it survives leaving the Now tab / opening the editor
    var showLyrics by rememberSaveable { mutableStateOf(false) }
    // Fetch all in progress: spinner instead of the button, no second run
    var fetching by remember { mutableStateOf(false) }
    // Bumped by Fetch all after it put fresh lyrics into LyricsCache: a key of Now's lyrics produceState, so it re-reads.
    // mutableIntStateOf - mutableStateOf for Int without boxing
    var lyricsReload by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    // All playback state and controls live in PlayerState (PlayerConnection.kt); here only read fields and call methods
    val player = rememberPlayerState()
    // Holds the currently shown snackbar; Scaffold draws it through snackbarHost
    val snackbarHostState = remember { SnackbarHostState() }
    // Coroutine scope tied to this composable: lets a click handler start a coroutine
    // (showSnackbar is suspended - it waits until the message disappears)
    val scope = rememberCoroutineScope()
    // Event passed down to the tabs ("events go up"): a lambda stored in a variable, same type as any (String) -> Unit parameter.
    // dismiss() first, so fast taps replace the bubble instead of queuing
    val showMessage: (String) -> Unit = { text ->
        snackbarHostState.currentSnackbarData?.dismiss()
        scope.launch {
            // Indefinite + manual dismiss after a delay - Snackbar has no "shorter than Short" option (Short is ~4 s).
            // Inner launch - a child coroutine that sits in showSnackbar while this one waits 1.5 s;
            // cancelling the child is what makes the bubble disappear.
            // If a newer tap already dismissed this message, job is finished and cancel() does nothing -
            // it can't close the newer bubble, that one belongs to another job
            val job = launch { snackbarHostState.showSnackbar(text, duration = SnackbarDuration.Indefinite) }
            delay(1500)
            job.cancel()
        }
    }
    // Keeps scroll position (and last visible items) of the Queue list. Lives here, not in QueueScreen,
    // so it survives tab switches: the list reopens where it was and auto-scroll doesn't fire again
    val listState = rememberLazyListState()
    // Tracks exactly as MediaStore gives them (file tags); the "Edit tags" dialog needs these originals
    var rawTracks by remember { mutableStateOf(emptyList<Track>()) }
    // Originals by id: placeholders of the "Edit tags" fields and the "equal to the file tag" check
    val rawTracksById = remember(rawTracks) { rawTracks.associateBy { it.id } }

    // User tag corrections; the Flow emits a new list on every change of the table
    val trackOverrideDao = remember { YorozuyaDatabase.get(context).trackOverrideDao() }
    val overrides by remember { trackOverrideDao.observeAll() }.collectAsState(initial = emptyList())
    // User-picked covers, same pattern
    val customArtworkDao = remember { YorozuyaDatabase.get(context).customArtworkDao() }
    val customArtwork by remember { customArtworkDao.observeAll() }.collectAsState(initial = emptyList())

    // Library with the corrections and custom covers applied. Everything below reads this, so lists, Now, LRCLIB
    // and new queues get them for free. Nothing to apply -> the same list object, nothing downstream recomputes
    val allTracks = remember(rawTracks, overrides, customArtwork) {
        rawTracks
            .withOverrides(overrides)
            .withCustomArtwork(customArtwork, ArtworkStorage.dir(context))
    }
    // Declared right here: lambdas below (onEditSave) read it, and a local val must exist before it's used
    val tracksById = remember(allTracks) { allTracks.associateBy { it.id } }

    // Set once loadTracks has finished: an empty allTracks alone can't tell "still loading" from "no music"
    var libraryLoaded by remember { mutableStateOf(false) }
    // mutableStateOf makes value observable. Assigning new - Compose notices it and redraws those places where it's read.
    // That's the whole trick: no updateUI() needed, just variable change.
    // "by" keyword is properties delegation. Without it, I would have had to write tracks.value on each addressation;
    // with it variable behaves as an ordinary one. Have to remember template:
    // "var x by remember {mutableStateOf(...)} I'll use it a lot."
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_MEDIA_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        )
    }
    // Launcher for the system permission dialog; the lambda receives the user's answer
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> hasPermission = granted }
    // LaunchedEffect is needed for actions, that will occur once, and not on each redrawing. Permission request is exactly like that:
    // if it's called in function's body, dialogue will appear infinite amount of times. Argument in brackets is a key:
    // Unit means: "execute once on screen occur", and "hasPermission" - "every time that this value changes, execute again".
    LaunchedEffect(Unit) {
        if (!hasPermission) {
            launcher.launch(Manifest.permission.READ_MEDIA_AUDIO)
        }
    }
    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            rawTracks = loadTracks(context)
            libraryLoaded = true
        }
    }
    // Folder filter: changed on the "Folders" tab, used by Queue - so it lives here, above both tabs.
    // tracks is recomputed only when one of the keys changes (library loaded, selection, subfolders option),
    // not on every recomposition (e.g. each position poll)
    val library = rememberLibraryFilter()
    val tracks = remember(allTracks, library.selectedPaths, library.includeSubfolders) {
        library.filter(allTracks)
    }
    var actionTrack by remember { mutableStateOf<Track?>(null) }
    // Track being deleted from the device, kept while the system's confirmation dialog is on top.
    // rememberSaveable and a bare id, not a Track: the system may kill the activity behind that dialog,
    // and only Bundle-able values come back afterward - everything the cleanup needs is the id anyway
    var pendingDeleteId by rememberSaveable { mutableStateOf<Long?>(null) }
    // Searched in allTracks, not filtered tracks: the playing song must show even if it's outside selected folders
    val currentTrack = allTracks.firstOrNull { it.id == player.currentTrackId }

    val favoriteDao = remember { YorozuyaDatabase.get(context).favoriteDao() }
    val favoriteIds by remember { favoriteDao.observeIds() }.collectAsState(initial = emptyList())

    val trackReleaseInfoDao = remember { YorozuyaDatabase.get(context).trackReleaseInfoDao() }

    val userLyricsDao = remember { YorozuyaDatabase.get(context).userLyricsDao() }
    // Lyrics downloaded from LRCLIB, so a known track needs no network next time
    val lrcLibLyricsDao = remember { YorozuyaDatabase.get(context).lrcLibLyricsDao() }
    val lyricsOffsetDao = remember { YorozuyaDatabase.get(context).lyricsOffsetDao() }
    // Lyrics offset of the playing track, null = no row (offset 0).
    // Keyed by the track id: without the key the Flow of the first track would stay subscribed forever.
    // The database is the only source of truth, NowPlayingScreen just shows the value and reports changes
    val currentTrackId = currentTrack?.id
    val lyricsOffset by remember(currentTrackId) {
        if (currentTrackId == null) flowOf(null) else lyricsOffsetDao.observe(currentTrackId)
    }.collectAsState(initial = null)
    val isCurrentFavorite = currentTrack != null && currentTrack.id in favoriteIds
    val toggleFavorite: (Long) -> Unit = { id ->
        scope.launch {
            if (id in favoriteIds) {
                favoriteDao.remove(id)
                showMessage("Removed from favorites")
            } else {
                favoriteDao.add(FavoriteEntity(trackId = id, position = favoriteDao.topPosition()))
                showMessage("Added to favorites")
            }
        }
    }
    // Offset 0 deletes the row instead of storing zeros
    val onLyricsOffsetChange: (Long) -> Unit = { value ->
        scope.launch {
            val id = currentTrack?.id ?: return@launch
            if (value == 0L) {
                lyricsOffsetDao.remove(id)
            } else {
                lyricsOffsetDao.set(LyricsOffsetEntity(id, value))
            }
        }
    }

    val onLyricsSave: (String) -> Unit = { text ->
        scope.launch {
            val id = lyricsEditorTrackId ?: return@launch
            val found = editorTextToFound(text)
            if (found == null) {
                userLyricsDao.remove(id)
                LyricsCache.remove(id)
            } else {
                userLyricsDao.set(UserLyricsEntity(id, found.plain, found.synced))
                LyricsCache.put(id, found)
            }
            lyricsOffsetDao.remove(id)
            lyricsEditorTrackId = null
        }
    }

    // Bonus after a cover picked from MusicBrainz: the same image for the artist's other songs that belong to
    // the same release. The release's track list comes from MusicBrainz, because the album tag is exactly what
    // tends to be missing or wrong here; titles are compared through titleKey (case and punctuation differ a lot).
    // The image file is already on disk, so the extra tracks need one row each - several rows may share one file.
    // Tracks that already have a cover of their own are left alone: an explicit choice is never overwritten
    val spreadCoverOverAlbum: suspend (Track, List<Long>, String, String) -> Unit = { track, ids, mbid, fileName ->
        when (val titles = fetchReleaseTrackTitles(mbid)) {
            // The cover itself is already saved; a failed bonus does not deserve a message of its own
            is TrackTitlesResult.Error -> Unit
            is TrackTitlesResult.Success -> {
                val wanted = titles.titles.map { titleKey(it) }.toSet()
                val extraIds = allTracks
                    .filter { other ->
                        other.id !in ids &&
                                other.customArtwork == null &&
                                other.artist.equals(track.artist, ignoreCase = true) &&
                                titleKey(other.title) in wanted
                    }
                    .map { it.id }
                if (extraIds.isNotEmpty()) {
                    customArtworkDao.setAll(extraIds.map { CustomArtworkEntity(it, fileName) })
                    val plural = if (extraIds.size == 1) "track" else "tracks"
                    showMessage("Cover applied to ${extraIds.size} more $plural")
                }
            }
        }
    }

    // Save of the "Edit tags & cover" dialog. entity null = no tag corrections left (Reset or every field back to
    // the file tag) -> row deleted; tags are written only when changed. cover null = cover untouched.
    // The Flows bring the new tags and covers into allTracks by themselves
    val onEditSave: (Long, TrackOverrideEntity?, Boolean, CoverEdit?) -> Unit = { id, entity, tagsChanged, cover ->
        scope.launch {
            if (tagsChanged) {
                // Album artist and genre take no part in the LRCLIB search, so a change of only those must not
                // throw cached lyrics away. withOverride on the raw track gives the tags as they will be after
                // the write; null track (library still loading) -> play it safe and drop the cache
                val before = tracksById[id]
                val after = rawTracksById[id]?.withOverride(entity)
                val lyricsTagsChanged = before == null || after == null ||
                        after.title != before.title ||
                        after.artist != before.artist ||
                        after.album != before.album
                // Before the write: a cached NotFound must be gone by the time the new tags reach the Now screen,
                // so its lyrics restart (keys = tags) and search LRCLIB again
                if (lyricsTagsChanged) LyricsCache.remove(id)
                if (entity == null) {
                    trackOverrideDao.remove(id)
                } else {
                    trackOverrideDao.set(entity)
                }
            }

            if (cover != null) {
                val track = tracksById[id]
                if (track != null) {
                    val ids = if (cover.wholeAlbum) {
                        allTracks.sameAlbum(track).map { it.id }
                    } else {
                        listOf(id)
                    }
                    cover.releaseGroupMbid?.let { mbid ->
                        ids.forEach { trackId ->
                            trackReleaseInfoDao.setMbid(trackId, mbid)
                        }
                    }
                    // Old file names before the write: afterwards the rows already point to the new file
                    val oldFiles = customArtwork
                        .filter { it.trackId in ids }
                        .map { it.fileName }
                        .distinct()

                    try {
                        // Null when the cover was removed; otherwise the file every row below points at
                        val savedName = if (cover.uri != null) {
                            // Copy first, rows second: a failed copy leaves the old cover in place
                            val name = ArtworkStorage.save(context, cover.uri)
                            customArtworkDao.setAll(ids.map { CustomArtworkEntity(it, name) })
                            name
                        } else {
                            customArtworkDao.removeAll(ids)
                            null
                        }
                        // A file still used by other tracks (album) stays
                        oldFiles.forEach { fileName ->
                            ArtworkStorage.deleteIfUnused(context, customArtworkDao, fileName)
                        }
                        if (savedName != null && cover.releaseGroupMbid != null) {
                            spreadCoverOverAlbum(track, ids, cover.releaseGroupMbid, savedName)
                        }
                    } catch (e: IOException) {
                        showMessage("Couldn't save the image")
                    }
                }
            }

            editTagsTrackId = null
        }
    }

    val playlistDao = remember { YorozuyaDatabase.get(context).playlistDao() }
    val playlists by remember { playlistDao.observePlaylists() }.collectAsState(initial = emptyList())
    var openedList by remember { mutableStateOf<PlaylistTarget?>(null) }

    val openedTrackIds by remember(openedList) {
        when (val target = openedList) {
            PlaylistTarget.Favorites -> favoriteDao.observeIds()
            is PlaylistTarget.Custom -> playlistDao.observeTrackIds(target.id)
            null -> flowOf(emptyList())
        }
    }.collectAsState(initial = emptyList())

    val lyricsEditorTrack = lyricsEditorTrackId?.let { tracksById[it] }
    // Counts show only tracks present in the library. Rows with missing ids stay in the database on purpose:
    // put the SD card back or rename the file back, and they work again
    val playlistTracks by remember { playlistDao.observeAllTracks() }.collectAsState(initial = emptyList())
    // groupingBy { }.eachCount() - Map<key, number of items with that key> (GROUP BY ... COUNT(*) in SQL)
    val countsById = remember(playlistTracks, tracksById) {
        playlistTracks.filter { it.trackId in tracksById }.groupingBy { it.playlistId }.eachCount()
    }

    val favoritesCount = remember(favoriteIds, tracksById) { favoriteIds.count { it in tracksById } }

    // Numbers for Settings -> Library; recomputed only when the library, filter result or lists change.
    // Folders = distinct folders that hold tracks directly (empty parent folders don't count).
    // Total duration is summed over the whole library, not the filtered part
    val libraryStats = remember(allTracks, tracks, playlists, favoritesCount) {
        LibraryStats(
            tracks = allTracks.size,
            filteredTracks = tracks.size,
            folders = allTracks.map { it.relativePath }.distinct().size,
            totalDurationMs = allTracks.sumOf { it.duration },
            playlists = playlists.size,
            favorites = favoritesCount
        )
    }

    val openedTracks = remember(tracksById, openedTrackIds) {
        openedTrackIds.mapNotNull { tracksById[it] }
    }

    val queueTracks = remember(tracksById, player.queueIds) {
        player.queueIds.mapNotNull { tracksById[it] }
    }


    var queueTabSource by remember { mutableStateOf<QueueSource>(player.activeSource ?: QueueSource.Library) }

    val queueSourceIds by remember(queueTabSource) {
        when (val target = queueTabSource) {
            QueueSource.Favorites -> favoriteDao.observeIds()
            is QueueSource.Playlist -> playlistDao.observeTrackIds(target.id)
            QueueSource.Library -> flowOf(emptyList())
        }
    }.collectAsState(initial = emptyList())

    val queueSourceTracks = remember(queueTabSource, tracks, queueSourceIds, tracksById) {
        if (queueTabSource == QueueSource.Library) tracks
        else queueSourceIds.mapNotNull { tracksById[it] }
    }

    val queueTabTracks = if (player.activeSource == queueTabSource) queueTracks else queueSourceTracks

    val queueSources = remember(playlists) {
        listOf(
            QueueSource.Library to "All songs",
            QueueSource.Favorites to "Favorites"
        ) + playlists.map { QueueSource.Playlist(it.id) to it.name }
    }

    // Scroll list to the playing track. Now effect restarts when show queue changes, not only when tracks are loaded
    // (on app return currentTrackId may arrive before the list, then index would be -1 and nothing would scroll).
    // listState.requestScrollToItem() is ordinary not suspend function. It only remembers "on next measure start from this element"
    // When LazyColumn will appear again, it will draw on its position without animation.
    // Lives here, not in QueueScreen: QueueScreen isn't composed on other tabs, so its effect would miss track changes
    LaunchedEffect(player.currentTrackId, queueTabTracks) {
        val index = queueTabTracks.indexOfFirst { it.id == player.currentTrackId }
        if (index < 0) return@LaunchedEffect
        listState.centerOn(index, animate = currentTab == Tab.QUEUE)
    }

    // Lyrics folder for .lrc export. The picker grants access only until the app process dies;
    // takePersistableUriPermission keeps it across restarts (the system stores the grant, we store the Uri)
    val lyricsFolder = rememberLyricsFolderSettings()
    // "or" - bitwise OR on Int (Kotlin has no | operator), combines both flags
    val folderFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    // Releasing a grant we no longer hold (folder deleted, access revoked in system settings)
    // throws SecurityException; nothing to release then, so the error is ignored
    val releaseFolder: (Uri) -> Unit = { folder ->
        runCatching { context.contentResolver.releasePersistableUriPermission(folder, folderFlags) }
    }

    // OpenDocumentTree - system folder picker; returns a tree Uri, or null if cancelled.
    // Old grant released first: an app can hold only a limited number of persisted grants
    val folderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        lyricsFolder.uri?.let(releaseFolder)
        context.contentResolver.takePersistableUriPermission(uri, folderFlags)
        lyricsFolder.update(uri)
    }

    // Auto-backup settings & SAF folder picker (reuses releaseFolder and folderFlags)
    val autoBackup = rememberAutoBackupSettings()
    val backupFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        autoBackup.folder?.let(releaseFolder)
        context.contentResolver.takePersistableUriPermission(uri, folderFlags)
        autoBackup.updateFolder(uri)
    }
    val clearBackupFolder: () -> Unit = {
        autoBackup.folder?.let(releaseFolder)
        autoBackup.updateFolder(null)
    }
    val backupFolderName = remember(autoBackup.folder) {
        autoBackup.folder?.let { DocumentFile.fromTreeUri(context, it)?.name ?: "Folder unavailable" }
    }

    // Intentionally excludes lastBackupAt from keys so updating it does not re-trigger the effect
    LaunchedEffect(libraryLoaded, autoBackup.folder, autoBackup.period) {
        if (!libraryLoaded || rawTracks.isEmpty()) return@LaunchedEffect
        val folderUri = autoBackup.folder ?: return@LaunchedEffect
        val now = System.currentTimeMillis()
        if (!isBackupDue(autoBackup.lastBackupAt, autoBackup.period, now)) return@LaunchedEffect

        try {
            val artworkDir = ArtworkStorage.dir(context)
            val backupFile = buildBackup(
                favoriteDao, playlistDao, userLyricsDao, lyricsOffsetDao, trackOverrideDao, customArtworkDao,
                artworkDir, rawTracksById
            )
            val isEmpty = backupFile.favorites.isEmpty() &&
                    backupFile.playlists.isEmpty() &&
                    backupFile.lyrics.isEmpty() &&
                    backupFile.offsets.isEmpty() &&
                    backupFile.overrides.isEmpty() &&
                    backupFile.artwork.isEmpty()
            if (isEmpty) return@LaunchedEffect

            writeAutoBackup(
                context = context,
                folderUri = folderUri,
                backup = backupFile,
                artworkDir = artworkDir,
            )
            autoBackup.updateLastBackupAt(System.currentTimeMillis())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            showMessage("Auto backup failed: ${e.message}")
        }
    }

    // "Keep backups" is a property of the folder, not a step of writing an archive: whatever puts a backup
    // there - the auto backup, a manual export, a copy by hand - is followed by this trim.
    // suspend lambda: a local function that may call suspend functions, so callers run it in a coroutine.
    // Reads the settings when called, not when created, so it always sees the current folder and number
    val trimBackupFolder: suspend () -> Unit = trim@{
        val folderUri = autoBackup.folder ?: return@trim
        // Auto backup off - we don't touch that folder at all (the "Keep backups" row is hidden then too)
        if (autoBackup.period == BackupPeriod.OFF) return@trim
        try {
            rotateBackups(context, folderUri, autoBackup.keep)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Silent: a folder we can't reach is already reported by the auto backup,
            // and a failed cleanup costs nothing but disk space
        }
    }

    // On launch and on every settings change. lastBackupAt is a key on purpose - it changes right after
    // an auto backup was written, so the trim runs again with that file already in the listing.
    // The trim writes no state itself, so there is no loop
    LaunchedEffect(autoBackup.folder, autoBackup.period, autoBackup.keep, autoBackup.lastBackupAt) {
        trimBackupFolder()
    }

    // Result of the system's delete dialog (MediaStore.createDeleteRequest). The file is already gone by now,
    // so this only cleans up after it: queue, caches and every row of ours that pointed at the track
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val id = pendingDeleteId ?: return@rememberLauncherForActivityResult
        pendingDeleteId = null
        // The user pressed Cancel in the system dialog - nothing was deleted
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult

        // Only the service knows originalOrder, hence the custom command (see PlaybackService.onCustomCommand)
        player.forgetTrack(id)
        // No MediaStore re-query: allTracks and everything downstream recompute from rawTracks
        rawTracks = rawTracks.filterNot { it.id == id }
        LyricsCache.remove(id)

        // Read before the row is gone; a file shared with the rest of the album stays (deleteIfUnused)
        val artworkFile = customArtwork.firstOrNull { it.trackId == id }?.fileName
        scope.launch {
            customArtworkDao.remove(id)
            artworkFile?.let { ArtworkStorage.deleteIfUnused(context, customArtworkDao, it) }
            trackOverrideDao.remove(id)
            trackReleaseInfoDao.remove(id)
            userLyricsDao.remove(id)
            lrcLibLyricsDao.remove(id)
            lyricsOffsetDao.remove(id)
            favoriteDao.remove(id)
            playlistDao.removeTrackEverywhere(id)
            showMessage("Deleted")
        }
    }

    val clearLyricsFolder: () -> Unit = {
        lyricsFolder.uri?.let(releaseFolder)
        lyricsFolder.update(null)
    }

    // Display name of the folder; recomputed only when the Uri changes (key of remember).
    // null = not set; a set folder whose name can't be read is shown as unavailable (still clearable)
    // Settings -> "Clear lyrics cache": the table and the memory copy go together, or the app would keep
    // showing what it no longer stores
    val clearLyricsCache: () -> Unit = {
        scope.launch {
            lrcLibLyricsDao.clear()
            LyricsCache.clear()
            showMessage("Lyrics cache cleared")
        }
    }

    val lyricsFolderName = remember(lyricsFolder.uri) {
        lyricsFolder.uri?.let { DocumentFile.fromTreeUri(context, it)?.name ?: "Folder unavailable" }
    }
    val releaseInfo by remember { trackReleaseInfoDao.observeAll() }.collectAsState(initial = emptyList())
    val releaseInfoByTrackId = remember(releaseInfo) { releaseInfo.associateBy { it.trackId } }
    var fetchingInfo by remember { mutableStateOf(false) }

    val onFetchReleaseInfo: (Track) -> Unit = { track ->
        scope.launch {
            fetchingInfo = true
            try {
                val existing = trackReleaseInfoDao.get(track.id)
                var mbid = existing?.releaseGroupMbid

                if (mbid.isNullOrBlank()) {
                    val searchResult = searchCovers(
                        album = track.album.orEmpty().ifBlank { track.title },
                        artist = track.artist,
                        title = track.title,
                    )
                    val candidate = when (searchResult) {
                        is CoverSearchResult.Error -> {
                            showMessage(searchResult.message)
                            return@launch
                        }
                        is CoverSearchResult.Success ->
                            pickAutoCandidates(searchResult.items, searchResult.step).firstOrNull()
                    }
                    if (candidate == null) {
                        showMessage("Nothing found on MusicBrainz")
                        return@launch
                    }
                    mbid = candidate.mbid
                    trackReleaseInfoDao.setMbid(track.id, mbid)
                }

                when (val infoResult = fetchReleaseInfo(mbid)) {
                    is ReleaseInfoResult.Error -> showMessage(infoResult.message)
                    is ReleaseInfoResult.Success -> {
                        val info = infoResult.info
                        trackReleaseInfoDao.set(
                            TrackReleaseInfoEntity(
                                trackId = track.id,
                                releaseGroupMbid = mbid,
                                date = info.date,
                                country = info.country,
                                label = info.label,
                                primaryType = info.primaryType,
                            )
                        )

                        val fetchedGenre = info.genre?.takeIf { it.isNotBlank() }
                        if (tracksById[track.id]?.genre.isNullOrBlank() && fetchedGenre != null) {
                            val currentOverride = trackOverrideDao.get(track.id)
                            val updatedOverride = currentOverride?.copy(genre = fetchedGenre)
                                ?: TrackOverrideEntity(
                                    trackId = track.id,
                                    title = null,
                                    artist = null,
                                    album = null,
                                    genre = fetchedGenre,
                                )
                            // No LyricsCache.remove here: genre takes no part in the LRCLIB search,
                            // and dropping the cache would cost a pointless refetch (same rule as in onEditSave)
                            trackOverrideDao.set(updatedOverride)
                        }
                    }
                }
            } finally {
                fetchingInfo = false
            }
        }
    }
    // "Fetch all" on Now: fills only what the track is missing, never replaces.
    // Cover - only without any (no custom, no embedded / cover.jpg): MusicBrainz search, first confident candidate
    // that really has an image, saved as this track's custom cover. Lyrics - only when not Found / Instrumental:
    // LRCLIB again (e.g. no network last time). One snackbar with the outcome
    val onFetchAll: (Track) -> Unit = { track ->
        scope.launch {
            fetching = true
            // finally - the button never stays disabled, even if something throws
            try {
                // Outcome pieces, joined into one message; += on a MutableList is add()
                val parts = mutableListOf<String>()

                if (track.customArtwork == null && !hasFileArtwork(context, track.uri)) {
                    // Blank album -> the title (for a single they are the same): only the album steps of the
                    // chain auto-save, a match found by song name may sit on a compilation
                    val r = searchCovers(
                        album = track.album.orEmpty().ifBlank { track.title },
                        artist = track.artist,
                        title = track.title,
                    )
                    when (r) {
                        is CoverSearchResult.Error -> parts += r.message
                        is CoverSearchResult.Success -> {
                            var saved = false
                            for (c in pickAutoCandidates(r.items, r.step)) {
                                try {
                                    val name = ArtworkStorage.save(context, coverArtUrl(c.mbid, 500).toUri())
                                    customArtworkDao.setAll(listOf(CustomArtworkEntity(track.id, name)))
                                    trackReleaseInfoDao.setMbid(track.id, c.mbid)
                                    parts += "Cover saved"
                                    saved = true
                                    break
                                } catch (_: IOException) {
                                    // 404 = this group has no image in Cover Art Archive (or the download failed):
                                    // try the next candidate. "_" - the exception itself isn't needed
                                }
                            }
                            if (!saved) {
                                parts += "No cover found"
                            }
                        }
                    }
                }

                // null in the cache = not loaded yet or the last try failed (Error isn't cached)
                val cachedLyrics = LyricsCache.get(track.id)
                if (cachedLyrics !is LyricsResult.Found && cachedLyrics !is LyricsResult.Instrumental) {
                    // refresh = true: skips both caches, so a stored "nothing found" gets another try.
                    // loadLyrics writes the answer into memory and the table itself
                    val result = loadLyrics(track, userLyricsDao, lrcLibLyricsDao, refresh = true)
                    lyricsReload++
                    val lyricsMessage = when (result) {
                        is LyricsResult.Found -> "Lyrics found"
                        LyricsResult.NotFound -> "No lyrics found"
                        is LyricsResult.Error -> result.message
                        // Loading / Instrumental can't come out of fetchLyrics here
                        else -> null
                    }
                    lyricsMessage?.let { parts += it }
                }

                showMessage(if (parts.isEmpty()) "Nothing missing" else parts.joinToString(" · "))
            } finally {
                fetching = false
            }
        }
    }

    // OpenDocument - system file picker; no storage permission needed, the user picks the file.
    // The lambda gets the chosen file's Uri, or null if the dialog was cancelled
    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult

        // Without the library nothing can be matched: every track would count as "not found"
        // and the playlists would be created empty
        if (!libraryLoaded) {
            showMessage("Library is not loaded yet")
            return@rememberLauncherForActivityResult
        }
        if (allTracks.isEmpty()) {
            showMessage("No music on this device")
            return@rememberLauncherForActivityResult
        }

        scope.launch {
            try {
                val artworkDir = ArtworkStorage.dir(context)
                // Reading the file and unpacking the covers is blocking disk work - off the main (UI) thread.
                // A bare .json from an older version is still accepted; readBackupArchive tells the formats apart
                val content = withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openInputStream(uri)
                        ?: error("Can't open file")
                    stream.use { readBackupArchive(it, artworkDir) }
                }

                // rawTracks - file tags, not corrected ones: refs are matched by the tags that are the same on every device
                val result = restoreBackup(
                    content.backup,
                    favoriteDao,
                    playlistDao,
                    userLyricsDao,
                    lyricsOffsetDao,
                    trackOverrideDao,
                    customArtworkDao,
                    artworkDir,
                    rawTracks
                )

                // Images unpacked for tracks this device doesn't have, or for tracks that already had a cover,
                // are referenced by no row - deleteIfUnused removes exactly those and keeps the rest
                for (name in content.extracted) {
                    ArtworkStorage.deleteIfUnused(context, customArtworkDao, name)
                }

                val covers = if (result.covers > 0) ", ${result.covers} covers" else ""
                showMessage(
                    "Restored ${result.playlists} playlists, ${result.matched} tracks, " +
                        "${result.missing} not found" + covers
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Import failed: ${e.message}")
            }
        }
    }
    // CreateDocument - system "Save as" dialog; no storage permission needed, the user picks the place.
    // The lambda gets the chosen file's Uri, or null if the dialog was canceled
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            try {
                // rawTracksById - refs carry the file tags, not corrected ones (see buildBackup)
                val backupFile = buildBackup(
                    favoriteDao, playlistDao, userLyricsDao, lyricsOffsetDao, trackOverrideDao, customArtworkDao,
                    ArtworkStorage.dir(context), rawTracksById
                )
                // Writing the archive is blocking disk work - move it off the main (UI) thread
                withContext(Dispatchers.IO) {
                    val stream = context.contentResolver.openOutputStream(uri, "wt") ?: error("Can't open file")
                    stream.use { writeBackupArchive(it, backupFile, ArtworkStorage.dir(context)) }
                }
                // The export may have landed in the backup folder; the new file is the newest, so it stays.
                // Saved anywhere else, this finds nothing to do
                trimBackupFolder()
                showMessage("Backup saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showMessage("Backup failed: ${e.message}")
            }
        }
    }
    val detailListState = remember(openedList) { LazyListState() }
    // Same auto-scroll as Queue, for the opened playlist / Favorites. Third key: a new list state on every
    // opened list, so opening a playlist re-runs the effect too
    LaunchedEffect(player.currentTrackId, openedTracks, detailListState) {
        val index = openedTracks.indexOfFirst { it.id == player.currentTrackId }
        if (index < 0) return@LaunchedEffect
        // Animate only if the list was already on screen; a just-opened one should simply appear in place
        val wasMeasured = detailListState.layoutInfo.totalItemsCount > 0
        // A fresh LazyListState has no layout yet (viewport height 0, so no center to compute).
        // snapshotFlow turns state reads into a Flow; first { } suspends until the list is measured with items
        snapshotFlow { detailListState.layoutInfo.totalItemsCount }.first { it > 0 }
        detailListState.centerOn(index, animate = wasMeasured && currentTab == Tab.PLAYLISTS)
    }
    // Scaffold - Material screen skeleton with slots (topBar, bottomBar...); innerPadding is the space
    // the bars take, so content isn't drawn under them
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        // Custom look instead of the default full-width Snackbar: a small pill sized to its text.
        // SnackbarHost's trailing lambda is called for each message; data.visuals.message - the text given to showSnackbar.
        // Scaffold places the host above bottomBar and centers it horizontally
        snackbarHost = {
            SnackbarHost(snackbarHostState) { data ->
                // No width modifier - Surface is only as wide as its text, that's what makes it small.
                // RoundedCornerShape(50) - 50 percent of the height, fully round ends (4.dp would be a fixed radius).
                // inverseSurface/inverseOnSurface - same colors the default Snackbar uses (dark bubble in light theme).
                // contentColor - Text inside takes it automatically, no color = needed
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    Text(
                        text = data.visuals.message,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                    )
                }
            }
        },
        // Column - mini player stacked above the navigation bar. Scaffold measures the whole bottomBar,
        // so innerPadding grows by the bar's height automatically and screens need no manual bottom padding.
        // Hidden while the lyrics editor is open: a tab tap would drop edits
        bottomBar = {
            if (lyricsEditorTrackId == null) {
                Column {
                    // Hidden on the "Now" tab: that screen already shows the same controls
                    if (currentTrack != null && currentTab != Tab.NOW_PLAYING) {
                        NowPlayingBar(
                            track = currentTrack,
                            isPlaying = player.isPlaying,
                            onPreviousClick = { player.previous() },
                            onNextClick = { player.next() },
                            onPlayPauseClick = { player.togglePlayPause() },
                            onClick = { currentTab = Tab.NOW_PLAYING },
                            player = player
                        )
                    }
                    // Default height is 80dp. NavigationBar adds the system gesture bar inset inside its own height,
                    // so a plain height(68.dp) would squeeze the icons - add the inset on top.
                    // asPaddingValues() turns insets into dp paddings; calculateBottomPadding() - the bottom one
                    NavigationBar(
                        modifier = Modifier.height(
                            68.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        )
                    ) {
                        // entries - list of all enum values in declaration order (like Enum.GetValues in C#)
                        Tab.entries.forEach { tab ->
                            NavigationBarItem(
                                selected = currentTab == tab,
                                onClick = { currentTab = tab; showSettings = false },
                                // painterResource - loads the vector drawable by its id; Icon tints it with the theme color
                                // (selected/unselected colors come from NavigationBarItem)
                                icon = {
                                    Icon(
                                        painter = painterResource(tab.icon),
                                        contentDescription = tab.label
                                    )
                                },
                                label = null
                            )
                        }
                    }
                }
            }
        }
    ) { innerPadding ->
        Box(modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)) {
            if (lyricsEditorTrack != null) {
                val rawText = when (val r = LyricsCache.get(lyricsEditorTrack.id)) {
                    is LyricsResult.Found -> r.synced ?: r.plain ?: ""
                    else -> ""
                }

                // Bake the offset into the times so the editor shows what is heard. lyricsOffset belongs to
                // the playing track, which is the edited one when the editor opens; after recreation
                // rememberSaveable keeps its own text and ignores initialText
                val offset = lyricsOffset ?: 0L
                val initialText = if (offset != 0L) {
                    editorLinesToText(textToEditorLines(rawText).shifted(offset))
                } else {
                    rawText
                }

                LyricsEditorScreen(
                    track = lyricsEditorTrack,
                    initialText = initialText,
                    player = player,
                    showMessage = showMessage,
                    onClose = { lyricsEditorTrackId = null },
                    lyricsFolderUri = lyricsFolder.uri,
                    // "Replace" in "Use tags from LRCLIB?": same path as the Edit tags dialog
                    // (override row, lyrics cache dropped, the Flow spreads the new tags everywhere)
                    onApplyTags = { title, artist, album ->
                        rawTracksById[lyricsEditorTrack.id]?.let { original ->
                            val override = buildOverride(
                                original = original,
                                title = title,
                                artist = artist,
                                album = album,
                                albumArtist = lyricsEditorTrack.albumArtist ?: "",
                                genre = lyricsEditorTrack.genre ?: "",
                            )
                            onEditSave(original.id, override, true, null)
                            showMessage("Tags updated")
                        }
                    },
                    onSave = onLyricsSave
                )
            }
            // Only the selected tab's screen is in composition; when is exhaustive over the enum, so no else needed
            // Instead of the tab, settings screen can be shown
            else if (showSettings) SettingsScreen(
                onBack = { showSettings = false },
                // Both types offered: the current format is a zip, older backups are plain .json
                onImport = { importLauncher.launch(arrayOf("application/zip", "application/json")) },
                onExport = { exportLauncher.launch(manualBackupFileName(LocalDateTime.now())) },
                themeSettings = themeSettings,
                stats = libraryStats,
                lyricsFolderName = lyricsFolderName,
                // null - no initial location, the picker opens wherever it wants
                onPickLyricsFolder = { folderLauncher.launch(null) },
                onClearLyricsFolder = clearLyricsFolder,
                onClearLyricsCache = clearLyricsCache,
                autoBackup = autoBackup,
                backupFolderName = backupFolderName,
                onPickBackupFolder = { backupFolderLauncher.launch(null) },
                onClearBackupFolder = clearBackupFolder,
            )
            else when (currentTab) {
                Tab.QUEUE -> QueueScreen(
                    player = player,
                    tracks = queueTabTracks,
                    source = queueTabSource,
                    sources = queueSources,
                    onSourceChange = { queueTabSource = it },
                    hasPermission = hasPermission,
                    libraryLoaded = libraryLoaded,
                    // Music exists, but the folder filter hides all of it (tracks = filtered library)
                    filterHidesAll = allTracks.isNotEmpty() && tracks.isEmpty(),
                    onResetFilter = { library.clear() },
                    listState = listState,
                    showMessage = showMessage,
                    onTrackLongClick = { actionTrack = it },
                    onSettingsClick = { showSettings = true }
                )

                Tab.NOW_PLAYING -> NowPlayingScreen(
                    player = player,
                    track = currentTrack,
                    showMessage = showMessage,
                    isFavorite = isCurrentFavorite,
                    offsetMs = lyricsOffset ?: 0L,
                    onOffsetChange = onLyricsOffsetChange,
                    onEditLyrics = { lyricsEditorTrackId = currentTrack?.id },
                    onEditTags = { editTagsTrackId = currentTrack?.id },
                    onShowInfo = { infoTrackId = currentTrack?.id },
                    showLyrics = showLyrics,
                    onToggleLyrics = { showLyrics = !showLyrics },
                    loadLyrics = { t -> loadLyrics(t, userLyricsDao, lrcLibLyricsDao) },
                    background = themeSettings.nowBackground,
                    onToggleFavorite = { currentTrack?.let { toggleFavorite(it.id) } },
                    fetching = fetching,
                    onFetchAll = { currentTrack?.let(onFetchAll) },
                    lyricsReload = lyricsReload,
                )

                Tab.PLAYLISTS -> when (val target = openedList) {
                    null -> PlaylistsScreen(
                        playlists = playlists,
                        favoritesCount = favoritesCount,
                        counts = countsById,
                        onOpen = { openedList = it },
                        onCreate = { name ->
                            scope.launch {
                                val id = playlistDao.createPlaylist(PlaylistEntity(name = name))
                                openedList = PlaylistTarget.Custom(id)
                            }
                        }
                    )

                    else -> PlaylistDetailScreen(
                        title = when (target) {
                            PlaylistTarget.Favorites -> "Favorites"
                            is PlaylistTarget.Custom -> playlists.firstOrNull { it.id == target.id }?.name ?: ""
                        },
                        tracks = openedTracks,
                        source = when (target) {
                            PlaylistTarget.Favorites -> QueueSource.Favorites
                            is PlaylistTarget.Custom -> QueueSource.Playlist(target.id)
                        },
                        player = player,
                        listState = detailListState,
                        onBack = { openedList = null },
                        onDelete = if (target is PlaylistTarget.Custom) {
                            {
                                scope.launch {
                                    playlistDao.deletePlaylist(target.id)
                                    val deleted = QueueSource.Playlist(target.id)
                                    player.forgetSource(deleted)
                                    if (queueTabSource == deleted) {
                                        queueTabSource = QueueSource.Library
                                    }
                                    openedList = null
                                }
                            }
                        } else null,
                        onRemoveTrack = { track ->
                            scope.launch {
                                when (target) {
                                    PlaylistTarget.Favorites -> favoriteDao.remove(track.id)
                                    is PlaylistTarget.Custom -> playlistDao.removeTrack(target.id, track.id)
                                }
                                showMessage("Removed \"${track.title}\"")
                            }
                        },
                        onRename = if (target is PlaylistTarget.Custom) {
                            { newName -> scope.launch { playlistDao.rename(target.id, newName) } }
                        } else null,
                        // when over the sealed interface: every list type is covered, so the result is never null
                        onReorder = when (target) {
                            PlaylistTarget.Favorites -> { ids -> scope.launch { favoriteDao.reorder(ids) } }
                            is PlaylistTarget.Custom -> { ids -> scope.launch { playlistDao.reorder(target.id, ids) } }
                        }
                    )
                }

                Tab.STORAGE -> FoldersScreen(allTracks = allTracks, library = library)
                Tab.DOWNLOADER -> Placeholder("Get")
            }
            actionTrack?.let { track ->
                TrackActionsDialog(
                    track = track,
                    isFavorite = track.id in favoriteIds,
                    playlists = playlists,
                    onToggleFavorite = {
                        toggleFavorite(track.id)
                        actionTrack = null
                    },
                    onAddTo = { playlist ->
                        actionTrack = null
                        scope.launch {
                            val added = playlistDao.addTrack(playlist.id, track.id)
                            showMessage(if (added) "Added to ${playlist.name}" else "Already in ${playlist.name}")
                        }
                    },
                    onEditTags = {
                        actionTrack = null
                        editTagsTrackId = track.id
                    },
                    onInfo = {
                        actionTrack = null
                        infoTrackId = track.id
                    },
                    onDelete = {
                        pendingDeleteId = track.id
                        actionTrack = null
                        // The system asks for confirmation itself and names the file, so no dialog of our own
                        val request = MediaStore.createDeleteRequest(context.contentResolver, listOf(track.uri))
                        deleteLauncher.launch(IntentSenderRequest.Builder(request).build())
                    },
                    onDismiss = { actionTrack = null },
                )
            }
            // Local copy: editTagsTrackId is a delegated var, smart cast doesn't work on it.
            // Shown only while both versions of the track exist (the library may still be loading after recreation)
            val tagEditId = editTagsTrackId
            val originalTrack = tagEditId?.let { rawTracksById[it] }
            val currentTrackForEdit = tagEditId?.let { tracksById[it] }
            if (tagEditId != null && originalTrack != null && currentTrackForEdit != null) {
                EditTagsDialog(
                    original = originalTrack,
                    current = currentTrackForEdit,
                    hasOverride = overrides.any { it.trackId == tagEditId },
                    // For the "Apply to whole album (N tracks)" checkbox
                    albumSize = allTracks.sameAlbum(currentTrackForEdit).size,
                    onSave = { o, changed, cover -> onEditSave(tagEditId, o, changed, cover) },
                    onDismiss = { editTagsTrackId = null },
                )
            }
            // Read-only window with the file's tags; ?.let twice - the id may point at a track the library
            // hasn't loaded back yet (activity recreated), then there is simply nothing to show
            infoTrackId?.let { id -> tracksById[id] }?.let { track ->
                TrackInfoDialog(
                    track = track,
                    info = releaseInfoByTrackId[track.id],
                    fetching = fetchingInfo,
                    onFetch = { onFetchReleaseInfo(track) },
                    onDismiss = { infoTrackId = null },
                )
            }
        }
    }
}

// Temporary screen for tabs that aren't implemented yet
@Composable
private fun Placeholder(name: String) {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Text("$name - in development")
    }
}
