package io.github.ginchanyo.yorozuya

import android.app.PendingIntent
import android.content.ContentUris
import android.content.Intent
import android.content.SharedPreferences
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.core.content.edit
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import androidx.media3.session.CacheBitmapLoader
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

// MediaSessionService - ready template made by Google, that calls foreground-service and draws notification with buttons
// MediaSession - wrapper above player, that makes it accessible from outside: in system, via notification bar, using Bluetooth control and etc
// Method onGetSession answers the question "Which session to give to this client"
// Media3 marks some APIs as @UnstableApi (may change in future versions); opt in for the whole class
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    // lateinit - promise to compiler that value will exist, but not now, later in onCreate
    private lateinit var prefs: SharedPreferences
    private lateinit var bitmapLoader: TrackBitmapLoader

    // companion object - analog to "static" from C#
    companion object {
        // const val - compile-time constant (like C# const); only primitives and String allowed
        // PREFS_NAME is the name of the SharedPreferences file, KEY_* are keys inside it
        private const val PREFS_NAME = "playback_state"
        private const val KEY_QUEUE = "queue"
        private const val KEY_INDEX = "index"
        private const val KEY_POSITION = "position"
        private const val KEY_SHUFFLE = "shuffle"
        private const val KEY_ORIGINAL = "original"
        private const val KEY_REPEAT = "repeat"

        // Public (no "private"): PlayerState sends this command, so both sides share one spelling
        const val CMD_PAUSE_AT_END = "SET_PAUSE_AT_END"
        const val ARG_ENABLED = "enabled"
        const val CMD_FORGET_TRACK = "FORGET_TRACK"
        const val ARG_TRACK_ID = "trackId"
    }

    // 0 until n - range 0...n-1 (n excluded); map -> LINQ Select; result e.g. "12,57,103"
    private fun readItems(p: Player): List<MediaItem> = (0 until p.mediaItemCount).map { p.getMediaItemAt(it) }

    private fun idsToItems(text: String?): List<MediaItem> {
        if (text.isNullOrEmpty()) return emptyList()
        // Base URI of all audio files; id appended to it gives URI of one concrete track
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        // mapNotNull - map, but drops nulls; toLongOrNull() returns null for broken text instead of throwing,
        // and ?.let runs the block only when the value isn't null
        return text.split(",").mapNotNull { idText ->
            idText.toLongOrNull()?.let { id ->
                MediaItem.Builder()
                    .setUri(ContentUris.withAppendedId(collection, id))
                    .setMediaId(id.toString())
                    .build()
            }
        }
    }

    private fun shuffledWithFirst(items: List<MediaItem>, firstIndex: Int): List<MediaItem> {
        val currentItem = items[firstIndex]
        val otherItems = items.filterIndexed { index, _ -> index != firstIndex }.shuffled()
        return listOf(currentItem) + otherItems
    }

    private fun enableShuffle(p: Player) {
        if (p.mediaItemCount == 0) return
        originalOrder = readItems(p)
        val curIndex = p.currentMediaItemIndex
        replaceAround(p, shuffledWithFirst(originalOrder, curIndex), 0)
    }

    private fun disableShuffle(player: Player) {
        val currentMediaId = player.currentMediaItem?.mediaId ?: return
        val targetIndex = originalOrder.indexOfFirst { it.mediaId == currentMediaId }

        if (targetIndex == -1) {
            originalOrder = emptyList()
            return
        }

        replaceAround(player, originalOrder, targetIndex)
        originalOrder = emptyList()
    }

    // Makes the queue equal to newOrder without touching the playing item,
    // So playback isn't interrupted. newOrder[newIndex] must be the current item
    private fun replaceAround(p: Player, newOrder: List<MediaItem>, newIndex: Int) {
        val cur = p.currentMediaItemIndex

        // Remove everything after current first: removing "before" would shift cur
        p.removeMediaItems(cur + 1, p.mediaItemCount)
        p.removeMediaItems(0, cur)
        // Now the queue holds only the current item, at index 0

        // Items that go before current: newOrder[0 until newIndex]
        p.addMediaItems(0, newOrder.subList(0, newIndex))
        // Items that go after the current: newOrder[newIndex+1 until end]
        p.addMediaItems(newOrder.subList(newIndex + 1, newOrder.size))
    }

    // Saves queue (as MediaStore ids), current track index and position, so playback can resume after restart
    private fun saveState() {
        // "?: return" (Elvis operator) - if session is already null, there is nothing to save, exit the function
        val player = mediaSession?.player ?: return
        if (player.mediaItemCount == 0) return
        val ids = readItems(player).joinToString(",") { it.mediaId }
        val originalIds = originalOrder.joinToString(",") { it.mediaId }

        // edit { } - core-ktx: opens a batch of changes, runs the block, then writes them to disk
        // asynchronously with apply() (edit(commit = true) { } would block)
        prefs.edit {
            putString(KEY_QUEUE, ids)
            putInt(KEY_INDEX, player.currentMediaItemIndex)
            putLong(KEY_POSITION, player.currentPosition)
            putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)
            putString(KEY_ORIGINAL, originalIds)
            putInt(KEY_REPEAT, player.repeatMode)
        }
    }

    // Rebuilds the saved queue and puts player at saved track/position, paused (prepare without play)
    private fun restoreState(player: Player) {
        // null is the default value if key doesn't exist yet (first launch)
        val saved = prefs.getString(KEY_QUEUE, null)

        player.shuffleModeEnabled = prefs.getBoolean(KEY_SHUFFLE, false)
        player.repeatMode = prefs.getInt(KEY_REPEAT, Player.REPEAT_MODE_OFF)

        val items = idsToItems(saved)
        if (items.isEmpty()) return

        player.setMediaItems(items, prefs.getInt(KEY_INDEX, 0), prefs.getLong(KEY_POSITION, 0L))
        originalOrder = idsToItems(prefs.getString(KEY_ORIGINAL, null))
        player.prepare()
    }

    // Custom command for the "Close" button. Its name (customAction) is how we recognize it in onCustomCommand
    private val stopCommand = SessionCommand("ACTION_STOP", Bundle.EMPTY)
    // Lyrics editor: pause at the end of the current track instead of moving to the next one
    private val pauseAtEndCommand = SessionCommand(CMD_PAUSE_AT_END, Bundle.EMPTY)
    // Removes a forgotten/deleted track from the live queue, shuffle history, and persisted prefs
    private val forgetTrackCommand = SessionCommand(CMD_FORGET_TRACK, Bundle.EMPTY)
    private lateinit var player: ExoPlayer
    private var mediaSession: MediaSession? = null

    // Keeps users' track order to restore after turning off shuffle
    private var originalOrder: List<MediaItem> = emptyList()

    // Handler bound to the main thread's message queue
    private val mainHandler = Handler(Looper.getMainLooper())
    // Coroutines of the service. Main: the player may be touched only from the main thread (loadTracks moves
    // its own heavy part to IO). SupervisorJob: one failed coroutine doesn't cancel the others.
    // Cancelled in onDestroy, so nothing wakes up later and touches the released player
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    // Queue item -> the same item with up-to-date metadata (file tags + user corrections).
    // Unchanged items are returned as the same object: MediaItem compares by content, and the app builds its
    // queue with the same toMediaItem(), so "filled != items" stays false when nothing changed.
    // A track missing from the library (file gone, or added after the service started) stays as it is
    private fun withMetadata(item: MediaItem, byId: Map<String, Track>): MediaItem {
        // "?: return" - return is an expression in Kotlin, so it can be the right side of the Elvis operator
        val fresh = byId[item.mediaId]?.toMediaItem() ?: return item
        return if (fresh == item) item else fresh
    }

    // Keeps the queue's metadata (tags and custom artwork) in sync with the library, user tag corrections
    // (track_overrides), and custom cover assignments (custom_artwork): the first emission fills metadata into a
    // queue restored from ids, and every later emission applies tag or cover changes.
    // Same uri -> ExoPlayer updates the items in place, playback continues.
    // Runs for the whole life of the service; serviceScope.cancel() in onDestroy stops the collect loop.
    // Known limit: the library is loaded once, at service start
    private fun syncMetadata() {
        serviceScope.launch {
            // Heavy MediaStore query - once; each emission below only merges in memory
            val library = loadTracks(this@PlaybackService)
            val db = YorozuyaDatabase.get(this@PlaybackService)
            val artworkDir = ArtworkStorage.dir(this@PlaybackService)
            // combine emits whenever any of the flows changes, passing the latest value from each
            combine(
                db.trackOverrideDao().observeAll(),
                db.customArtworkDao().observeAll(),
                db.hiddenArtworkDao().observeIds(),
            ) { overrides, artwork, hidden ->
                // Triple - Pair with a third slot: all three lists travel as one value
                Triple(overrides, artwork, hidden)
            // collect - suspend loop over the Flow's values (C# "await foreach"); never ends by itself.
            // (overrides, artwork, hidden) - destructuring: the Triple unpacked into variables, like a C# tuple
            }.collect { (overrides, artwork, hidden) ->
                // associateBy - list -> map by key (LINQ ToDictionary); key is a String like mediaId
                val byId = library
                    .withOverrides(overrides)
                    .withCustomArtwork(artwork, artworkDir)
                    .withHiddenArtwork(hidden)
                    .associateBy { it.id.toString() }
                // Read the queue only now: it may have changed since the last emission
                val items = readItems(player)
                val filled = items.map { withMetadata(it, byId) }
                // One call = one queue update for the UI and the notification, not one per item.
                // Nothing changed -> no update at all
                if (filled != items) player.replaceMediaItems(0, items.size, filled)
                // The order before shuffle too, or turning shuffle off would bring the old metadata back
                originalOrder = originalOrder.map { withMetadata(it, byId) }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val audioAttributes = AudioAttributes.Builder()
            //  C.USAGE_MEDIA + AUDIO_CONTENT_TYPE_MUSIC tell the system this is music.
            //  Android uses that for volume routing and for how other audio
            //  (navigation prompts, notifications) gets mixed with yours.
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /*  handleAudioFocus = */ true)
            //  handleAudioFocus = true makes ExoPlayer manage audio focus for you.
            // It pauses on a phone call and lowers or pauses your music when another app plays.
            .setHandleAudioBecomingNoisy(true)
            // setHandleAudioBecomingNoisy(true) pauses playback when headphones are unplugged or Bluetooth disconnects.
            // Without it, the music would suddenly come out of the speaker.
            .build()
        player = exoPlayer

        // Exoplayer always plays by list order, and shuffle is done by hand, manually replacing queue. Otherwise, there will be double shuffle
        exoPlayer.setShuffleOrder(ShuffleOrder.UnshuffledShuffleOrder(0))

        // Intent - "message" describing what to open: here MainActivity
        val intent = Intent(this, MainActivity::class.java)

        // PendingIntent - Intent wrapped so the system (notification) can fire it later on our behalf
        // FLAG_IMMUTABLE is required since Android 12; FLAG_UPDATE_CURRENT reuses existing one, updating its data
        // "or" - bitwise OR in Kotlin (| in C#)
        val pendingIntent: PendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Notification button: stop icon + label; pressing it sends stopCommand to the session
        val stopButton = CommandButton.Builder(CommandButton.ICON_STOP)
            .setDisplayName("Close")
            .setSessionCommand(stopCommand)
            .build()

        bitmapLoader = TrackBitmapLoader(this)

        mediaSession = MediaSession.Builder(this, exoPlayer)
            // Callback decides which commands controllers may use and handles custom ones
            .setCallback(CallBack())
            // Extra buttons shown in the media notification
            .setMediaButtonPreferences(ImmutableList.of(stopButton))
            // What opens when user taps the notification
            .setSessionActivity(pendingIntent)
            // Cache recent artwork so notification updates don't re-decode thumbnails repeatedly
            .setBitmapLoader(CacheBitmapLoader(bitmapLoader))
            .build()

        // No notification for a stopped (IDLE) player: Close only stops, the queue stays.
        // A paused player is READY, so it keeps its notification
        setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)
        // SharedPreferences - small key-value storage in a private XML file; MODE_PRIVATE - only our app can read it
        prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        // This call must be before listener, otherwise the listener would receive the restored shuffle-on event, reshuffle the restored queue and overwrite originalOrder
        restoreState(exoPlayer)
        // object : Player.Listener { } - anonymous object implementing interface (like anonymous class in Java)
        // Save on track change and on play/pause, so position is fresh even if process gets killed
        exoPlayer.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                saveState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                saveState()
            }

            override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
                mainHandler.post {
                    if (exoPlayer.shuffleModeEnabled) {
                        enableShuffle(exoPlayer)
                    } else {
                        disableShuffle(exoPlayer)
                    }
                    saveState()
                }
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                saveState()
            }

            // queue finished → park on the first track, paused, so any play button (app, notification, headset) restarts the queue
            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_ENDED) return
                // Lyrics editor session: the edited track must stay, not jump to the first one
                if (exoPlayer.pauseAtEndOfMediaItems) return
                mainHandler.post {
                    if (exoPlayer.playbackState != Player.STATE_ENDED) return@post
                    // playWhenReady is still true after the end: without pause() the seek would start playback right away
                    exoPlayer.pause()
                    exoPlayer.seekTo(0, 0L)
                }
            }
        })
        // After restoreState and the listener: fills the restored queue, then follows tag corrections
        syncMetadata()
    }

    // inner class - nested class that holds reference to outer PlaybackService, so it can use stopCommand and stopSelf()
    // (plain nested class in Kotlin is like static nested class in C#, without access to outer instance)
    private inner class CallBack : MediaSession.Callback {
        // Called when a controller (our UI, notification, Bluetooth) connects: decide what it's allowed to do
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo
        ): MediaSession.ConnectionResult {
            // Our custom commands (Close, pause-at-end, forget track) only for trusted controllers:
            // our own app (UI + notification), the system UI, notification listeners. Other apps get
            // the default session commands; without adding ours, the session rejects those calls
            val commands = if (controller.isTrusted) {
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
                    .buildUpon()
                    .add(stopCommand)
                    .add(pauseAtEndCommand)
                    .add(forgetTrackCommand)
                    .build()
            } else {
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS
            }
            // Player commands (play/pause/skip/seek) for every controller: pausing from a watch or a remote
            // app is expected. Not AcceptedResultBuilder(session, controller): it would give untrusted
            // controllers read-only player commands, so they could see the track but not pause or skip
            return MediaSession.ConnectionResult.AcceptedResultBuilder()
                .setAvailablePlayerCommands(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
                .setAvailableSessionCommands(commands)
                .build()
        }

        // Called when a custom (non-standard) command arrives, e.g. our "Close" button
        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                stopCommand.customAction -> {
                    // Stop playback (IDLE hides the notification, the queue stays for the app), then ask the
                    // service to shut down - it only goes once no controller is bound (the app's UI keeps it alive)
                    session.player.stop()
                    stopSelf()
                    // Result must be a ListenableFuture; Futures.immediateFuture wraps an already-ready value
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                pauseAtEndCommand.customAction -> {
                    val enabled = args.getBoolean(ARG_ENABLED, false)
                    player.pauseAtEndOfMediaItems = enabled
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                forgetTrackCommand.customAction -> {
                    val id = args.getLong(ARG_TRACK_ID, -1L)
                    val mediaId = id.toString()
                    val index = readItems(session.player).indexOfFirst { it.mediaId == mediaId }
                    if (index >= 0) {
                        session.player.removeMediaItem(index)
                    }
                    originalOrder = originalOrder.filterNot { it.mediaId == mediaId }
                    if (session.player.mediaItemCount == 0) {
                        prefs.edit {
                            remove(KEY_QUEUE)
                            remove(KEY_ORIGINAL)
                        }
                    } else {
                        saveState()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            // Unknown command - let default implementation handle it (it answers "not supported")
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            if (!mediaSession.player.shuffleModeEnabled) {
                return super.onSetMediaItems(
                    mediaSession,
                    controller,
                    mediaItems,
                    startIndex,
                    startPositionMs
                )
            }
            val first = if (startIndex in mediaItems.indices) startIndex else 0
            originalOrder = mediaItems.toList()
            return super.onSetMediaItems(
                mediaSession,
                controller,
                shuffledWithFirst(mediaItems, first),
                0,
                startPositionMs
            )
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        serviceScope.cancel()
        // Last save before the player is released (after release it can't be read anymore)
        saveState()
        // "run" yet another scope function like "let" but in it object becomes "this", that's why I'm writing plain
        // player and release() without prefix
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        bitmapLoader.release()
        super.onDestroy()
    }
}
