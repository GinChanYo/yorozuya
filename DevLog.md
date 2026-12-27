# Yorozuya DevLog

What was added or changed, what it does and how it works. Newest entries at the bottom.

---

## 2026-11-09 — Project setup

### Added
- **Compose project scaffold** with package `io.github.ginchanyo.yorozuya` (Kotlin + Jetpack Compose, AGP 9, Gradle version catalog in `gradle/libs.versions.toml`).
- **DECISIONS.md** records the stack (Media3, Room, Coil 3, youtubedl-android, LRCLIB, MusicBrainz), key decisions (yt-dlp over NewPipeExtractor, ACTION_SEND intent over WebView, Room override table instead of rewriting tags, album art search order, GPLv3) and the scope of version 0.1.
- `CLAUDE.md` was briefly removed from git tracking, then re-added on 2026-11-10. It stays tracked.

---

## 2026-11-10 — Reading music from the device and showing it as a list

### Added: `Track.kt` (data model)
```kotlin
data class Track(val id: Long, val uri: Uri, val title: String,
                 val artist: String?, val album: String?, val duration: Long)
```
- **What it is:** one audio file found on the phone.
- **`data class`:** Kotlin generates `equals()`, `hashCode()`, `toString()` and `copy()` automatically, which suits a class that only holds values.
- **All fields are `val` (immutable).** To change something, create a modified copy with `track.copy(title = "...")`. This fits the plan to store corrections in Room instead of changing the original.
- **`String?`** means the value may be null (artist and album are often missing). `title` is non-null because the loader supplies a fallback.
- **`Uri`** is the address of a resource, like a URL but broader: it can point to anything inside the system. Since Android 10, apps don't get direct file paths like `/storage/.../music.mp3`. The system hands out a `Uri` instead and checks permissions whenever content is read through it.

### Added: `TrackLoader.kt`, the `loadTracks(context)` function
Queries the system's media database and returns `List<Track>`.

**How it works (analogy with SQL):**
| MediaStore query part | SQL analog | Value used |
|---|---|---|
| `collection` (Uri) | table name | `MediaStore.Audio.Media.getContentUri(VOLUME_EXTERNAL)` |
| `projection` | `SELECT` columns | `_ID, TITLE, ARTIST, ALBUM, DURATION` |
| `selection` | `WHERE` | `IS_MUSIC != 0` (filters out ringtones, alarms, notification sounds) |
| `sortOrder` | `ORDER BY` | `TITLE ASC` |

- **MediaStore** is the system's own database of media files, and it can be treated as an SQL table.
- **Context** is the app's access point to the Android system: resources, system services, permission checks, and here the `ContentResolver`. `MainActivity` is itself a Context.
- **ContentResolver** is the middleman. An app can't touch another app's files directly. It asks the ContentResolver, which forwards the request to a **ContentProvider** (MediaStore is the system one). `contentResolver.query(...)` literally means "System, run this query on the audio table and give me a cursor." The same mechanism is used for contacts, calendar, etc.
- **Cursor** iterates over the result rows. `getColumnIndexOrThrow` finds each column's index once, then `while (cursor.moveToNext())` reads row by row.
- **`?.use { }`:** `query` may return null, and `?.` skips the block in that case. `use` closes the cursor automatically afterwards, like `using` in C# or RAII in C++.
- **Track Uri** is built with `ContentUris.withAppendedId(collection, id)` and is the "address" of the specific song, later used for playback.
- **Null safety:** `cursor.getString()` comes from Java, so Kotlin can't know whether it returns null. The title uses `?: "Unknown Name"` (the Elvis operator, "if null, use this") to avoid a crash on files without a title.

### Changed: `AndroidManifest.xml`
- Added `<uses-permission android:name="android.permission.READ_MEDIA_AUDIO" />`.
- This is a *dangerous* permission. Declaring it is required but not sufficient: the user must also grant it at runtime (see `QueueScreen` below).

### Changed: `app/build.gradle.kts`
- `minSdk` changed from 24 to **33**, matching DECISIONS.md. `READ_MEDIA_AUDIO` only exists since API 33, so older versions would need different permission code.

### Changed: `MainActivity.kt` (track list UI with runtime permission request)
The template `Greeting` was replaced by real screens:

- **`MainActivity.onCreate`** enables edge-to-edge, then `setContent { YorozuyaTheme { Scaffold { TrackScreen(...) } } }`. `innerPadding` from `Scaffold` keeps content clear of the system bars.

- **`@Composable`:** a function that *describes* what the screen should look like. It doesn't build it imperatively. When data changes, Compose calls the function again; this is **recomposition**.

- **`QueueScreen`** holds the permission logic and state:
  - `LocalContext.current` gets the Context inside a composable.
  - **State that survives recomposition:** a plain `var tracks = emptyList<Track>()` would be recreated (and lost) on every recomposition. `remember { ... }` keeps the value between calls.
  - **`mutableStateOf`** makes a value observable. Assigning a new value makes Compose redraw the places that read it, with no manual `updateUI()` needed.
  - **`by` (property delegation)** lets you write `tracks` instead of `tracks.value`. Pattern to remember: `var x by remember { mutableStateOf(...) }`. It needs both `getValue` and `setValue` imported from `androidx.compose.runtime`.
  - `hasPermission` starts from `ContextCompat.checkSelfPermission(...) == PERMISSION_GRANTED`.
  - **`rememberLauncherForActivityResult(RequestPermission())`** registers the system permission dialog. Its callback `{ granted -> hasPermission = granted }` updates state, which triggers recomposition.
  - **`LaunchedEffect`** is for actions that should run once, not on every redraw. Calling `launcher.launch(...)` directly in the body would show the dialog endlessly. The argument is a key:
    - `LaunchedEffect(Unit)` runs once when the screen appears and asks for permission if it isn't granted yet.
    - `LaunchedEffect(hasPermission)` runs again every time `hasPermission` changes, so tracks are loaded right after the user taps "Allow".
  - The UI shows `TrackList` if permission is granted, otherwise the text "Access to media on device is required".

- **`TrackList`** is a `LazyColumn` with `items(tracks)`. Like `RecyclerView`, it only composes the rows currently visible on screen, so large libraries stay fast.

- **`TrackRow`** is a `Column` with the title (`bodyLarge`, one line) and the artist (`bodySmall`, fallback "Unknown artist").

**Flow:** app start → `QueueScreen` checks permission → if missing, the dialog is shown → user allows → `hasPermission = true` → recomposition → `LaunchedEffect(hasPermission)` calls `loadTracks` → `tracks` updated → recomposition → list appears.

### Known issues / next steps
- `loadTracks` runs on the main thread (`LaunchedEffect` runs on the main dispatcher). Fine for now; for large libraries, move it to `Dispatchers.IO` (`withContext(Dispatchers.IO) { loadTracks(context) }`).
- Unused imports `Log` and `Preview` are left in `MainActivity.kt`.
- If the user denies permission, there's no way to ask again from the UI yet (e.g. a "Grant access" button).
- Next per 0.1 scope: playback with Media3, background service with notification, queue, shuffle.

---

## 2026-11-10 (later) — Playback on tap with ExoPlayer

### Added: Media3 ExoPlayer dependency
- `gradle/libs.versions.toml`: version `media3 = "1.11.0"`, library `androidx-media3-exoplayer`.
- `app/build.gradle.kts`: `implementation(libs.androidx.media3.exoplayer)`.
- In the version catalog, dashes in the alias become dots in Gradle code: `androidx-media3-exoplayer` → `libs.androidx.media3.exoplayer`.

### Changed: `MainActivity.kt`, tap a track to play / pause it

**New state in `QueueScreen`:**
- `val player = remember { ExoPlayer.Builder(context).build() }` creates the player once. `remember` keeps the same instance across recompositions, so a new player isn't built on every redraw.
- `var currentTrackId by remember { mutableStateOf<Long?>(null) }` is the id of the loaded track, or `null` if nothing has been played yet.
- `var isPlaying by remember { mutableStateOf(false) }` mirrors the player's play/pause state for the UI.

**`DisposableEffect(player)`, the sibling of `LaunchedEffect` with cleanup:**
- The body runs once and registers a `Player.Listener`. Its `onIsPlayingChanged(playing)` writes into `isPlaying`, so the UI updates whenever the player starts, pauses or finishes.
- `object : Player.Listener { override fun ... }` is an *object expression*: an anonymous class implementing an interface, like an anonymous class in Java or an inline interface implementation in C#.
- The `onDispose { }` block runs when the screen leaves composition. It removes the listener and calls `player.release()`. The player holds an audio decoder, which is a limited system resource. Without releasing it, sound keeps playing after the screen closes and the decoders eventually run out (a leak). Rule: anything that must be closed is closed in `DisposableEffect`.

**Click logic (`onTrackClick` passed to `TrackList`):**
```kotlin
if (track.id == currentTrackId) {
    if (player.isPlaying) player.pause() else player.play()   // same track: toggle
} else {
    player.setMediaItem(MediaItem.fromUri(track.uri))          // new track
    player.prepare()
    player.play()
    currentTrackId = track.id
}
```
- `MediaItem.fromUri(track.uri)` hands the player the content Uri from MediaStore. ExoPlayer reads it through the ContentResolver, so the permission check still applies.
- `prepare()` makes the player start loading and decoding. `play()` starts as soon as it's ready.
- **Bug fixed during development:** `currentTrackId = track.id` was missing at first. The id stayed `null`, so the comparison was always `false`: a second tap restarted the song instead of pausing it, and the highlight never appeared. Lesson: the player's internal state and the Compose state are separate. The UI only knows what you put into state yourself.

**State hoisting (passing state down, events up):**
- `QueueScreen` owns the state and the player. `TrackList` and `TrackRow` only receive values (`currentTrackId`, `isPlaying`) and a callback (`onTrackClick: (Track) -> Unit`, a function type: takes a `Track`, returns nothing).
- `TrackList` turns it into a per-row `onClick = { onTrackClick(track) }` and computes `isCurrent = track.id == currentTrackId`.

**`TrackRow` visuals:**
- `Modifier.fillMaxWidth().clickable(onClick).padding(...)`. Modifier order matters: `clickable` is placed before `padding`, so the whole row including the padding is tappable.
- The current track's title uses `MaterialTheme.colorScheme.primary`, the others `onSurface`.
- The title gets a `▶ ` prefix while the current track is playing.

**Flow:** tap a row → `onTrackClick(track)` → new track: set item, prepare, play, `currentTrackId` updated / same track: pause or resume → the player fires `onIsPlayingChanged` → `isPlaying` updated → recomposition → highlight and ▶ redrawn.

### Known issues / next steps
- **Tapping a track that finished playing does nothing.** After the end, the player is in `STATE_ENDED`, and `play()` doesn't restart from the beginning. Fix: `player.seekTo(0)` before `play()` when `player.playbackState == Player.STATE_ENDED`.
- **Rotating the screen stops playback.** Rotation recreates the Activity, `onDispose` releases the player, and `remember` state (`tracks`, `currentTrackId`) is lost. This is solved properly by moving the player into a Media3 `MediaSessionService`, which is also what background playback needs.
- No background playback or notification yet: playback is tied to the screen.
- From before: `loadTracks` still runs on the main thread, and the unused imports `Log` and `Preview` are still there.
- Next per 0.1 scope: background service with notification (`MediaSessionService`), queue, shuffle.

---

## 2026-11-11 — Queue (whole list as playlist) and shuffle

### Changed: `MainActivity.kt`, tapping a track now queues the whole list

**Before:** `setMediaItem(...)` loaded one song. When it ended, playback stopped.
**Now:** the whole track list becomes the player's queue, starting at the tapped track:
```kotlin
val index = tracks.indexOf(track)
player.setMediaItems(tracks.map { MediaItem.fromUri(it.uri) }, index, 0L)
player.prepare()
player.play()
```
- `tracks.map { ... }` turns the list of `Track` into a list of `MediaItem`, the same as `Select` in LINQ.
- `it` is the implicit name of a lambda's parameter when it has exactly one.
- `setMediaItems(items, startIndex, startPositionMs)`: `index` says which item to start from, and `0L` is the position in milliseconds inside it (`L` makes it a `Long` literal).
- After the current song ends, ExoPlayer moves to the next item in the queue on its own.

### Added: tracking the current song via `onMediaItemTransition`
Since the player now switches songs by itself, the UI must learn about it. A second callback was added to the existing `Player.Listener`:
```kotlin
override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
    currentTrackId = player.currentMediaItemIndex
        .let { tracks.getOrNull(it) }
        ?.id
}
```
- Reading the chain: take the index of the current item → get the track at that index (or `null` if out of range) → get its `id` (or `null`).
- `let { }` takes the value, passes it into the block as `it`, and returns the block's result. It's handy for continuing a chain.
- `getOrNull(i)` is a safe index: it returns `null` instead of throwing `IndexOutOfBoundsException`.
- `?.id` (safe call) reads `.id` only if the left side isn't `null`, otherwise the whole expression is `null`.
- This works with shuffle too: shuffle changes the playback *order*, not the item *indices*, so `currentMediaItemIndex` still matches the position in `tracks`.
- The listener is created once, yet still sees the newest `tracks`: because of `by`, every read of `tracks` is actually `tracks.value`, read at the moment the callback fires.
- `currentTrackId = track.id` in the click handler is now redundant (the transition callback also fires when playback starts), but harmless.

### Added: shuffle toggle
- New state `var shuffleEnabled by remember { mutableStateOf(false) }`.
- A `TextButton` above the list flips it and passes it to the player: `player.shuffleModeEnabled = shuffleEnabled`. In Kotlin, Java getter/setter pairs (`setShuffleModeEnabled`) look like properties.
- The label is computed from state: `if (shuffleEnabled) "Shuffle: on" else "Shuffle: off"`. `if` is an expression in Kotlin and returns a value, like the ternary `?:` in C++/C#.
- The button and the list are wrapped in a `Column`, so they're stacked vertically.

### Bug fixed during development: `Unresolved reference 'tracks'`
- The new listener used `tracks`, but `var tracks` was declared lower in the function. **A local variable exists only from its declaration line onward** (as in C++/C#). Class members can be declared in any order, local variables can't.
- The other errors ("Cannot infer type for type parameter 'R'", "Unresolved reference 'id'") were knock-on effects of the first one.
- Fix: `var tracks` moved up next to the other state, above `DisposableEffect`.

**Flow:** tap a row → queue = all tracks, start at the tapped one → song ends → the player moves to the next (or a random one if shuffle is on) → `onMediaItemTransition` → `currentTrackId` updated → recomposition → highlight moves to the new row.

### Known issues / next steps
- **Padding is applied twice:** both `Column(modifier = modifier)` and the `TrackList(..., modifier = modifier)` inside it receive the Scaffold `innerPadding`. Remove `modifier = modifier` from `TrackList`. Rule: a composable's `modifier` parameter goes only to its outermost element.
- After the **last** track in the queue ends, the player is in `STATE_ENDED`, and tapping that track does nothing (needs `seekTo(0)`).
- Rotating the screen still stops playback and resets state (fixed later by `MediaSessionService`).
- No background playback or notification yet.
- `loadTracks` still on the main thread; the unused imports `Log` and `Preview` remain.
- Next per 0.1 scope: background service with notification (`MediaSessionService`). Queue and shuffle are now done in basic form.

---

## 2026-11-11 (later) — Playback moved into `MediaSessionService`, UI controls it via `MediaController`

### Why
Until now the `ExoPlayer` lived inside `QueueScreen`. Playback was tied to the screen: closing the app or rotating the device released the player. Android's way to keep audio running without the UI is a **Service**, a component with no screen whose lifetime is separate from the Activity. Media3 provides a ready-made one: `MediaSessionService`.

New architecture:
```
MainActivity / TrackScreen  ──MediaController──▶  MediaSession  ──▶  ExoPlayer
        (UI, sends commands)                     (inside PlaybackService)
```

### Added: Media3 Session dependency
- `gradle/libs.versions.toml`: `androidx-media3-session = { group = "androidx.media3", name = "media3-session", version.ref = "media3" }`.
- `app/build.gradle.kts`: `implementation(libs.androidx.media3.session)`.
- **Bugs fixed during development (sync error):**
  1. The alias was first `androidx-media-session`, which becomes `libs.androidx.media.session`. The build file asked for `libs.androidx.media3.session`, which didn't exist. The alias in the toml and the accessor in the build file must match (dashes become dots).
  2. The group was `androidx.media` (the old legacy library). Every Media3 module uses group `androidx.media3`. With the wrong group, Gradle can't download the library, so **every** line using its classes turns red, even if the code is correct.
  - Lesson: when nearly everything from one library is red, check the Gradle setup first. Library coordinates are `group:name:version`; compare new entries with ones that already work.
- To re-sync: "Sync Now" banner, the elephant icon, or File → Sync Project with Gradle Files (Ctrl+Shift+O).

### Added: `PlaybackService.kt`
```kotlin
class PlaybackService : MediaSessionService() {
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this).build()
        mediaSession = MediaSession.Builder(this, player).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        mediaSession

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
```
- **`MediaSessionService`** is a Service that owns a `MediaSession`. When playback starts, Media3 turns it into a *foreground service* and shows the media notification (play/pause, next) automatically.
- **`onCreate()`** runs once when the system starts the service. The `ExoPlayer` is created here now, not in the UI. `this` (the Service) is a Context, just like an Activity.
- **`MediaSession`** wraps the player and exposes it to the outside world: our UI, the notification, Bluetooth headset buttons, lock screen, Android Auto.
- **`onGetSession(controllerInfo)`** is called when a controller wants to connect. Returning the session accepts the connection; returning `null` would reject it. `controllerInfo` says who is connecting (useful later for filtering).
  - `= mediaSession` is an **expression body**: a one-line function without `{ return ... }`, like `=>` in C#.
- **`onDestroy()`** frees resources in reverse order: player first, then the session.
  - **`?.run { }`**: runs the block only if `mediaSession` isn't null. Inside the block, `this` is the session, so `player` and `release()` mean `mediaSession.player` and `mediaSession.release()`. (Compare with `let`, where the value is `it`.)
- `private var ... : MediaSession? = null`: nullable because the session doesn't exist before `onCreate` or after `onDestroy`.

**Bugs fixed during development:**
- **Name clash in imports:** both `android.media.session.MediaSession` (old framework class, added by auto-import) and `androidx.media3.session.MediaSession` were imported. Two classes with the same simple name make every `MediaSession` ambiguous. Fix: keep only the `androidx.media3` one. Watch which package you choose in the auto-import popup.
- **`super.onCreate(){ ... }`:** braces right after a call make a **trailing lambda**, a block passed as the last argument. `onCreate()` takes none, and the braces were also off by one, so `onGetSession` and `onDestroy` ended up *inside* `onCreate` ("override not allowed here"). Fix: `super.onCreate()` as a plain statement, and all overrides as siblings in the class.

### Changed: `AndroidManifest.xml`
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"/>

<service
    android:name=".PlaybackService"
    android:foregroundServiceType="mediaPlayback"
    android:exported="true">
    <intent-filter>
        <action android:name="androidx.media3.session.MediaSessionService" />
    </intent-filter>
</service>
```
- Every Service must be declared in the manifest, or the system won't start it.
- **`FOREGROUND_SERVICE`** lets the app run a foreground service (one the user is aware of, through a notification). Background services get killed quickly; foreground ones survive.
- **`FOREGROUND_SERVICE_MEDIA_PLAYBACK`** + **`foregroundServiceType="mediaPlayback"`**: since Android 14, a foreground service must declare *what kind* of work it does, and each type needs its own permission. Both are "normal" permissions, granted automatically at install with no dialog.
- **`exported="true"`** + the **intent-filter** with the `MediaSessionService` action let *other* apps find and connect to the session: system media controls, Bluetooth, Android Auto, Wear OS.

### Changed: `MainActivity.kt`, the UI now talks to the service
**State:** `val player = remember { ExoPlayer.Builder(...) }` was replaced by
```kotlin
var controller by remember { mutableStateOf<MediaController?>(null) }
```
- Nullable because connecting takes time: during the first milliseconds there is no controller yet.
- It's `mutableStateOf` so that Compose recomposes when the controller arrives.

**Connecting, in `DisposableEffect(context)`:**
```kotlin
val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
val future = MediaController.Builder(context, token).buildAsync()
future.addListener({
    val mc = future.get()
    mc.addListener(object : Player.Listener { ... })
    controller = mc
}, MoreExecutors.directExecutor())
```
- **`ComponentName(context, PlaybackService::class.java)`** is the "address" of a component in your app: package + class name. `::class.java` gets the Java `Class` object of a Kotlin class (like `typeof(PlaybackService)` in C#).
- **`SessionToken`** identifies the session to connect to. If the service isn't running, connecting starts it.
- **`buildAsync()`** returns a `ListenableFuture<MediaController>`, a promise of a result like `Task<T>` in C#. The connection is asynchronous, so it doesn't block the UI thread.
- **`future.addListener(runnable, executor)`** runs the block when the future completes. Inside it, `future.get()` returns the result immediately because it's already done. (Calling `get()` earlier would block until it's ready.)
- **`MoreExecutors.directExecutor()`** (from Guava, which Media3 brings in) runs the callback on whatever thread completed the future. Media3 completes it on the main thread, so writing Compose state there is safe.
- The `Player.Listener` (`onIsPlayingChanged`, `onMediaItemTransition`) is now attached to the controller `mc` instead of the player. It works the same way.
- **`onDispose`**: `MediaController.releaseFuture(future)` releases the controller if it connected, or cancels the connection if it's still pending. Only the *connection* is closed; the player in the service keeps playing.
- The key changed from `player` to `context`: the effect restarts only if the context changes.

**Why the rest of the code barely changed:** `MediaController` implements the same `Player` interface as `ExoPlayer`. `setMediaItems`, `prepare`, `play`, `pause`, `isPlaying`, `shuffleModeEnabled` are all the same calls. The only differences:
- `player.` became `controller?.` (shuffle button) or `val mc = controller ?: return@TrackList` (track click).
  - **`?: return@TrackList`** means "if the controller is null, leave this lambda". `@TrackList` is a **label**: a bare `return` inside a lambda would try to return from `QueueScreen` itself, so you name the lambda to return from.
- Commands are no longer executed directly: the controller sends them to the session, and the session runs them on the real player. (Here the service runs in the same process as the UI, but it still communicates through the session's binder (IPC) channel, as if it were a different app.)

**Bug fixed during development:** `override fun onIsPlayingChaged` (a missing "n") was red: `override` requires an existing method with exactly that name and signature in the parent type, and `Player.Listener` has none, so it "overrides nothing". Tip: use **Ctrl+O** (Override Methods) inside `object : ... { }` to generate the correct signature.

- The unused `ExoPlayer` import was removed from `MainActivity.kt`.

**Flow:** screen appears → `DisposableEffect` builds a `SessionToken` → `buildAsync()` starts/binds `PlaybackService` → service `onCreate` creates ExoPlayer + MediaSession → `onGetSession` accepts → future completes → listener attached, `controller` set → recomposition → tap a track → `mc.setMediaItems(...)`, `play()` → session plays on ExoPlayer → notification appears → session reports back → `onIsPlayingChanged` / `onMediaItemTransition` → state updated → UI redrawn.

### Known issues / next steps
- **State isn't re-read on reconnect.** After rotation the controller reconnects, but `isPlaying` and `currentTrackId` start from their defaults until the next event. Fix: right after `future.get()`, set `isPlaying = mc.isPlaying` and compute `currentTrackId` from `mc.currentMediaItemIndex`. (`tracks`, held by `remember`, is also lost on rotation; a `ViewModel` would fix that.)
- **The service never stops on its own.** When the app is swiped away from recents, the service keeps running even if paused. Usual fix: override `onTaskRemoved` and call `stopSelf()` if the player isn't playing.
- The comment above `DisposableEffect` in `MainActivity.kt` still talks about the player's decoder. Now it's the controller *connection* that gets released there, and the decoder is released in `PlaybackService.onDestroy`.
- From before: double `modifier` padding on `TrackList`, `STATE_ENDED` after the last track, `loadTracks` on the main thread, unused `Log`/`Preview` imports.
- Next per 0.1 scope: check the notification and background playback on a device.

---

## 2026-11-11 (evening) — Audio attributes, audio focus and "becoming noisy"

### Changed: `PlaybackService.kt`, the player is now configured as a music player
```kotlin
val audioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
    .build()
val player = ExoPlayer.Builder(this)
    .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
    .setHandleAudioBecomingNoisy(true)
    .build()
```
- **`AudioAttributes`** (from `androidx.media3.common`) describes *what kind* of sound the app plays. `C` is Media3's class of constants.
  - `C.USAGE_MEDIA` + `C.AUDIO_CONTENT_TYPE_MUSIC` tell the system this is music. Android uses that for volume routing (the media volume stream) and to decide how other sounds, such as navigation prompts or notifications, are mixed with it.
- **Builder pattern:** each `.setX(...)` returns the builder itself, so calls can be chained, and `.build()` produces the final immutable object. ExoPlayer and MediaSession are built the same way.
- **`handleAudioFocus = true`**: *audio focus* is Android's way of letting apps take turns playing sound. With this flag, ExoPlayer requests focus when playback starts and reacts when it's lost. It pauses during a phone call, and it lowers the volume ("ducks") or pauses when another app starts playing.
- **`setHandleAudioBecomingNoisy(true)`** pauses playback when headphones are unplugged or Bluetooth disconnects. Without it, the music would suddenly come out of the phone speaker.
- **Why the `/* handleAudioFocus = */` comment:** `setAudioAttributes` is a Java method, and Kotlin doesn't allow named arguments when calling Java methods. So `setAudioAttributes(attrs, handleAudioFocus = true)` doesn't compile. An inline comment is the usual way to keep a bare `true` readable.

**How to check:** start a track, then play a video in another app (the music should pause or duck), or unplug the headphones (it should pause).

### Known issues / next steps
- Still open from before: state isn't re-read when the controller reconnects, the service never stops on its own (`onTaskRemoved`), the outdated comment above `DisposableEffect`, double `modifier` padding on `TrackList`, `STATE_ENDED` after the last track, `loadTracks` on the main thread, unused `Log`/`Preview` imports.
- Typo "plater" in the header comment of `PlaybackService.kt`.

---

## 2026-11-12 — "Close" button in the notification, opening the app from the notification, resuming playback after restart

### Added: `PlaybackService.kt`, "Close" button in the media notification
```kotlin
private val stopCommand = SessionCommand("ACTION_STOP", Bundle.EMPTY)

val stopButton = CommandButton.Builder(CommandButton.ICON_STOP)
    .setDisplayName("Close")
    .setSessionCommand(stopCommand)
    .build()
mediaSession = MediaSession.Builder(this, player)
    .setCallback(CallBack())
    .setMediaButtonPreferences(ImmutableList.of(stopButton))
    .setSessionActivity(pendingIntent)
    .build()
```
- **`SessionCommand`** is a custom command, identified by its name (`customAction`). Standard commands like play or next are built in, but for anything else you define your own.
- **`CommandButton`** is a button in the notification. It has an icon, a label and the command it sends when pressed. `setMediaButtonPreferences` passes the list of extra buttons to the session.
- **`MediaSession.Callback`** (the `CallBack` inner class) is where the session asks us what to do:
  - `onConnect` runs when a controller connects (our UI, the notification, Bluetooth). It returns the allowed commands: `DEFAULT_SESSION_COMMANDS` plus `stopCommand`. Without that addition the session would reject the button press.
  - `onCustomCommand` handles the command. It calls `stop()` and then `clearMediaItems()` (which removes the notification), followed by `stopSelf()`, which shuts down the service.
  - It must return a `ListenableFuture<SessionResult>` (an async result). `Futures.immediateFuture(...)` from Guava wraps a value that is already ready.
- **`inner class`**: a nested class that keeps a reference to the outer `PlaybackService`, so it can use `stopCommand` and `stopSelf()`. A plain nested class in Kotlin works like a `static` nested class in C#.

**Bug fixed during development:** I wrote `Future.immediateFuture` and got "Unresolved reference". The class is `Futures` (plural), from `com.google.common.util.concurrent`.

### Added: tapping the notification opens the app
```kotlin
val intent = Intent(this, MainActivity::class.java)
val pendingIntent = PendingIntent.getActivity(this, 0, intent,
    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
```
- **`Intent`** is a message that describes what to open. A **`PendingIntent`** wraps it so the system (here, the notification) can fire it later on the app's behalf. `setSessionActivity(pendingIntent)` connects it to the session.
- `FLAG_IMMUTABLE` has been mandatory since Android 12. `or` is Kotlin's bitwise OR (`|` in C#).

### `@OptIn(UnstableApi::class)` on `PlaybackService`
- Media3 marks some APIs with `@UnstableApi`, which means they work but may change in future versions. `setMediaButtonPreferences`, `DEFAULT_SESSION_COMMANDS` and `AcceptedResultBuilder` are among them.
- These are **lint** errors (red underlines in the IDE), not compiler errors. The Gradle build passed anyway.
- `@OptIn(UnstableApi::class)` on the class accepts the risk for everything inside it. The import must be `androidx.annotation.OptIn` (not `kotlin.OptIn`) because that's the one Media3's lint check looks for.
- Adding the same import twice is a compile error ("imported name is ambiguous").

### Fixed: `MainActivity.kt`, the app now shows the currently playing song when you return to it
- Every `MediaItem` now gets a **`mediaId`**, the track's MediaStore id as text: `MediaItem.Builder().setUri(...).setMediaId(it.id.toString())`. Any controller can now tell which track is playing from the item itself instead of looking it up by index in `tracks`.
- `onMediaItemTransition` reads the id directly: `mediaItem?.mediaId?.toLongOrNull()`.
- **`syncFromPlayer(mc)`** runs right after connecting and copies `currentTrackId` and `isPlaying` from the player. The listener only reports *future* changes, so without this the UI showed nothing as playing until the next event. This closes the "state isn't re-read on reconnect" issue from 2026-11-11.
- `syncFromPlayer` is a **local function**, a function declared inside another function (the same as C# local functions).

### Added: `PlaybackService.kt`, the queue and position survive a restart
- **`SharedPreferences`** is a small key-value store kept in a private XML file. `getSharedPreferences(PREFS_NAME, MODE_PRIVATE)` opens it, and `MODE_PRIVATE` means only this app can read it.
- **`saveState()`** stores the queue as comma-separated media ids (`"12,57,103"`), plus the current index and position. `prefs.edit()...apply()` writes asynchronously (`commit()` would block).
- **`restoreState(player)`** splits the string and rebuilds each `MediaItem` from `ContentUris.withAppendedId(collection, id)`. It then calls `setMediaItems(items, index, position)` and `prepare()` without `play()`, so the app starts paused at the saved spot.
- **When the state is saved:** on track change, on play/pause (both through a `Player.Listener`), and in `onDestroy` before the player is released.
- New Kotlin constructs:
  - `lateinit var` promises the compiler that the value will be set later (in `onCreate`) instead of in the constructor.
  - `companion object` holds class-level ("static") members. `const val` is a compile-time constant.
  - `?: return` (Elvis operator) exits the function when the left side is null.
  - `0 until n` is the range 0..n-1. `mapNotNull` is a `map` that drops nulls. `toLongOrNull()` returns null instead of throwing on bad input.

### Known issues / next steps
- **"Close" wipes the saved queue.** `clearMediaItems()` fires `onMediaItemTransition`, which calls `saveState()` with an empty queue, and `onDestroy` saves the empty state again. If Close should still allow resuming later, skip saving while closing (e.g. a `closing` flag) or don't clear the queue.
- **A deleted file breaks the restore.** If a track in the saved queue was deleted, its URI no longer resolves and the player errors on that item.
- The service still keeps running when the app is swiped away while paused (`onTaskRemoved`). The Close button gives a manual way out.
- Still open: the outdated comment above `DisposableEffect`, double `modifier` padding on `TrackList`, `STATE_ENDED` after the last track, `loadTracks` on the main thread, unused `Log`/`Preview` imports in `MainActivity.kt`. (The "plater" typo is already gone.)

---

## 2026-11-12 (later) — Now-playing bar, auto-scroll to the current track

### Added: `MainActivity.kt`, `NowPlayingBar` at the bottom of the screen
- It shows the current track's title and artist and has a Play/Pause button. It only appears while a track is selected (`if (currentTrack != null)`).
- `currentTrack = tracks.firstOrNull { it.id == currentTrackId }` finds the track that matches the id, or gives null.
- **Layout:**
  - **`Box`** stacks its children on top of each other. The list is drawn first and the bar on top of it.
  - `Modifier.align(Alignment.BottomCenter)` pins the bar to the bottom. `align` only exists inside `Box { }` (it's an extension available in `BoxScope`), which is why calling it outside the `Box` gave "Unresolved reference 'align'".
  - Inside the bar, a **`Row`** places items horizontally, and `Modifier.weight(1f)` on the text column takes the remaining width, which pushes the button to the right edge. `weight` only exists inside `Row`/`Column`, for the same reason as `align`.
  - **`Surface`** + `tonalElevation` gives the bar a background, slightly tinted the way Material 3 shows a raised surface.
  - `maxLines = 1` + `TextOverflow.Ellipsis` cuts long titles to one line ending in "…".
- **State hoisting:** the bar receives data plus a callback, `onPlayPauseClick: () -> Unit` (a function type, like C#'s `Action`). It doesn't know about the controller, so `QueueScreen` decides what a click does.

### Added: the list scrolls to the playing track
```kotlin
val listState = rememberLazyListState()
LaunchedEffect(currentTrackId, tracks) {
    val index = tracks.indexOfFirst { it.id == currentTrackId }
    if (index >= 0) listState.scrollToItem(index)
}
```
- **`LazyListState`** holds the list's scroll position and lets code scroll it. It's created in `QueueScreen` and passed down to `TrackList` (`LazyColumn(state = listState)`), so the parent controls the scrolling.
- **The effect has two keys.** It re-runs when the track changes *and* when the tracks finish loading. When you return to the app, `currentTrackId` can arrive before the list, and with only one key the index would be -1 and nothing would scroll.
- `scrollToItem` is a `suspend` function. A `LaunchedEffect` body is a coroutine, so it can be called there.

### Fixed
- **The bar no longer covers the last track.** `LazyColumn(contentPadding = PaddingValues(bottom = 72.dp))` adds empty space *inside* the scrollable area after the last item. `Modifier.padding` would shrink the list instead.
- **Double padding on `TrackList`:** `modifier = modifier` was removed from the call, so the Scaffold's `innerPadding` is applied once (by the `Box`).
- **Build errors along the way:**
  - The IDE's "Create parameter" quick-fix added a bogus `align` parameter to `QueueScreen` when `align` was used outside the `Box`.
  - "Optimize imports" removed `Row`'s import while the file didn't compile. That one missing import also produced "@Composable invocations can only happen…" and "Unresolved reference 'weight'".

### Known issues / next steps
- **The permission message is gone.** The `if (hasPermission) ... else Text("Access to media on device is required")` branch was removed, so if access is denied the user sees an empty list with only a Shuffle button.
- **Auto-scroll jumps when you tap a track.** `scrollToItem` always puts the item at the top of the list, so tapping a track in the middle of the screen moves it to the top. Options: scroll only when the item isn't visible (check `listState.layoutInfo.visibleItemsInfo`), and/or use `animateScrollToItem` for a smooth scroll.
- Still open from before: "Close" wipes the saved queue, the outdated comment above `DisposableEffect`, `STATE_ENDED` after the last track, `loadTracks` on the main thread, the unused `Preview` import (`Log` is gone).

---

## 2026-11-13 — Library filter by folder, layout fixes

### Added: `Track.kt` / `TrackLoader.kt`, each track's folder
- `Track` has a new field, `relativePath: String`. `loadTracks` now also reads the `MediaStore.Audio.Media.RELATIVE_PATH` column, for example `"Music/Rock/"`: the folder relative to the storage root, always ending in `/`. If the column is null, the track gets `""`.

### Added: `MainActivity.kt`, a "Directories" button and folder picker dialog (IDEAS.md #2)
- New state:
  - `allTracks` is everything MediaStore returned.
  - `selectedPaths: Set<String>` holds the folders the user ticked.
  - `includeSubfolders` holds the "Search the subfolders as well" checkbox.
  - `showFolderPicker` opens and closes the dialog.
- **`tracks` is now derived:** `remember(allTracks, selectedPaths, includeSubfolders) { ... }` recomputes the filtered list only when one of its keys changes:
  - no folders selected → all tracks
  - subfolders on → `relativePath.startsWith(folder)`
  - subfolders off → an exact folder match
- **`FolderPickerDialog`** is an `AlertDialog` with the subfolders checkbox, a `HorizontalDivider`, then a `LazyColumn` of folders, each with a `Checkbox` and its track count. It only gets data and callbacks (state hoisting again).
- **`buildFolderList(allTracks, includeSubfolders)`** is a plain (non-`@Composable`) function that only computes data:
  - With subfolders off, it lists the folders that directly contain tracks, biggest first.
  - With subfolders on, it also lists every parent folder. For example, `"Music/Rock/Live/"` produces `"Music/"`, `"Music/Rock/"` and `"Music/Rock/Live/"`, so a folder that only has subfolders can be picked too. Each one counts all tracks below it, and the list is sorted alphabetically so parents sit right above their children.
  - Kotlin used here:
    - `flatMap` maps each element to a list and merges the lists (LINQ `SelectMany`), and `toSet()` removes duplicates.
    - `(path, list) ->` is destructuring, which unpacks a map entry into two variables, like tuple deconstruction in C#.
    - `a to b` creates a `Pair`.
- **Persistence:** the dialog's `onDismiss` saves `"paths"` (`putStringSet`) and `"subfolders"` (`putBoolean`) to a `"library"` SharedPreferences file. Both are read back in `LaunchedEffect(hasPermission)` after the tracks load.

**Bugs fixed during development:**
- **"No parameter with name 'includeSubfolders'":** the dialog was called with, and used, parameters that weren't in its signature. A Kotlin function only sees its own parameters, not the variables at the place where it's called.
- **"Unexpected tokens":** a leftover `},` closed `text = { }` too early when the `LazyColumn` was wrapped in a new `Column`.
- **The divider was inside the checkbox `Row`:** a misplaced `}`. It compiled fine but drew a short line *next to* the text. The compiler can't catch layout mistakes like this one.

### Fixed: layout
- **The Shuffle and Directories buttons are side by side.** Before, they were stacked vertically, and there was a leftover empty `Row {}`. They're now inside one `Row(Modifier.fillMaxWidth())`.
- **The list fills the rest of the screen.** The `Column` got `fillMaxSize()` and the list got `Modifier.weight(1f)`, so it takes exactly the height left under the buttons.
- **Auto-scroll no longer jumps on tap.** The effect only scrolls if the playing track is off screen (`index !in listState.layoutInfo.visibleItemsInfo.map { it.index }`), and it uses `animateScrollToItem` for a smooth scroll. `return@LaunchedEffect` is a labeled return that exits only the effect's lambda.
- **The now-playing bar stays when the playing song is filtered out.** `currentTrack` is searched in `allTracks` instead of the filtered `tracks`.
- **The permission message is back:** if access is denied, the screen shows "Access to media on device is required" instead of the list.
- **Unused imports removed:** `Log`, `Preview`, and `isLiveLiteralsEnabled` (probably added by accident by auto-import).

### Known issues / next steps
- **Empty filter result:** if the selected folders no longer exist or contain no tracks, the list is just empty. It should show a hint like "No tracks in selected folders".
- **Two different "queue" ideas:** tapping a track now queues only the *filtered* list, while the service restores whatever queue was saved. That's fine for now, but keep it in mind for IDEAS.md #3 (play a directory as its own queue).
- **Folder counts are computed on every recomposition while the dialog is open.** `buildFolderList` loops over all tracks for each folder. That's fine for a few thousand songs; wrap it in `remember(allTracks, includeSubfolders)` if it gets slow.
- Still open: "Close" wipes the saved queue, the outdated "decoder" comment above `DisposableEffect`, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-13 (later) — Previous/Next, repeat mode, seek bar with time, centered auto-scroll

### Added: `MainActivity.kt`, Previous / Play-Pause / Next in `NowPlayingBar`
- The bar now has three buttons, `◀`, `▶`/`⏸` and `▶▶`. They call `seekToPreviousMediaItem()` and `seekToNextMediaItem()` on the controller.
- The callbacks are created in `QueueScreen` and passed in as parameters (state hoisting). The bar's buttons can only use the bar's own parameters. When the buttons were first placed in `QueueScreen`, `onPreviousClick` etc. were unresolved because those names only exist inside `NowPlayingBar`.

### Added: a repeat mode button (Off → All → One)
- `repeatMode` holds a `Player.REPEAT_MODE_*` constant. A `when` picks the next mode and the button's label, and the mode goes to `controller?.repeatMode`.
- `syncFromPlayer` reads `p.repeatMode` on connect, so the button shows the right mode when you return to the app.

### Added: a seek bar with current time / track length
- **Polling the position:** `Player` has no "position changed" callback, so a `LaunchedEffect(controller, isPlaying)` loop reads `currentPosition` and `duration` every 500 ms.
  - `delay(500)` comes from `kotlinx.coroutines` and needs an import. It suspends only this coroutine, like `await Task.Delay` in C#, so the UI keeps drawing.
  - The loop stops by itself when the effect is cancelled (a key changes or the screen leaves composition).
  - `duration` is negative (`C.TIME_UNSET`) until the track is prepared, so `coerceAtLeast(0L)` clamps it to 0.
- **`Slider`** works with a 0..1 fraction: `position / duration`, guarded with `duration > 0` against division by zero.
- **Dragging without jumping:**
  - `onValueChange` fires on every drag step and only stores `seekPosition` and sets `isSeeking = true`.
  - `onValueChangeFinished` fires once on release and does the real `seekTo`.
  - While `isSeeking` is true, the poll loop doesn't overwrite `position`. Without this, the thumb snapped back under the finger and the controller got flooded with seek calls.
- **Time labels:** a `Row` with `Arrangement.SpaceBetween` puts the current time on the left and the length on the right. While you drag, the left label follows the thumb.
- `formatTime(ms)` is a plain (non-`@Composable`) function that turns `83500` into `"1:23"`. `"%d:%02d".format(...)` uses printf-style specifiers, and `%02d` adds the leading zero (`1:05`).

### Changed
- **Auto-scroll centers the playing track** instead of putting it at the top. The offset is `-(viewportHeight / 2 - itemHeight / 2)`, read from `listState.layoutInfo`.
- **The folder list is cached:** `remember(allTracks, includeSubfolders) { buildFolderList(...) }`. This resolves the "computed on every recomposition" note from the previous entry.
- **`contentPadding` went from 72.dp to 140.dp**, because the bar grew with the slider and time labels.

### Bugs fixed during development
- **`index` underlined in the scroll effect:** the `val index = ...` line was deleted during a rewrite, and the IDE auto-imported Guava's `Multimaps.index` function to "resolve" the name. If the IDE suggests an import for something that should be a local variable, the variable is missing.
- **Buttons inside a button:** Previous/Next were first placed inside the Repeat button's content lambda, which is that button's *label*.
- **The Slider was inside the `Row`**, competing for width with the title and buttons. It was moved into the outer `Column`, above the row.

### Known issues / next steps
- The poll loop keeps running while paused (`while (true)`). A `do { ... } while (isPlaying)` would stop it after one last update.
- Still open: empty filter result hint, "Close" wipes the saved queue, the outdated comment above `DisposableEffect`, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-14 — Restore fixes, code split into files, `PlayerState`, bottom navigation, Now Playing tab

### Fixed: `PlaybackService.kt`, "Close" no longer forgets the current song
- **Cause:** the Close handler calls `stop()` and then `clearMediaItems()`. Clearing fires `onMediaItemTransition(null)` → `saveState()`, which saved an **empty** queue over the good one (and `onDestroy` saved it again).
- **Fix:** `if (player.mediaItemCount == 0) return` at the top of `saveState()`. The `stop()` just before already triggers `onIsPlayingChanged(false)`, which saves the full queue and position.

### Fixed: shuffle survives a full restart
- New key `KEY_SHUFFLE`: `saveState()` writes `putBoolean(KEY_SHUFFLE, player.shuffleModeEnabled)`.
- `restoreState()` sets `player.shuffleModeEnabled` **before** the empty-queue early return, so shuffle is restored even without a saved queue.
- The service listener overrides `onShuffleModeEnabledChanged` → `saveState()`. Without it, pressing Shuffle only got saved by accident on the next track change or play/pause.
- The UI needs nothing extra: `syncFrom` reads `shuffleModeEnabled` when the controller connects.

### Changed: code split into files
`MainActivity.kt` had grown to ~600 lines. It now holds only `MainActivity`, `QueueScreen`, `AppScaffold` and `Placeholder`. The rest moved out:
- `NowPlayingBar.kt` — mini player + `formatTime`.
- `TrackList.kt` — `TrackList` and `TrackRow`.
- `FolderPicker.kt` — `buildFolderList` and `FolderPickerDialog`.
- `PlayerConnection.kt` — `PlayerState` and `rememberPlayerState()` (below).
- All files share the package `io.github.ginchanyo.yorozuya`, so they see each other's top-level functions without imports.

### Added: `PlayerConnection.kt`, `PlayerState` + `rememberPlayerState()`
- **`PlayerState`** is a class that holds all playback UI state (`controller`, `currentTrackId`, `isPlaying`, `shuffleEnabled`, `repeatMode`, `position`, `duration`) as `by mutableStateOf` fields, plus methods: `playQueue`, `togglePlayPause`, `next`, `previous`, `seekTo`, `toggleShuffle`, `cycleRepeat`. Screens call these instead of touching `MediaController` directly.
  - `by mutableStateOf` works inside a class too: each field is observable on its own, so a composable redraws only when a field it reads changes.
  - **`@Stable`** promises Compose that every change goes through state fields, so it can skip redrawing composables that got this object when nothing they read changed.
- **`rememberPlayerState()`** follows the Compose naming convention for "create once, keep across recompositions" composables (like `rememberLazyListState()`). It returns a value, so its name starts lowercase.
  - It contains the `DisposableEffect` that connects the `MediaController` (moved from `QueueScreen`) and a listener that now also handles `onShuffleModeEnabledChanged` and `onRepeatModeChanged`.
  - The 500 ms position/duration polling loop moved here too, so it keeps running on any tab. `delay(500.milliseconds)` uses `kotlin.time.Duration` instead of a bare number.
  - The `isSeeking` check was dropped from the loop: both screens show `seekPosition` while dragging, so it doesn't matter if `position` updates underneath.

### Added: `Tabs.kt` + bottom navigation (`AppScaffold`)
- `enum class Tab(val label: String)` with `QUEUE`, `NOW_PLAYING`, `PLAYLISTS`, `STORAGE`, `DOWNLOADER`. An enum in Kotlin can carry constructor properties (`label`).
- `AppScaffold` draws a `Scaffold` with a `NavigationBar`. `Tab.entries.forEach` creates one `NavigationBarItem` per tab, and a `when (currentTab)` picks the screen. `when` over an enum is exhaustive, so no `else` is needed.
- Unimplemented tabs show `Placeholder("... - in development")`.

### Added: `NowPlayingScreen.kt`, the "Now" tab
- A square artwork placeholder (`aspectRatio(1f)`), title (2 lines, centered), artist, album, then a `Spacer(Modifier.weight(1f))` that pushes the slider, time labels and controls to the bottom.
- Controls: shuffle, previous, play/pause, next, repeat, all calling `PlayerState` methods. Emoji icons are written as surrogate pairs (`"🔀"`), because one emoji doesn't fit in a single UTF-16 `Char`.
- `track: Track?` — when nothing is playing, the screen shows "Nothing is playing" and `return`s early. After that check Kotlin **smart-casts** `track` to non-null.
- It has its own `isSeeking`/`seekPosition`: that's UI-only drag state of this screen, so it isn't in `PlayerState`.

### Changed: state hoisting into `AppScaffold`
- **Problem:** both tabs need the track list (`currentTrack` comes from it), but it lived inside `QueueScreen`. A tab's screen leaves composition when you switch away, so its `remember` values are lost — the list was reloaded from MediaStore on every return to Queue, and the polling loop stopped on the "Now" tab.
- **Fix:** `allTracks`, `hasPermission`, the permission `launcher` and `loadTracks` moved up to `AppScaffold`, and are passed down as parameters: `TrackScreen(player, allTracks, hasPermission)`, `NowPlayingScreen(player, currentTrack)`. Rule: **state goes down, events go up**.
- Parameters are read-only (`val`), so `QueueScreen` can't reassign `allTracks` — only the owner can.
- The folder filter stays in `QueueScreen` (only Queue needs it). It is read from prefs right in `remember { mutableStateOf(prefs.get...) }`; the `remember` block runs once each time the screen appears. `prefs` must be declared above those lines.

### Bugs fixed during development
- **`enabled` / `mode` unresolved in listener overrides:** Android Studio generated the overrides with the interface's parameter names (`shuffleModeEnabled`, `repeatMode`), but the bodies used other names. `state.repeatMode = repeatMode` is fine: field of `state` on the left, parameter on the right (like `this.x = x` in C#).
- **A second `PlayerState`:** `QueueScreen` received `player` as a parameter but still had `val player = rememberPlayerState()`, which hid the parameter and opened a second controller connection. Kotlin only warns about shadowing.
- **Strange `align` parameter added to `QueueScreen`:** broken braces put `Modifier.align(...)` outside the `Box`, and an IDE quick-fix "created" it as a parameter. Fixing the braces made it unnecessary. If a quick-fix invents a parameter, look for a scope error first.
- **`tracks.indexOf` without `(track)`:** a function reference is not a call.
- **NowPlayingScreen didn't compile:** `modifier: Modifier = modifier` (default pointed at itself, must be `= Modifier`), a missing comma after `.padding(24.dp)`, and missing imports (Alt+Enter → Import).
- **`remember` inside `LaunchedEffect`:** "@Composable invocations can only happen from the context of a @Composable function". A `LaunchedEffect` body is a coroutine, not a composable. And the `var` inside it would have been a new local variable that disappears when the block ends.
- **Placeholder comments pasted as code** (`var hasPermission by remember { /* moved ... */ }`) gave "Property delegate must have a getValue method": an empty `remember {}` returns `Unit`, which can't be a delegate.
- **Slider frozen:** when the polling loop moved, `state.position = mc.currentPosition` got deleted with the `isSeeking` check.

### Known issues / next steps
- **Notification shows "Yorozuya is running" for some songs:** `MediaItem`s have no `MediaMetadata`, so the notification relies on file tags. Untagged files (often the long-named ones) get no title. Fix: `.setMediaMetadata(MediaMetadata.Builder().setTitle(...).setArtist(...).build())` in `PlayerState.playQueue`, and look titles up in `restoreState` too. A scrolling ("marquee") title isn't possible — the system draws media notifications.
- **Repeat mode isn't saved across restarts** — same pattern as shuffle (`putInt` + `onRepeatModeChanged`).
- **Repeat icons on the "Now" tab:** Off shows 🔂 and One shows 🔁 — check that's intended.
- Still open: empty filter result hint, poll loop runs while paused, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-15 — Repeat mode survives a restart, comment cleanup

### Fixed: `PlaybackService.kt`, repeat mode is saved like shuffle
This resolves the "Repeat mode isn't saved" note from the previous entry. Same four steps as shuffle:
- New key `KEY_REPEAT = "repeat"`.
- `saveState()` writes `putInt(KEY_REPEAT, player.repeatMode)`.
- `restoreState()` sets `player.repeatMode = prefs.getInt(KEY_REPEAT, Player.REPEAT_MODE_OFF)` before the empty-queue early return.
- The service listener overrides `onRepeatModeChanged` → `saveState()`.
- **Restore order is safe:** setting `repeatMode` (or shuffle) in `restoreState` fires the listener → `saveState()`, but the queue is still empty at that moment, so the `mediaItemCount == 0` guard returns early and nothing good gets overwritten.

### Bug fixed during development
- **"Null cannot be a value of a non-null type 'Int'":** `prefs.getInt(KEY_REPEAT, null)`. The second argument is the default for a missing key, and its type is `Int`, which can't be null in Kotlin (only `Int?` can, like `int` vs `int?` in C#). `getString(key, null)` works only because its default is `String?`. `getInt`/`getLong`/`getBoolean` always need a real value. `Player.REPEAT_MODE_OFF` (= 0) is used instead of a bare `0` so the meaning is clear.

### Cleanup
- Comments moved to the code they describe (mini-player description was on `TrackList`, the `DisposableEffect` and polling notes were left in `MainActivity`), placeholder comments replaced, new comments for `AppScaffold`, `Scaffold`, `Tab.entries`, `NowPlayingScreen`. Indentation fixed in `MainActivity.onCreate` and `QueueScreen`.

### Fixed: `MainActivity.kt`, Queue list no longer jumps when returning from another tab
- **Symptom:** going from "Now" back to Queue, the list started at the top and then animated down to the playing song, which looked like a reload.
- **Cause:** a tab's screen leaves composition when switched away, so `QueueScreen`'s `rememberLazyListState()` was recreated at position 0 with no knowledge of visible rows. The auto-scroll `LaunchedEffect` also starts again on every appearance, saw the current track as "not visible" and scrolled to it. (`allTracks` was already hoisted, so MediaStore wasn't actually re-queried.)
- **Fix:** same hoisting as `allTracks`. `val listState = rememberLazyListState()` moved to `AppScaffold` and is passed to `QueueScreen` as a `listState: LazyListState` parameter.
- **Why it's enough:** the `LazyListState` object keeps both the scroll position and its last `layoutInfo` (the rows that were visible). On return the list opens where it was, the effect runs but `index !in visibleItemsInfo` is false, so it doesn't scroll. If the song changed while on another tab, the new one isn't visible, so it still scrolls to it.
- If it still jumps on the device, the fallback is a "last scrolled-to track id" check inside the effect.

### Known issues / next steps
- Still open: notification title for untagged files (`MediaMetadata`), repeat icons on the "Now" tab, empty filter result hint, poll loop runs while paused, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-15 (later) — Embedded artwork: Now tab, track list, mini player

### Added: `Artwork.kt`
- `rememberArtwork(uri, sizePx = 512): ImageBitmap?` loads the cover embedded in the audio file with `contentResolver.loadThumbnail(uri, Size(sizePx, sizePx), null)` and converts it with `asImageBitmap()`.
- **`produceState`** connects async work to Compose. It starts a coroutine, and whatever is assigned to `value` becomes state the screen observes: `null` first, then the image. `uri` is the key, so a track change restarts the load (same idea as `LaunchedEffect` keys).
- **`withContext(Dispatchers.IO)`** runs the blocking file read on a background thread pool made for disk/network waiting, so the UI doesn't freeze, and returns the result back.
- No cover (or an unreadable file) → `IOException` → `null`, and the caller draws a "♪" placeholder.
- `sizePx` asks for a small decode where a small picture is enough: 512 on the Now tab, 128 in list rows, 96 in the mini player. Decoding a full-size cover for a 48dp box would waste memory.
- `ArtworkThumb(uri, size, sizePx, modifier)` is a reusable small cover: a `Box` with `size`, `clip(RoundedCornerShape(4.dp))` and a `surfaceVariant` background, holding either the `Image` or "♪".

### Changed
- **`NowPlayingScreen`**: the square placeholder now shows the artwork. `Image(bitmap, contentDescription = null, contentScale = ContentScale.Crop, Modifier.fillMaxSize())`. `Crop` fills the square and trims the overflow instead of stretching.
- **`TrackRow`** (`TrackList.kt`): `Column` → `Row` of [48dp cover, 12dp `Spacer`, text `Column(Modifier.weight(1f))`]. `clickable` and padding stay on the outer `Row`, so the whole row is one tap target.
- **`NowPlayingBar`**: `ArtworkThumb(size = 40.dp, sizePx = 96)` before the title.
- Now tab buttons made consistent (`a249072`).

### Bugs fixed during development
- **`if/else` inside `Box(...)`:** the `if` was written inside the parentheses (parameters), and the `else` ended up after `)`. Content goes in the trailing lambda `Box(params) { content }`. The `modifier`/`contentAlignment` were lost in the same edit and restored.
- **`TrackRow` didn't compile:** a missing `}` for the new `Row`, missing imports (`Row`, `size`, `clip`, `background`, `Image`), and the inner `Column` still had the old outer modifiers (`fillMaxWidth`, `clickable`, `padding`), which would have taken the whole width and created a second tap target. It was replaced by `Modifier.weight(1f)`.
- `weight` exists only inside `Row { }`/`Column { }`: the content lambda has `RowScope` as receiver (lambda with receiver).

### Known issues / next steps
- **`TrackRow` duplicates `ArtworkThumb`:** its `Box`/`Image`/"♪" block is the same code. It can be replaced by `ArtworkThumb(track.uri, size = 48.dp, sizePx = 128)`, and then the unused imports can be removed.
- **`ArtworkThumb` uses `modifier.run { size(size)... }`:** it works, but `modifier.size(size).clip(...)` is the same thing, simpler.
- **"<unknown>" artist:** MediaStore returns the literal string `"<unknown>"` for untagged files, not `null`, so the `?: "Unknown Artist"` fallback never fires. It could be mapped to `null` in `loadTracks`.
- **No artwork cache:** a row that scrolls out and back reloads its thumbnail from disk. Coil (planned in DECISIONS.md) would cache it.
- Mini player buttons: `◀` vs `▶▶` — the Now tab uses `◀◀`.
- Still open: notification title for untagged files (`MediaMetadata`), empty filter result hint, poll loop runs while paused, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-15 (evening) — Cleanup after artwork, shared seek bar, CheatSheet

This resolves most of the "Known issues" from the previous entry (all except the artwork cache, which is planned with Coil).

### Added: `CheatSheet.md`
- A quick reference of everything used in the code so far, one line per item, grouped as Kotlin language → stdlib → coroutines → Android platform → Compose runtime/layout/modifiers → Material 3 → Media3/Guava → a map of the project's own files and functions.
- C# analogies where they help. To be extended whenever new APIs appear.

### Added: `SeekBar.kt` — `PlayerSeekBar(player, modifier)`
- **Problem:** the slider logic (`isSeeking`/`seekPosition`, progress fraction, "time label follows the thumb", one real seek on release) was copied in `QueueScreen` (for the mini player) and `NowPlayingScreen`, ~30 lines each. A fix like the "frozen slider" one would have had to be done twice.
- **Fix:** one composable that owns its drag state and draws `Slider` + time `Row`. Both screens call it.
- `progress` uses **`when` without a subject** instead of an `if / else if / else` chain.
- It has no padding of its own, the caller decides: the mini player passes `Modifier.padding(horizontal = 16.dp)`, the "Now" tab is already inside a padded `Column`.
- Each call site gets its own drag state, because `remember` belongs to that call. That's fine, since the two are never on screen together.

### Changed
- **`NowPlayingBar`**: five seek parameters (`progress`, `positionMs`, `durationMs`, `onSeekChange`, `onSeekFinished`) replaced by `player: PlayerState`, passed through to `PlayerSeekBar`. The buttons still use callbacks. "◀" → "◀◀" to match the "Now" tab.
- **`QueueScreen`**: its own `isSeeking`/`seekPosition` and the seek arguments are gone. It now gets `currentTrack: Track?` from `AppScaffold` instead of computing it again. The old local copy is deleted, otherwise it would **shadow** the parameter (Kotlin only warns).
- **`TrackRow`** uses `ArtworkThumb(uri, 48.dp, 128)` instead of a copy of its code. The leftover `val artwork = rememberArtwork(...)` was removed too: it was unused but still ran, so every row decoded its cover twice.
- **`ArtworkThumb`**: `modifier.run { size(size)... }` → `modifier.size(size)...`. `run` made `modifier` the `this` of the block, so it was a detour to the same call.
- **`loadTracks`**: `artist`/`album` go through `?.takeIf { it != MediaStore.UNKNOWN_STRING }`. MediaStore returns the text `"<unknown>"` for untagged files, not `null`. Now it becomes `null` once, at the source, and the `?: "Unknown Artist"` fallbacks in the screens finally work.
- Comments added or updated for the above.

### Bug fixed during development
- **Gradle broken by an IDE quick-fix:** an "add dependency" fix added `androidx.compose.runtime` with a hard-coded version `1.12.1`, and the edits also removed `compose-bom` from `libs.versions.toml` and both `platform(libs.androidx.compose.bom)` lines from `app/build.gradle.kts`. The Compose libraries are listed **without versions** because the **BOM (Bill of Materials)** supplies a matching set. Without it Gradle has no version to fetch, so the build fails. Both files were reverted with `git checkout --`, then Gradle sync.
- **Lesson:** if a quick-fix offers to *add a library* for something that worked before, the real fix is usually a missing `import`.

### Known issues / next steps
- `PlaybackService.kt:172`: `AcceptedResultBuilder(session)` is deprecated (compiler warning).
- `NowPlayingBar` takes both `player` and separate button callbacks. That works, but it's mixed. It could take only `track` + `player` later.
- Still open: artwork cache (Coil), notification title for untagged files (`MediaMetadata`), empty filter result hint, poll loop runs while paused, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-15 (night) — Folder filter moved to its own tab, `LibraryFilter`

### Added: `LibraryFilter.kt`
- `class LibraryFilter(private val prefs: SharedPreferences)` holds the folder filter: `selectedPaths` and `includeSubfolders`. Same idea as `PlayerState`: one object owns the state and the only methods allowed to change it (`togglePath`, `toggleSubfolders`).
- **`private val` in the constructor** declares the field and assigns it in one step (like a C# primary constructor).
- **`private set`**: anyone can read `selectedPaths`, but only the class can assign it. Screens can't bypass `save()`.
- Initial values are read from prefs `library` (keys `paths`, `subfolders`, same as before, so a filter saved earlier still loads).
- **Saved on every toggle** instead of on "Done", because the dialog is gone and the tab can be left at any moment.
- Set `+`/`-` return a **new** set. `mutableStateOf` notices a new object being assigned. Changing the old set in place wouldn't trigger a redraw.
- `filter(tracks)` is the old `when` from `QueueScreen`: nothing selected → all tracks; subfolders → `startsWith`; otherwise an exact folder match. The outer lambda names its parameter `t`, because the inner `any { }` already uses `it`.
- `rememberLibraryFilter()` follows the same pattern as `rememberPlayerState()`.

### Changed: the "Folders" tab replaces the dialog
- `FolderPickerDialog` (an `AlertDialog` opened by the "Directories" button on Queue) → `FoldersScreen(allTracks, library)` on the `Tab.STORAGE` tab. Same contents: the "subfolders" checkbox row, a divider, and a `LazyColumn(Modifier.weight(1f))` of folder checkboxes with track counts.
- `FoldersScreen` doesn't own the filter. It reads and changes the `LibraryFilter` it receives.
- **Hoisting again:** the filter is changed on one tab and used on another, so `library` and the filtered `tracks` live in `AppScaffold`. `tracks = remember(allTracks, library.selectedPaths, library.includeSubfolders) { library.filter(allTracks) }` is recomputed only when a key changes, not on every position poll.
- **`QueueScreen`** gets `tracks` (already filtered) instead of `allTracks`, and knows nothing about folders. Its prefs, filter state, `folders`, "Directories" button and dialog are all gone. `currentTrack` is still looked up in `allTracks`, so the bar stays when the playing song is outside the selected folders.
- Comments added or updated in `LibraryFilter.kt`, `FolderPicker.kt` and `MainActivity.kt`. The unused `import android.content.Context` was removed from `MainActivity.kt`.

### Bugs fixed during development
- **`empty()`** doesn't exist. An empty set is `emptySet()`.
- **`getSharedPreference`** → `getSharedPreferences` (plural).
- **`FolderPicker.kt`: "Unresolved reference 'remember'" + "Destructuring of type 'Int' requires operator function 'component1()'".** Only the first error was real: a missing `import androidx.compose.runtime.remember`. Because `remember` was unknown, the type of `folders` was unknown too, so Kotlin picked the other overload `items(count: Int)` instead of `items(list)`, and `{ (path, count) -> }` tried to unpack an `Int`. **Fix the first error and recompile: later ones are often side effects.**

### Known issues / next steps
- `FolderPicker.kt` now holds `FoldersScreen`, not a picker. Rename it to `FoldersScreen.kt` (Shift+F6).
- Still open: `AcceptedResultBuilder(session)` deprecation, artwork cache (Coil), notification title for untagged files (`MediaMetadata`), empty filter result hint, poll loop runs while paused, `STATE_ENDED` after the last track, `loadTracks` on the main thread.

---

## 2026-11-15 (late night) — Tab icons, 0.1 closed in DECISIONS.md

### Changed: `DECISIONS.md` / `IDEAS.md`
- **Version 0.1 marked done.** All five planned items are ticked, plus a "Done beyond the plan" list: IDEAS #2, #4, #5 and the features that came up along the way.
- **Plan revised, because the order shifted.** Cover art was started right after 0.1, so:
  - **0.2** = library and cover art (in progress)
  - **0.3** = synced lyrics (+ manual offset)
  - **0.4** = metadata override table + online cover art
  - YouTube downloading moved to **0.5**; playlists are postponed until Room arrives.
- "Album art search order" step 1 now matches the code: `loadThumbnail` instead of `MediaMetadataRetriever.embeddedPicture`. It decodes straight to the needed size and needs no retriever object.
- In `IDEAS.md` the done ideas are replaced by *"Done in 0.1 → DECISIONS.md"* instead of being deleted. DevLog refers to ideas by number, and deleting lines would renumber the list.

### Added: icons in the bottom navigation
- Five vector drawables in `res/drawable/` (`ic_queue`, `ic_playing`, `ic_playlists`, `ic_folder`, `ic_download`): Material icons added via Vector Asset, Apache 2.0 (compatible with GPLv3).
- `enum class Tab(val label: String, @param:DrawableRes val icon: Int)`. Each tab now carries its icon.
- **`R.drawable.ic_queue` is an `Int`.** Android generates an ID number for every resource in `res/`. The ID is not the image: `painterResource(id)` loads it, and `Icon(painter, contentDescription)` draws it, tinted with the theme color (selected/unselected colors come from `NavigationBarItem`).
- **`@DrawableRes`** marks the `Int` as a drawable ID, so Android Studio flags a wrong kind of ID (for example a string ID).
- `label = null` stays, so only icons are shown. `tab.label` becomes `contentDescription`, which screen readers announce.

### Bugs fixed during development
- **"Too many arguments for 'constructor(label: String): Tab'":** the enum values got a second argument (`R.drawable...`), but the constructor still had only `label`. Enum values are constructor calls, so the parameter has to be declared.
- **"Unresolved reference 'Icon'":** missing `import androidx.compose.material3.Icon`. The second error, "Unresolved reference 'icon'", came from the enum, not from the import.
- **Warning "This annotation is currently applied to the value parameter only, but in the future it will also be applied to field":** a `val` in a constructor is both a parameter and a property, so the annotation's target is ambiguous. The **use-site target** `@param:DrawableRes` states it explicitly.

### Known issues / next steps
- Four of the five icon files are untracked in git (only `ic_download.xml` was staged): `git add app/src/main/res/drawable/` before committing.
- Still open: see DECISIONS.md, version 0.2.

---

## 2026-11-15 (late night, 2) — Message bubble for shuffle/repeat changes

### Added: Snackbar "Shuffle: on" / "Repeat: All" on both tabs
- **`AppScaffold`** owns the bubble:
  - `val snackbarHostState = remember { SnackbarHostState() }` holds the currently shown message.
  - `val scope = rememberCoroutineScope()`: `showSnackbar` is a `suspend` function (it waits until the message disappears), so it needs a coroutine. **`rememberCoroutineScope` vs `LaunchedEffect`:** an effect starts its coroutine by itself when the screen appears; a scope lets *you* start coroutines later, for example from a click. Both are cancelled when the composable leaves.
  - `val showMessage: (String) -> Unit = { text -> ... }` is a lambda stored in a variable and passed down to `QueueScreen` and `NowPlayingScreen` as a parameter. State goes down, events go up.
  - `Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) { data -> ... } })`. Scaffold places it above the bottom bar, centered.
- **Small pill instead of the default full-width Snackbar:** `SnackbarHost`'s trailing lambda draws each message (`data.visuals.message`) as `Surface(shape = RoundedCornerShape(50), color = inverseSurface, contentColor = inverseOnSurface) { Text(bodySmall, padding 16/8 dp) }`.
  - No width modifier, so the pill is only as wide as its text.
  - `RoundedCornerShape(50)` = 50% of the height, so the ends are fully round.
  - `contentColor` colors the `Text` inside automatically.
- **1.5 s instead of ~4 s:** `SnackbarDuration` has only `Short`/`Long`/`Indefinite`. So `showSnackbar(text, SnackbarDuration.Indefinite)` runs in a child `launch`, the parent waits `delay(1500)` and then calls `job.cancel()`. Cancelling the coroutine that waits in `showSnackbar` removes the bubble.
- **Fast taps:** `currentSnackbarData?.dismiss()` before each new message replaces the bubble instead of queuing. A stale coroutine's `job.cancel()` only affects its own, already finished job, so it can't close the newer bubble.
- **`repeatModeName(mode)`** in `PlayerConnection.kt` is one place for "Off"/"All"/"One". It's used by the Queue repeat button text (replacing its `when`) and by both messages.
- On the Now tab the buttons keep their emoji, while the message uses words.
- `import androidx.media3.common.Player` was removed from `MainActivity.kt` (no longer used there).

### Bugs fixed during development
- **Typo `showSnackBar` (capital B) + an IDE quick-fix:** "Create parameter" added `showSnackBar: SnackbarHostState.(String) -> Unit` to `AppScaffold()`, which broke the call in `onCreate`. That type is a **function type with a receiver** (called *on* a `SnackbarHostState`, like `RowScope` in `Row { }`). Fix: restore `AppScaffold()` and spell it `showSnackbar`. Same trap as the invented `align` parameter earlier: **if a quick-fix creates a parameter for something that should already exist, look for a typo.**
- **`showMessage(...)` in the button's content lambda instead of `onClick`:** it compiled (the content lambda accepts any code), but the buttons would have lost their labels and the bubble would fire on every recomposition. **`onClick` = what happens (once, on tap); trailing `{ }` = what is drawn (on every recomposition).**
- **Message shown twice:** the old `snackbarHostState.showSnackbar(text)` stayed after the new delay/cancel code. Code in a coroutine runs top to bottom, so after the 1.5 s pill was cancelled, the same text appeared again for ~4 s.

### Known issues / next steps
- On Queue the pill briefly covers the mini player (both at the bottom).
- Still open: see DECISIONS.md, version 0.2.

---

## 2026-11-16 — Room database, favorites, `QueueScreen` split

### Added: Room 3 (database)
- **Gradle:** `room3-runtime`, `room3-compiler` (through **KSP**, a compiler plugin that generates code from annotations at build time), and `sqlite-bundled` in `libs.versions.toml`. The plugins `com.google.devtools.ksp` and `androidx.room3` are declared in both build files.
- `room3 { schemaDirectory("$projectDir/schemas") }` makes Room export the table layout to `app/schemas/.../1.json`. That file is committed: future migrations (version 2+) are checked against it.
- **`FavoriteEntity.kt`:** `@Entity(tableName = "favorites") data class FavoriteEntity(@PrimaryKey val trackId: Long, val addedAt: Long = System.currentTimeMillis())`. One row = one favorite track. The MediaStore id is the key, so a track can't be added twice.
- **`FavoriteDao.kt`:** `@Dao interface` with functions that have **no body**. Room reads the annotation + signature and KSP generates the implementation.
  - `observeIds(): Flow<List<Long>>`. A `Flow` is re-emitted by Room every time the table changes, so it isn't `suspend`.
  - `suspend fun add(...)` with `@Insert(onConflict = IGNORE)`, `suspend fun remove(trackId)` with `@Query("DELETE ...")`. One-off calls are `suspend` and run in a coroutine.
  - `observeIdsNewestFirst()` (`ORDER BY addedAt DESC`) has been added but isn't used yet.
- **`YorozuyaDatabase.kt`:** `@Database(entities = [FavoriteEntity::class], version = 1) abstract class ... : RoomDatabase()`.
  - **Singleton:** `get(context)` uses `@Volatile` + `synchronized` (double-checked locking, the same as in C#), so the whole app shares one database object.
  - `Room.databaseBuilder<...>(context, name).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()`. The bundled driver ships its own SQLite instead of using the device's copy, and queries run on the I/O thread pool.

### Added: favorite button on the "Now" tab
- `NowPlayingScreen` got `isFavorite: Boolean` and `onToggleFavorite: () -> Unit`, and shows an `IconButton { Icon(painterResource(ic_favorite / ic_favorite_border)) }` above the seek bar. The screen doesn't know about the database: data comes down, the event goes up.
- **`AppScaffold`:**
  - `favoriteDao` is created once with `remember`.
  - `favoriteIds by remember { favoriteDao.observeIds() }.collectAsState(initial = emptyList())`. **`collectAsState`** turns a `Flow` into Compose `State`, so a database change recomposes the UI. The `remember` around the `Flow` is needed so that a new query isn't started on every recomposition.
  - `toggleFavorite` uses `scope.launch { }` to call `add`/`remove` (they are `suspend`), then `showMessage(...)`.
- Two new Material icons in `res/drawable/`: `ic_favorite.xml`, `ic_favorite_border.xml`.

### Added: `FavoriteScreen.kt` (temporary, on the Playlists tab)
- `favoriteTracks = remember(allTracks, favoriteIds) { val byId = allTracks.associateBy { it.id }; favoriteIds.mapNotNull { byId[it] } }`.
  - **`associateBy`** builds a `Map` id → track (`ToDictionary`). This avoids searching the whole list for every id.
  - **`mapNotNull`** drops ids whose file is gone from the device.
- `FavoriteScreen(player, tracks, listState)` shows a hint when the list is empty, otherwise a `TrackList`. It has its own `favoriteListState`, so its scroll position is independent of Queue.
- Later the Playlists tab will hold real playlists, and favorites will become one of them.

### Changed: refactoring
- **`TrackScreen` → `QueueScreen`**, moved from `MainActivity.kt` to its own file. `MainActivity.kt` keeps only `MainActivity`, `AppScaffold` and `Placeholder`. Unused imports were removed.
- **`PlayerState.playOrToggle(track, queue)`:** the "tap the playing track → pause, another one → play the list from it" logic. It's shared by Queue and Favorites instead of being duplicated in two lambdas.
- **`TrackList(bottomPadding: Dp = 0.dp)`:** the 140.dp space under the last item was hard-coded. Now only `QueueScreen` passes it, because only Queue has the mini player overlay.
- Imports in `PlaybackService.kt` and `PlayerConnection.kt` are sorted, and the wildcard `androidx.compose.runtime.*` is replaced with explicit imports.

### Bugs fixed during development
- **"Could not find androidx.room:room3-compiler:3.0.3":** wrong **group** in the catalog. Room 3 is published as `androidx.room3:room3-*`. Gradle turns `group:artifact:version` into a folder path on the repository, so one wrong word means a 404. The "Configuration cache state could not be cached" line above the error was just a side effect.
- **`isFavorite = isCurrentFavorite` in the parameter list:** that's call syntax (a named argument). A declaration needs `name: Type`. The values are passed at the call site in `AppScaffold`.
- **"Unresolved reference 'IconButton'/'Icon'" + "@Composable invocations can only happen from...":** missing imports. The second error was a side effect of the first.
- **`YorozuyaDatabas`** typo, and a missing `import androidx.compose.runtime.collectAsState`.
- **"Syntax error: Expecting member declaration" in `FavoriteDao.kt`:** a `@Query` without a function under it. An annotation must be attached to a declaration.

### Known issues / next steps
- `MainActivity` still collects `observeIds()` (unordered), so `observeIdsNewestFirst()` isn't used yet. Switch to it, or put `ORDER BY` into `observeIds()`.
- Empty Favorites hint says "Song tab"; the tab is called "Now".
- `toggleFavorite` decides add/remove by `favoriteIds`, which updates only after Room emits. Two very fast taps can both see the old value.
- Stale comments: `PlayerConnection.kt:3` (wildcard import, now gone), `TrackList.kt:40` (140.dp now comes from the caller), `MainActivity.kt:127` (Scaffold comment is now above the favorites code), `MainActivity.kt:69` ("suspended" → the keyword is `suspend`).


---

## 2026-11-17 — Background auto-scroll, playlists

### Changed: auto-scroll to the playing track now works from any tab
- **Problem:** with shuffle on, after a track change on another tab, returning to Queue showed the list visibly scrolling to the new song. `when (currentTab)` keeps only the selected tab in composition, so the `LaunchedEffect` inside `QueueScreen` didn't exist on other tabs. It started only on return, and then ran `animateScrollToItem`.
- **Fix:** the effect moved from `QueueScreen` to `AppScaffold`, which is always composed. `listState` already lived there, so it survives tab switches.
  - Keys are still `(player.currentTrackId, tracks)`. `currentTab` is **not** a key (otherwise every tab switch would re-run the effect), it is only read inside. Because it is declared with `by remember { mutableStateOf(...) }`, the lambda captures the `State` object and always reads the current value.
  - `if (index in visibleItemsInfo...) return@LaunchedEffect` - skip if the track is already on screen, so the list doesn't jump on every change.
  - On Queue: `animateScrollToItem(index, offset)` (the user sees the list, so it scrolls smoothly).
  - On other tabs: **`listState.requestScrollToItem(index, offset)`**. It's an ordinary (not `suspend`) function that only remembers "start from this item on the next measure". When `LazyColumn` appears again, it is drawn at that position right away, with no animation.
  - `offset` uses the last `layoutInfo`. If Queue was never shown yet, heights are 0, so the track ends up at the top instead of the center.
- `QueueScreen.kt`: the effect and the unused `LaunchedEffect` import were removed.

### Added: playlists (Room database version 2)
- **`PlaylistEntity.kt`:** table `playlists` (`id` with `@PrimaryKey(autoGenerate = true)`, so the database assigns the id and the default `0` is just a placeholder; `name`; `createdAt`).
- **`PlaylistTrackEntity.kt`:** table `playlist_tracks`. Composite primary key `primaryKeys = ["playlistId", "trackId"]`, so one track can be in a playlist only once. `position` keeps the order.
  - `ForeignKey(entity = PlaylistEntity::class, parentColumns = ["id"], childColumns = ["playlistId"], onDelete = CASCADE)`: deleting a playlist deletes its rows automatically.
- **`PlaylistDao.kt`:**
  - `observePlaylists()` and `observeTrackIds(playlistId)` return `Flow`.
  - `createPlaylist(...)` returns `Long`, the new row id.
  - `deletePlaylist(id)` and `removeTrack(playlistId, trackId)`.
  - `nextPosition(...)` uses `SELECT COALESCE(MAX(position), -1) + 1`: `COALESCE` returns the first non-null value, so an empty playlist gets position 0.
  - `addTrack(...)` is a function **with a body** in the DAO interface, marked `@Transaction`, so `topPosition` + `insertTrack` run as one atomic step.
- **`YorozuyaDatabase.kt`:** two new entities, `version = 2`, `autoMigrations = [AutoMigration(from = 1, to = 2)]`. Room compares `schemas/.../1.json` with `2.json` and generates the migration itself (new tables only, so no manual SQL is needed). `2.json` must be committed too.
- **`PlaylistTarget.kt`:** `sealed interface PlaylistTarget { data object Favorites; data class Custom(val id: Long) }`. A closed set of variants, so `when` over it is exhaustive without `else`, and `is Custom` smart-casts to get `id`.
- **`PlaylistsScreen.kt`:** a `LazyColumn` with a fixed "Favorites" row (track count), one row per playlist (`items(playlists, key = { it.id })`), and a "+ New Playlist" button. `CreatePlaylistDialog` is a Compose `AlertDialog` with an `OutlinedTextField`. "Create" is disabled while the name is blank, and the name is `trim()`ed.
- **`PlaylistDetailScreen.kt`:** a header row (back button, title with ellipsis, delete button only when `onDelete != null`), "Nothing here yet" or a `TrackList`. `BackHandler(onBack)` makes the system back gesture close the playlist instead of the app. Delete asks for confirmation in an `AlertDialog`.
- **`AppScaffold`:**
  - `openedList: PlaylistTarget?`. `null` shows the list of playlists, otherwise the detail screen (`Tab.PLAYLISTS -> when (val target = openedList)`).
  - `openedTrackIds` uses `remember(openedList)` to pick a `Flow`: `favoriteDao.observeIds()`, `playlistDao.observeTrackIds(id)`, or `flowOf(emptyList())` (a `Flow` with one fixed value) for `null`.
  - `tracksById` (`associateBy`) is shared to turn ids into `Track`s.
  - `detailListState = remember(openedList) { LazyListState() }`: a fresh scroll position for each opened playlist.
  - Creating a playlist opens it right away (`createPlaylist` returns the id). Deleting it returns to the list.
- New icons: `ic_arrow_back.xml`, `ic_delete.xml`.

### Bugs fixed during development
- **`PlaylistDetailScreen.kt` had no imports at all.** It produced dozens of "Unresolved reference" errors plus "@Composable invocations can only happen from..." as a side effect.
- **`import android.app.AlertDialog` in `PlaylistsScreen.kt`:** that's the old View-system dialog. Compose needs `androidx.compose.material3.AlertDialog`. When the IDE offers several imports with the same name, in Compose files pick the one from `androidx.compose`.
- **Missing `items` import:** `items(list) { }` is an extension on `LazyListScope`, so it needs its own import even though it's called inside `LazyColumn`.
- **`{ playlists -> ... playlist.name }`:** the lambda parameter name didn't match the body.
- **Missing comma after `onDismissRequest = onDismiss`:** it gave a cascade of "Syntax error" / "Call has no callee".
- **Typo `deletePlaylisr` in the DAO** while `MainActivity` called `deletePlaylist`.
- **Missing imports `flowOf` and `LazyListState` in `MainActivity.kt`.**
- **While moving the auto-scroll effect:**
  - The `{` of the `QueueScreen` body was deleted together with the effect.
  - `LaunchedEffect` had no closing `}`.
  - It was first placed above `val tracks`, but a local `val` can't be used before its declaration.
  - The visibility check was first dropped (the list re-centered on every track change). Then it was kept as a separate `if` above the tab branch, which scrolled twice. Then it was turned into an early return with `!in` instead of `in`, which is inverted. **When rewriting `if (cond) { action }` as an early exit, negate the condition: `if (!cond) return`.**

### Known issues / next steps
- ~~No UI to add a track to a playlist yet (`addTrack` / `removeTrack` are unused).~~ Done in the next entry.
- `FavoriteScreen.kt`, `favoriteTracks` and `favoriteListState` in `AppScaffold` are no longer used, since favorites open through `PlaylistDetailScreen`.
- ~~`PlaylistDetailScreen` shows no mini player and uses no `bottomPadding`.~~ Done 2026-11-22: the mini player is in `Scaffold`'s `bottomBar` on every tab.
- The comment "Scaffold - Material screen skeleton..." in `AppScaffold` is still far above `Scaffold(`.
- Formatting in `QueueScreen.kt`: `)` and `{` of the function body are on separate lines.

---

## 2026-11-17 (2) — Track actions: long press, add to / remove from playlists

### Added: long press on a track
- **`TrackList.kt`:** `TrackRow` uses `Modifier.combinedClickable(onClick, onLongClick)` instead of `clickable`. That's one modifier for tap + long press; `onLongClick = null` means no long press.
  - `TrackList` got `onTrackLongClick: ((Track) -> Unit)? = null`, a **nullable function type** with a default, so screens that don't need it pass nothing.
  - It's passed to the row as `if (onTrackLongClick != null) { { onTrackLongClick(track) } } else null`. The outer `{ }` is the `if` branch, the inner `{ }` is the lambda. This wraps "call with this track" into a `() -> Unit`.
- **`QueueScreen`:** `onTrackLongClick: (Track) -> Unit` is passed down to `TrackList`.

### Added: `TrackActionsDialog.kt`
- `AlertDialog` with the track title (2 lines, ellipsis) and a `LazyColumn` of actions:
  - "Add to favorites" / "Remove from favorites", depending on `isFavorite`;
  - a `HorizontalDivider`, only if there are playlists;
  - one "Add to <name>" row per playlist (`items(playlists, key = { it.id })`).
- `ActionRow(text, onClick)` is a private composable: a full-width clickable `Text`.
- The dialog knows nothing about the database. It gets data and callbacks (`onToggleFavorite`, `onAddTo(playlist)`, `onDismiss`).
- **`AppScaffold`:**
  - `var actionTrack by remember { mutableStateOf<Track?>(null) }`. A non-null value means the dialog is open for that track.
  - `actionTrack?.let { track -> TrackActionsDialog(...) }` is drawn after the `when (currentTab)` inside the `Box`, so it doesn't depend on which tab opened it.
  - `onAddTo` closes the dialog, then calls `playlistDao.addTrack(...)` in `scope.launch` and shows "Added to X" or "Already in X".

### Changed: `toggleFavorite` takes the track id
- Was `() -> Unit` and always used `currentTrack`. Now it is `(Long) -> Unit` (`{ id -> ... }`), so the same code works for the playing track and for any long-pressed track.
- Now tab: `onToggleFavorite = { currentTrack?.let { toggleFavorite(it.id) } }`.

### Added: remove a track from a playlist
- **`PlaylistDetailScreen`:** `onRemoveTrack: (Track) -> Unit`. A long press sets `trackToRemove`, and an `AlertDialog` asks "Remove from "<title>"?" before calling it.
- **`AppScaffold`:** `when (target)` picks `favoriteDao.remove(id)` or `playlistDao.removeTrack(playlistId, id)`, then shows `Removed "<title>"`.

### Changed: `PlaylistDao.addTrack` returns `Boolean`
- `insertTrack` now returns `Long`. `@Insert` with `IGNORE` returns `-1` when the row already exists, because the key `(playlistId, trackId)` is taken.
- `suspend fun addTrack(...): Boolean = insertTrack(...) != -1L` uses an **expression body**: `=` instead of `{ }`, and the value of the expression is returned (like `=>` in C#).

### Bugs fixed during development
- **Missing comma after `} else null` before `onRemoveTrack = ...`:** one missing comma gave "No value passed for parameter", "Expecting an element", "Unresolved reference 'id'" on the next lines.
- **`addTrack` with `{ insertTrack(...) != -1L }`:** a block body without `return` throws the result away and returns `Unit` → "inferred type is 'Unit' but 'Boolean' was expected" at the call site.
- **Parameter `padding: Modifier.Companion.(Any) -> Modifier` in `TrackActionsDialog`:** created by the IDE quick-fix "Create parameter" while the `padding` import was missing. It's the same trap as `showSnackBar` and `align` before.
- **Missing `import androidx.compose.foundation.lazy.items`:** without it `items(playlists)` matched `items(count: Int)` → "actual type is 'List<PlaylistEntity>', but 'Int' was expected".
- **`QueueScreen` accepted `onTrackLongClick` but didn't pass it to `TrackList`:** no compile error, because `TrackList`'s parameter defaults to `null`. Long press on Queue silently did nothing.
- **Parameter order:** required `onTrackLongClick` / `onRemoveTrack` were placed after `modifier: Modifier = Modifier`. The Compose convention is required parameters → `modifier` → optional parameters.
- Message text `"Remove"` → `Removed "<title>"`.

### Known issues / next steps
- No way to reorder tracks inside a playlist (`position` is only appended).
- After removing a track from Favorites in the detail screen, the Now tab heart updates (same `Flow`), but no undo.
- `FavoriteScreen.kt`, `favoriteTracks` and `favoriteListState` are still unused.
- `TrackActionsDialog` is only reachable from Queue (the detail screen uses long press for "Remove").

---

## 2026-11-18 — Playlist track counts and renaming

### Added: track count under each playlist
- **`PlaylistDao.observeCounts()`:** `SELECT playlistId, COUNT(*) AS count FROM playlist_tracks GROUP BY playlistId` → `Flow<List<PlaylistCount>>`. `PlaylistCount(playlistId, count)` is a plain data class, not an `@Entity`: Room maps the result columns to its properties by name (`AS count`).
- **`AppScaffold`:** `countsById = remember(playlistCounts) { playlistCounts.associate { it.playlistId to it.count } }`, a `Map<Long, Int>`. A playlist with no tracks has no row in the result, so the screen uses `counts[id] ?: 0`.
- **`PlaylistsScreen`:** subtitle `"$count ${if (count == 1) "track" else "tracks"}"`.

### Added: rename a playlist
- **`PlaylistDao.rename(id, name)`:** `UPDATE playlists SET name = :name WHERE id = :playlistId`. `observePlaylists()` emits again by itself, so the header and the list update without extra code.
- **`PlaylistDetailScreen`:** `onRename: ((String) -> Unit)?`. The edit icon (`ic_edit.xml`) is shown only when it isn't `null`, so Favorites can't be renamed.
- **`AppScaffold`:** `onRename = if (target is PlaylistTarget.Custom) { { newName -> scope.launch { playlistDao.rename(target.id, newName) } } } else null`.

### Changed: one dialog for create and rename
- `CreatePlaylistDialog` → `PlaylistNameDialog(title, confirmLabel, initialName = "", onConfirm, onDismiss)`, no longer `private`. `remember { mutableStateOf(initialName) }` starts the field with the current name when renaming.

---

## 2026-11-21 — Drag-and-drop reordering in playlists and Favorites, new tracks on top

### Added: library `sh.calvin.reorderable` 3.1.0
- `libs.versions.toml`: `reorderable = "3.1.0"` + `reorderable = { module = "sh.calvin.reorderable:reorderable", ... }`; `app/build.gradle.kts`: `implementation(libs.reorderable)`.
- AGP bumped 9.5.1 → 9.5.2 in the same change.

### Added: `ReorderableTrackList.kt`
- Same parameters as `TrackList`, plus `onMove(from, to)` and `onDragEnd()`. The list owns no order: it reports moves, the caller changes its list and passes it back as `tracks`.
- `rememberReorderableLazyListState(listState) { from, to -> onMove(from.index, to.index) }`: wraps the normal `LazyListState`. The lambda runs every time the dragged row passes another one, so several times per drag.
- `items(tracks, key = { it.id })` + `ReorderableItem(state, key = track.id) { isDragging -> }`: the key is required, because indices change while dragging. `isDragging` lifts the row with `Surface(tonalElevation = 4.dp)`.
- `Modifier.draggableHandle(onDragStopped = { onDragEnd() })` on the handle icon (`ic_drag_handle.xml`): drag starts only from the icon, so tap and long press on the row still work.

### Changed: `TrackRow` got a slot `dragHandle: (@Composable () -> Unit)? = null`
- A **slot**: the caller passes a piece of UI to draw at the end of the row. `null` (default) draws nothing, so `TrackList` didn't change.
- It is drawn after the text `Column` (which has `weight(1f)`), so it sits at the right edge.

### Changed: `PlaylistDetailScreen` reorders
- `onReorder: ((List<Long>) -> Unit)?` parameter. With it, `ReorderableTrackList` is shown instead of `TrackList`.
- `var reordered by remember(tracks) { mutableStateOf(tracks) }`: a local copy changed while dragging. When the database sends a new list, the key `tracks` changes and the copy is reset to it.
- `onMove` only changes local state: `reordered.toMutableList().apply { add(to, removeAt(from)) }`. `apply` runs the block on the copy and returns the copy; a new list object is what `mutableStateOf` notices.
- `onDragEnd` saves once per drag: `onReorder(reordered.map { it.id })`.
- **`AppScaffold`:** `onReorder = when (target) { Favorites -> favoriteDao.reorder(ids); is Custom -> playlistDao.reorder(id, ids) }`, both in `scope.launch`.

### Added: `reorder` in the DAOs
- `setPosition(...)`: `UPDATE ... SET position = :position WHERE ...`.
- `@Transaction suspend fun reorder(..., trackIds)` with `forEachIndexed { index, id -> setPosition(id, index) }`: writes positions 0..n-1 as one atomic step.

### Added: the playing queue follows the new order
- **Problem:** `playQueue` sends a *copy* of the list to the service (`setMediaItems`). Reordering changed the database and the screen, but the player kept the old order.
- **`PlayerState.moveInQueue(oldOrder, from, to)`:** reads queue ids with `(0 until mc.mediaItemCount).map { mc.getMediaItemAt(it).mediaId }`. If they `==` the playlist's old order (list `==` compares contents), calls `mc.moveMediaItem(from, to)`. The current track keeps playing. Otherwise the queue is some other list (e.g. all tracks) and is left alone.
- Called in `onMove` **before** `reordered` is updated, because the check needs the old order. Every step is mirrored, so the next check still matches.
- With shuffle on, the moved track gets a new random spot in the shuffle order.

### Added: Favorites can be reordered (Room database version 3)
- **`FavoriteEntity`:** `@ColumnInfo(defaultValue = "0") val position: Int = 0`. `defaultValue` is the SQL `DEFAULT` for rows that already exist; `AutoMigration` needs it to add a non-null column.
- **`YorozuyaDatabase`:** `version = 3`, `autoMigrations = [AutoMigration(1, 2), AutoMigration(2, 3)]`. The list is the whole upgrade chain, so old steps stay. `schemas/.../3.json` committed.
- **`FavoriteDao.observeIds()`:** `ORDER BY position, addedAt DESC`. Before, it had no `ORDER BY`, so rows came by `trackId` (an `INTEGER PRIMARY KEY` is SQLite's internal row id). After migration all old rows have position 0, and `addedAt DESC` shows them newest first.

### Changed: new tracks go to the top of playlists and Favorites
- `nextPosition` → `topPosition` in both DAOs: `SELECT COALESCE(MIN(position), 1) - 1`. One less than the current top, so the new track sorts first. Positions may go negative; only one row is written. The first drag renumbers everything back to 0..n-1.
- `toggleFavorite`: `FavoriteEntity(trackId = id, position = favoriteDao.topPosition())`.

### Bugs fixed during development
- **`if (tracks.isEmpty()) { ... }` followed by a separate `if (onReorder != null)`:** the empty state and the list were both drawn, each with `weight(1f)`. Fixed with `else if`.
- **Drag handle inside the text `Column`:** it was drawn under the artist name, and `Spacer(Modifier.width(...))` does nothing in a `Column`. Moved into the `Row`.
- **`onReorder` called in `onMove`:** one database transaction per step; each write made Room emit, `remember(tracks)` reset the copy mid-drag, so rows could jump back. Moved to `onDragEnd`.
- **`onDragEnd = onReorder(...)` without braces:** calls `onReorder` during composition and passes `Unit` → type mismatch. Needs `{ onReorder(...) }`.
- **`onDragEnd` accepted but never called:** `draggableHandle()` had no `onDragStopped`, so drags were never saved.
- **`ReorderableTrackList.kt` staged as an empty class stub (`AM` in git status):** it needed `git add` again.
- **`position` declared after the closing `)` of `FavoriteEntity`:** a top-level variable, not a column.
- **`autoMigrations` replaced instead of extended:** `1 → 2` must stay in the list.
- **`FavoriteDao` methods copied from `PlaylistDao` still used `playlist_tracks` / `playlistId`:** valid SQL, so reordering Favorites would have changed playlist positions. Then a leftover `playlistId` parameter → KSP "Unused parameter".
- **`position = favoriteDao.nextPosition()` inside `onToggleFavorite`:** `position` isn't a variable there, and a `suspend` function can't be called outside a coroutine.
- **`MAX(position) - 1` instead of `MIN(position) - 1`:** gave a duplicate position near the end instead of the top.
- `PlaylistDao.kt` was indented 4 extra spaces; comment "Lives here, not in TrackScreen" → `QueueScreen`.

### Known issues / next steps
- `onReorder` is now never `null` (both list types are covered by `when`), so the `TrackList` branch in `PlaylistDetailScreen` is dead and the parameter could be non-nullable.
- `FavoriteScreen.kt` and `FavoriteDao.observeIdsNewestFirst()` are unused.
- ~~No DevLog entry for 2026-11-18 (playlist track counts and renaming).~~ Added.

---

## 2026-11-21 (2) — Theme system: palettes, light/dark mode, AMOLED

### Added: library MaterialKolor 6.0.0
- `com.materialkolor:material-kolor-material3`. It builds a full Material 3 color scheme (~30 roles) from one seed color, for light and dark.
- Kotlin bumped 2.2.10 → 2.4.21 in the same change.

### Added: `ui/theme/AppTheme.kt`
- `enum class AppTheme(label, seed: Color?)`: `DYNAMIC` ("Wallpaper", no seed), `SILVER`, `CRIMSON`, `FOREST`. A theme is only a name and one color.
- `enum class ThemeMode(label)`: `SYSTEM`, `LIGHT`, `DARK`.

### Added: `ui/theme/ThemeSettings.kt`
- `class ThemeSettings(prefs)`: `theme`, `mode`, `amoled` are `mutableStateOf` with `private set`, like `LibraryFilter`. `updateTheme`, `updateMode`, `toggleAmoled` change the value and save all three to prefs `theme`.
- Enums are saved by `name`. Loading: `prefs.getString(...)?.let { n -> AppTheme.entries.find { it.name == n } } ?: AppTheme.DYNAMIC`, so a missing or unknown name falls back to the default.
- `rememberThemeSettings()` is created in `MainActivity`, above `YorozuyaTheme`, because the theme depends on it.

### Changed: `YorozuyaTheme(theme, mode, amoled)`
- Takes plain values, not `ThemeSettings`, so previews work without SharedPreferences.
- `DYNAMIC`: `dynamicDark/LightColorScheme(context)`. The system scheme has no AMOLED option, so `scheme.copy(background = Color.Black, surface = Color.Black)`.
- Seed themes: `rememberDynamicColorScheme(seedColor, isDark, isAmoled)` from MaterialKolor.
- `val seed = theme.seed` first: a local `val` can be smart-cast from `Color?` to `Color`, a property of another object can't.

### Added: `ui/theme/ThemePickerScreen.kt`
- `RadioButton` rows with a color swatch (`Spacer` + `background(color, CircleShape)`); the whole row is clickable. Wallpaper shows `colorResource(android.R.color.system_accent1_500)`.
- `SingleChoiceSegmentedButtonRow` + `SegmentedButton(shape = SegmentedButtonDefaults.itemShape(index, count))` for the mode.
- `Switch` for AMOLED.
- Temporarily shown on the "Get" tab (`Tab.DOWNLOADER`) until a Settings screen exists.

---

## 2026-11-22 — Fonts, mini player in the bottom bar, icons, centering in playlists

### Added: fonts (`res/font/`, `ui/theme/Type.kt`)
- First version: five typefaces, one per role group. Reviewed and cut down to three: four different typefaces looked random, and the static files had only one weight each, so `Bold` would be faked.
- **`SpaceGroteskFamily`:** main typeface for title, body and label roles. `space_grotesk.ttf` is a **variable font** (`wght` 300–700): one file holds all weights. The family lists it three times, `Font(R.font.space_grotesk, FontWeight.Normal/Medium/Bold)`; each entry tells Compose which weight to request from the file.
- **`BogleFamily`:** accent for display and headline only (static, Normal weight, which matches those roles).
- **`JetBrainsMonoFamily`:** regular, not italic. Used for the seek bar time labels: in a proportional font "1" is narrower than "8", so the label width jumps every second.
- `private val baseline = Typography()` + `baseline.titleLarge.copy(fontFamily = ...)` for all 15 roles: keeps Material's sizes, weights and spacing, only the font changes. `copy()` comes with every data class.
- Removed: `outfit.ttf`, `mplusrounded1c_medium.ttf`, `jetbrainsmono_italic.ttf`.

### Changed: mini player moved into `Scaffold`'s `bottomBar`
- **Was:** `NowPlayingBar` drawn over the list inside a `Box` in `QueueScreen`, with `bottomPadding = 140.dp` so the last track could scroll out from under it. Only Queue had it.
- **Now:** `bottomBar = { Column { if (currentTrack != null && currentTab != Tab.NOW_PLAYING) NowPlayingBar(...); NavigationBar { ... } } }`. `Scaffold` measures the whole `bottomBar` and adds its height to `innerPadding`, so no manual padding is needed and the bar is on every tab except "Now".
- **`QueueScreen`:** `Box` and the bar removed; one `Column(modifier = modifier.fillMaxSize())`. Parameter `currentTrack` removed.
- **`NowPlayingBar`:** `onClick: () -> Unit` → `Surface(onClick = onClick, ...)`, the Material 3 overload for tappable surfaces (ripple + "button" for TalkBack). Tap opens the "Now" tab. Inner buttons consume their own taps.
- **`NowPlayingBar`:** `PlayerSeekBar` replaced with a thin `LinearProgressIndicator(progress = { position / duration }, Modifier.height(2.dp))`. `progress` is a lambda, read at draw time, so the 500 ms position updates redraw only the line. Seeking is done on the "Now" tab.

### Changed: navigation bar height 80dp → 68dp
- `NavigationBar(modifier = Modifier.height(68.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()))`. `NavigationBar` puts the system gesture bar inset inside its own height, so a plain `height(68.dp)` would squeeze the icons.

### Added: auto-centering in playlists and Favorites
- **`TrackList.kt`: `suspend fun LazyListState.centerOn(index, animate)`**, an **extension function**: declared outside the class, called like a method (`listState.centerOn(...)`). The Queue effect now uses it too.
- **`AppScaffold`:** `LaunchedEffect(player.currentTrackId, openedTracks, detailListState)`. A just-opened list has a fresh `LazyListState` with no layout (viewport height 0), so it waits: `snapshotFlow { detailListState.layoutInfo.totalItemsCount }.first { it > 0 }`. `snapshotFlow` turns state reads into a `Flow`, `first { }` suspends until the condition holds.
- Animated only if the list was already measured and the tab is shown; otherwise `requestScrollToItem`.

### Changed: emoji → vector icons
- `NowPlayingBar`, `NowPlayingScreen`: `TextButton { Text("◀◀") }` → `IconButton { Icon(painterResource(R.drawable.ic_skip_previous), contentDescription = "Previous") }`. Shuffle `ic_shuffle` / `ic_shuffle_on`, repeat `ic_repeat` / `ic_repeat_on` / `ic_repeat_one_on`.
- Play/Pause on "Now" is bigger: `size` on `IconButton` = touch area (64dp), `size` on `Icon` = picture (48dp).
- `TrackRow`: `"▶ title"` → a 16dp `ic_play` with `tint = titleColor` before the title.
- `Icon` tints the vector with the current content color, so `android:tint` in the XML doesn't matter and icons follow the theme.

### Bugs fixed during development
- **One `FontFamily` with all five typefaces** (first idea): Compose picks a `Font` inside a family by weight and style, so files with the same weight would never be reached.
- **`Font(R.font.outfit)` once for a variable font:** a `Bold` request matched the only (Normal) entry and was faked.
- **`JetBrainsMonoFamily` declared but used nowhere;** then an unused `JetBrainsMonoFamily` import in `NowPlayingBar`, where no time is shown.
- **`QueueScreen` half-edited:** `Box` ended up inside the `Column`, and `weight(1f)` outside `ColumnScope` doesn't compile. Then one leftover `}` → "Expecting a top level declaration".
- **`NowPlayingBar` with `LinearProgressIndicator`:** missing `}` for the new `Column`, parameter `player` deleted together with `PlayerSeekBar`, missing `height` import, then `player = player` missing at the call site ("No value passed for parameter").
- **Centering skipped a track cut by the screen edge:** `visibleItemsInfo` also lists partly visible items. Now the item must be fully inside `viewportStartOffset..viewportEndOffset`.

### Known issues / next steps
- `TrackList`: `bottomPadding` is passed by nobody now, and its comments still talk about 140.dp and `NowPlayingBar`. Artist `Text` has no `maxLines`/`Ellipsis` (a two-line artist makes the row taller and breaks `centerOn`'s height guess); the title has no `Ellipsis`; `items(tracks)` has no `key`.
- `"♪"` is still a text placeholder for missing covers (`Artwork.kt`, `NowPlayingScreen.kt`).
- Opening a playlist may show its top for one frame before jumping to the playing track.

---

## 2026-11-22 (2) — Backup: export and import of Favorites and playlists

### Added: library `kotlinx.serialization` (JSON)
- `libs.versions.toml`: `kotlinxSerialization = "1.13.0"`, library `kotlinx-serialization-json`, plugin `kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }`. The plugin must match the Kotlin version, like `kotlin-compose`.
- Root `build.gradle.kts`: `alias(...) apply false`; `app`: `alias(libs.plugins.kotlin.serialization)` + `implementation(libs.kotlinx.serialization.json)`.
- Worked with AGP 9 on the first try (the fallback was the built-in `org.json`).

### Added: `Track.fileName`
- `MediaStore.Audio.Media.DISPLAY_NAME` (`"song.mp3"`) in `projection`, read like the other columns. MediaStore ids are assigned anew on every phone, so a backup needs something that survives a move: folder + file name.

### Added: `Backup.kt`
- **Format:** `@Serializable data class BackupFile(version, exportedAt, favorites, playlists)`, `BackupTrackRef(fileName, relativePath, title, artist?, durationMs)`, `BackupPlaylist(name, createdAt, tracks)`. `const val BACKUP_VERSION = 1` is the file format version, not the app version.
- **`val backupJson = Json { encodeDefaults = true; ignoreUnknownKeys = true; prettyPrint = true }`.** By default kotlinx.serialization **doesn't write a field equal to its default**, so `version = BACKUP_VERSION` would never reach the file, and an old file would later read as the current version. `ignoreUnknownKeys` lets this version read files from a newer one.
- **`fun Track.toRef()`**: extension function with an expression body.
- **`buildBackup(favoriteDao, playlistDao, tracksById)`:** `favoriteDao.getAll()` and `playlistDao.getAllPlaylists()` + `getTrackIds(id)` (new one-off `suspend` reads), each id → `tracksById[id]?.toRef()`, `mapNotNull` drops ids missing from the library. A playlist is kept even if all its tracks are gone. Order is the list order; positions themselves aren't saved.
- **`class TrackMatcher(library)`**, three indexes built once: `associateBy { relativePath + fileName }`, `groupBy { fileName }`, `groupBy { tagKey(title, artist, duration) }`. `find(ref)` tries them in order with `?:`; the last two need `singleOrNull()` (exactly one candidate, otherwise skip — guessing wrong is worse than missing). `tagKey` lowercases and rounds duration to seconds.
- **`restoreBackup(backup, favoriteDao, playlistDao, library): RestoreResult(matched, missing, playlists)`**, merge, nothing deleted:
  - Favorites: `IGNORE` skips ones already there. New ones go above the existing ones in file order: `start = topPosition() - count + 1`.
  - Playlists: an existing one with the same name is extended (oldest wins if several share a name: `distinctBy { it.name }` on a list sorted by `createdAt`). `byName.getOrPut(name) { createPlaylist(...) }` returns the id or creates the playlist. Tracks are appended from `bottomPosition(id)` (new, `COALESCE(MAX(position), -1) + 1`) with `insertTrack`, not `addTrack` (which puts a track on top). The position moves only when `insertTrack` didn't return `-1`.

### Added: export and import in `AppScaffold`
- **SAF (Storage Access Framework):** the system file dialog, no storage permission at all; the user picks the place (Downloads, cloud...).
- **Export:** `rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri -> }`. `buildBackup` → `backupJson.encodeToString(...)` → `withContext(Dispatchers.IO) { (openOutputStream(uri) ?: error("Can't open file")).use { it.write(text.toByteArray()) } }`.
- **Import:** `OpenDocument()`, launched with `arrayOf("application/json")`. `withContext(Dispatchers.IO) { openInputStream(uri).bufferedReader().use { it.readText() } }` returns the text, then `decodeFromString<BackupFile>`, `restoreBackup(..., allTracks)` (the whole library, not the folder-filtered `tracks`), message `"Restored N playlists, M tracks, K not found"`. Refuses to run while `allTracks` is empty.
- `return@rememberLauncherForActivityResult` when `uri == null` (dialog cancelled).
- `catch (e: CancellationException) { throw e }` before `catch (e: Exception)`: cancellation is also an `Exception` and must not be swallowed.
- File name `"yorozuya-${LocalDate.now()}.json"`.
- **`PlaylistsScreen`:** header `Row` with the title and two `IconButton`s (`ic_backup_restore`, `ic_backup`), callbacks `onImport` / `onExport`. The `LazyColumn` got `Modifier.weight(1f)` inside a new `Column`.

### Changed: track counts show only tracks present in the library
- **Problem:** after a file was renamed, its old id stayed in `playlist_tracks`. `COUNT(*)` said 4, the screen (`mapNotNull { tracksById[it] }`) showed 3.
- Rows with missing ids are **kept on purpose**: put the SD card back or rename the file back, and they work again. Only the display changes.
- `observeCounts()` / `PlaylistCount` → `observeAllTracks(): Flow<List<PlaylistTrackEntity>>`; `countsById = playlistTracks.filter { it.trackId in tracksById }.groupingBy { it.playlistId }.eachCount()`. Moved below `tracksById`.
- Favorites: `favoriteIds.count { it in tracksById }` instead of `favoriteIds.size`.

### Tested on the phone
- Reinstall + import: everything restored (match by folder + file name).
- Renamed a tagged file (`505`): found by tags and appended back to its playlist.
- Renamed an untagged file (`Hunter-X-Hunter-...`): not found. MediaStore puts the file name into `TITLE` when there is no title tag, so the "tags" changed together with the name. No 4th rule (same folder + exact duration) was added: it only covers "renamed an untagged file" and adds another way to match the wrong track. The real fix is the metadata editor.
- Import twice: no copies; counts correct.

### Bugs fixed during development
- **IDE showed `kotlinx.serialization.json` unresolved, Gradle built fine:** Android Studio hadn't synced after the dependency was added. **Sync after every change to `build.gradle.kts` / `libs.versions.toml`.**
- **`Json` unresolved:** missing `import kotlinx.serialization.json.Json`; the three errors on its settings were follow-ups.
- **`exportLauncher` declared above `favoriteDao`, `playlistDao`, `tracksById`:** a local can't be used before its declaration.
- **New lines added instead of replacing the old one:** `text` was used before `val text = ...`, so the IDE auto-imported `android.R.attr.text` (an `Int`) → "Unresolved reference 'toByteArray' on receiver of type 'Int'". Then the write block was duplicated (file written twice, message shown twice). **An auto-import for a name you meant to declare yourself is a trap.**
- **`"yorozuya-\${LocalDate.now()}.json"`:** `\$` escapes the template, the file would be literally named `${LocalDate.now()}`. No compile error, because inside the escaped string `LocalDate` is just text.
- **Import button had `onClick = onExport`:** both are `() -> Unit`, so no compile error; the unused `onImport` parameter was grey in the IDE.
- **Autocomplete placeholder `decodeFromString<BackupData>`** and a "Replace `BackupData`..." comment; `restoreBackup` called without `library`.
- **Favorites imported with `position = index`:** would collide with existing positions and interleave. Shifted above the existing ones.
- **Every import created new copies of playlists;** fixed by merging into same-named playlists (see above), which also repairs a playlist after a renamed file.

### Known issues / next steps
- Backup buttons move to the Settings screen when it exists (the launchers stay in `AppScaffold`, only `onImport` / `onExport` are passed).
- Import is not one transaction: a crash midway leaves a partial import. Harmless with merge, can be repeated.
- `tagKey` rounds to seconds, so 1999 ms and 2001 ms don't match. Switch to a tolerance if tracks get lost.
- Message says "1 playlists".
- Copies created by earlier imports have to be deleted by hand.

---

## 2026-11-23 — Custom shuffle, queue source, Queue tab dropdown

### Added: real queue order in `PlayerState`
- `queueIds: List<Long>` (`mutableStateOf`), filled in `syncFrom` and in a new `onTimelineChanged` listener. The timeline is the whole queue; it changes on set, add, remove and move.
- `readQueueIds(p)`: `(0 until p.mediaItemCount).mapNotNull { p.getMediaItemAt(it).mediaId.toLongOrNull() }`. `moveInQueue` now compares `queueIds` with `oldOrder.map { it.id }` instead of reading the queue itself.

### Changed: shuffle is done by the service, not by ExoPlayer ("variant B")
- **Why:** ExoPlayer's own shuffle only changes the *play order*; the queue stays as it was, so the UI can't show it, and a `ShuffleOrder` can't be set through `MediaController`. Wanted: see the shuffled order and get a new one on every toggle.
- **`player.setShuffleOrder(ShuffleOrder.UnshuffledShuffleOrder(0))`** right after `build()`: ExoPlayer always plays in list order, so its shuffle doesn't stack on ours. Length 0 is fine: `cloneAndInsert` / `cloneAndClear` keep the unshuffled type when items are set or added.
- **`enableShuffle(p)`:** `originalOrder = readItems(p)`, then `replaceAround(p, shuffledWithFirst(originalOrder, curIndex), 0)` — the current track first, the rest shuffled.
- **`disableShuffle(p)`:** finds the current track in `originalOrder` by `mediaId`, `replaceAround(p, originalOrder, targetIndex)`, then clears `originalOrder` (also when the track isn't found).
- **`replaceAround(p, newOrder, newIndex)`:** makes the queue equal to `newOrder` without touching the playing item: remove everything after the current one first (removing "before" would shift its index), then everything before it, then add `newOrder[0 until newIndex]` at 0 and the rest at the end. Playback isn't interrupted.
- **`shuffledWithFirst(items, firstIndex)`:** `listOf(items[firstIndex]) + items.filterIndexed { i, _ -> i != firstIndex }.shuffled()`. Uses only its parameters, so both `enableShuffle` and `onSetMediaItems` share it.
- **`readItems(p)`:** all `MediaItem`s of the queue. Inside the service they still have their URI (`localConfiguration`), so they can be added back; on the controller side it's stripped.
- **`onShuffleModeEnabledChanged`:** `mainHandler.post { if (player.shuffleModeEnabled) enableShuffle(player) else disableShuffle(player); saveState() }`.

### Added: original order survives a restart
- `idsToItems(text: String?)`: the "`"12,57,103"` → `List<MediaItem>`" block moved out of `restoreState`, now used for the queue and for the original order. Returns `emptyList()` for `null`/empty.
- `KEY_ORIGINAL = "original"`: `saveState` writes `originalOrder` ids (empty string when shuffle is off), `restoreState` reads it after `setMediaItems`.
- `restoreState(player)` is called **before** `player.addListener(...)`: otherwise restoring `shuffleModeEnabled = true` would reach our listener, which would reshuffle the restored (already shuffled) queue and overwrite `originalOrder`.

### Added: a new list started with shuffle on is shuffled right away
- **`CallBack.onSetMediaItems`:** called when a controller does `setMediaItems`, **before** the items reach the player, and may return a different list and start index. A listener can't do this: it only sees that the queue changed, not who changed it (the user or our own `replaceAround`).
- Shuffle off → `super.onSetMediaItems(...)` unchanged. On → `first = if (startIndex in mediaItems.indices) startIndex else 0` (`C.INDEX_UNSET` = -1 when no index was given), `originalOrder = mediaItems.toList()` (own copy), `super.onSetMediaItems(..., shuffledWithFirst(mediaItems, first), 0, startPositionMs)`. `super` is kept because the default implementation also resolves the items.

### Added: `QueueSource` — which list the queue was started from
- `QueueSource.kt`: `sealed interface QueueSource { data object Library; data object Favorites; data class Playlist(val id: Long) }`. Separate from `PlaylistTarget`: that one is "which list is opened on the Playlists tab" and has no "all songs".
- `PlayerState.activeSource: QueueSource?`, set in `playQueue(tracks, startIndex, source)`. `playOrToggle(track, queue, source)` passes it on.
- `PlaylistDetailScreen` got `source: QueueSource`; `AppScaffold` maps `PlaylistTarget.Favorites → QueueSource.Favorites`, `Custom(id) → Playlist(id)` with `when`, like `title`.

### Changed: tap logic in `playOrToggle`
- Same track **and** same source → pause/resume.
- Same source and the track is in `queueIds` → `seekToDefaultPosition(queueIndex)` + `play()`: jump inside the current queue, so a shuffled order is kept instead of being rebuilt.
- Otherwise → `playQueue(...)` (also when the track was added to the playlist after it was started and isn't in the queue).

### Added: Queue tab dropdown and real queue order
- **`AppScaffold`:** `queueTabSource` (`mutableStateOf<QueueSource>(QueueSource.Library)` — explicit type, otherwise it would be `Library` only); `queueSourceIds` from `favoriteDao.observeIds()` / `playlistDao.observeTrackIds(id)` / `flowOf(emptyList())` for Library; `queueSourceTracks` (`tracks` for Library, otherwise ids → `tracksById`); `queueTracks` = `player.queueIds` → tracks.
- `queueTabTracks = if (player.activeSource == queueTabSource) queueTracks else queueSourceTracks`: the playing list shows the real (maybe shuffled) queue, any other list its own order.
- `queueSources`: `listOf(Library to "All songs", Favorites to "Favorites") + playlists.map { Playlist(it.id) to it.name }`, `remember(playlists)`.
- Auto-scroll `LaunchedEffect` moved below and keyed on `queueTabTracks`, so it finds the playing track in the list actually shown.
- **`QueueScreen(..., source, sources, onSourceChange, ...)`:** `Box { TextButton { Text(name of source) }; DropdownMenu(expanded, onDismissRequest) { sources.forEach { (src, name) -> DropdownMenuItem(...) } } }` first in the buttons row. `DropdownMenu` is positioned relative to its parent, hence the shared `Box`. Taps play from `source`.
- **Dimmed inactive list:** `isActive = source == player.activeSource`, `TrackList` modifier `.alpha(if (isActive) 1f else 0.5f)`.

### Bugs fixed during development
- **Crash on toggling shuffle** (`IllegalStateException` in `PlayerInfo$Builder.build` from `MediaSessionImpl$PlayerListener.onTimelineChanged`): the queue was changed inside the `onShuffleModeEnabledChanged` callback. ExoPlayer queues events raised during a dispatch, so `MediaSession` got an intermediate timeline while reading the final current index → index out of range. Fixed by `Handler(Looper.getMainLooper()).post { }`: run after the current dispatch finishes. Inside, `player.shuffleModeEnabled` is read instead of the parameter, which may be stale after a quick double tap.
- **Original order lost after a restart:** `originalOrder` lived only in memory; after a restart `disableShuffle` found nothing and the queue stayed shuffled. Saved under `KEY_ORIGINAL`.
- **`if (shuffleModeEnabled = true)`:** assignment isn't an expression in Kotlin (and parameters are read-only), so it doesn't compile — unlike C++, where it would silently always be true.
- **`originalOrder = emptyList()` before `replaceAround`** in `disableShuffle`: `subList` on an empty list → `IndexOutOfBoundsException`. Clearing moved after it and into the "not found" branch.
- **`onSetMediaItems` returned the original list:** first the arguments weren't replaced, then `originalOrder` + `first` were passed — both meant "play in order". Must be `shuffledWithFirst(...)` and `0`.
- **`prefs.getString(KEY_ORIGINAL)`** without the default: Java methods have no default arguments in Kotlin.
- **Same song tapped in another list only paused:** the first branch checked only the track id. Now it also requires the same source, so the other list starts.
- **`remember` inside `LaunchedEffect`:** "@Composable invocations can only happen from the context of a @Composable function" — the effect's body is a coroutine, not a composable.
- **Python-style `x if cond`** and `if (a): 1f, else 0.5f` — Kotlin's form is `if (cond) a else b`, `else` required.
- **Queue tab got `queueTracks` instead of `queueTabTracks`:** empty tab before anything plays, and a playing playlist shown (and replayed) as "All songs".
- **`QueueSource.Playlist(player.currentTrackId?)`:** a track id instead of a playlist id; the screen didn't know its source at all, it's now a parameter.
- **Reformat Code on the whole file** wrapped every line over 100 chars; hard wrap set to 120 in the project code style, unrelated changes rolled back.

### Known issues / next steps
- `activeSource` lives only in the UI's memory: after a restart it's `null`, every list looks inactive, and the first tap on the playing song restarts it. Should be saved (e.g. by the service, next to the queue).
- If the playlist selected in the dropdown is deleted, the Queue tab shows an empty button and an empty list. Fall back to "All songs".
- A track that appears twice in a queue: `indexOf` / `indexOfFirst` find the first one (`disableShuffle`, tap-to-seek).
- `replaceAround` makes four queue changes, each one a timeline event (UI updates, `saveState` calls). `replaceMediaItems` could cut it down.
- Items added to the queue while shuffle is on are lost when shuffle is turned off (`originalOrder` doesn't know about them). Not possible from the UI yet.
- `FavoriteScreen.kt` is dead code (still).
- The dropdown starts at "All songs" each time, not at the playing list.

---

## 2026-11-27 — Queue source survives a restart, deleted playlist fallback

### Added: `QueueSource` ↔ string (`QueueSource.kt`)
- SharedPreferences stores only primitives and strings, so a source is saved as `"library"`, `"favorites"` or `"playlist:42"`.
- `fun QueueSource.toPrefString(): String`: extension function, `when (this)` over the sealed type without `else`. In the `is QueueSource.Playlist` branch `this` is smart-cast, so `"playlist:$id"` needs no cast.
- `fun queueSourceFromPrefString(text: String?): QueueSource?`: `when { }` without a subject (an if/else-if chain); `"playlist:..."` → `removePrefix("playlist:").toLongOrNull()`. Returns `null` for `null`, unknown text and a broken id.

### Changed: `PlayerState` remembers `activeSource`
- `class PlayerState(private val prefs: SharedPreferences)`: primary constructor parameter that is also a private field. Prefs file `ui_state`, created in `rememberPlayerState()` inside `remember { PlayerState(context.getSharedPreferences("ui_state", Context.MODE_PRIVATE)) }`, so it's opened once, not on every recomposition. Own file, not the service's `playback_state`: two writers in one file is asking for trouble.
- `companion object { private const val KEY_ACTIVE_SOURCE = "active_source" }`.
- Initial value: `activeSource by mutableStateOf(queueSourceFromPrefString(prefs.getString(KEY_ACTIVE_SOURCE, null)))`. Field initializers run top to bottom and can use constructor parameters.
- `playQueue` writes it right after `activeSource = source`: `prefs.edit().putString(KEY_ACTIVE_SOURCE, source.toPrefString()).apply()`. It's the only place `activeSource` changes.
- **Result:** after a restart the playing list is active (not dimmed), and a tap on another track in it seeks instead of restarting the queue.

### Changed: the Queue tab dropdown starts at the playing list
- `var queueTabSource by remember { mutableStateOf<QueueSource>(player.activeSource ?: QueueSource.Library) }`. `player` is created above (`rememberPlayerState()`), so the loaded value is already there; `remember` reads it once, after that the dropdown changes on its own.

### Added: a deleted playlist no longer leaves an empty dropdown
- The only place a playlist is deleted is `onDelete` in `AppScaffold` (backup import only merges, it never deletes), so it's handled there instead of watching `playlists`.
- `PlayerState.forgetSource(source)`: if `source == activeSource` → `activeSource = null` and `prefs.edit().remove(KEY_ACTIVE_SOURCE).apply()` (`remove` deletes the key, so `getString` returns `null` → `Library` at start). Another playlist deleted → nothing happens.
- `onDelete`: after `playlistDao.deletePlaylist(target.id)` → `val deleted = QueueSource.Playlist(target.id)`, `player.forgetSource(deleted)`, `if (queueTabSource == deleted) queueTabSource = QueueSource.Library`. `==` on a `data class` compares fields, so a fresh `Playlist(5)` equals the stored one.
- State is changed after a `suspend` call safely: `rememberCoroutineScope()` runs on the main thread.
- Deleting the playing playlist doesn't stop the music (the queue lives in the player), but the queue now belongs to no list: everything on the Queue tab is dimmed and a tap starts a new queue.
- Ids aren't reused: Room's `autoGenerate = true` creates `AUTOINCREMENT`.

### Removed: `FavoriteScreen.kt`
- Dead code since Favorites open through `PlaylistDetailScreen`.

### Bugs fixed during development
- **IDE auto-imported `PlaybackService.Companion.KEY_INDEX` etc.** while `KEY` was typed before the constant existed. They are `private` in the service → "Cannot access … it is private". Another case of "an auto-import for a name you meant to declare yourself is a trap".
- **`remember { context.getSharedPreferences(...) }`** in `rememberPlayerState`: `state` became `SharedPreferences`, `PlayerState` wasn't created at all. The prefs must be the constructor *argument*: `remember { PlayerState(prefs...) }`.
- **`var queueTabSource = remember { value }`** (no `mutableStateOf`, no `by`): a plain local. Assigning it in the dropdown changes nothing on screen, and the next recomposition returns the old value from `remember`. Compiles fine. `mutableStateOf` = observable box, `remember` = keep the box, `by` = use it like a variable.
- Stray backtick inside the word "current" in a `QueueScreen` comment.

### Known issues / next steps
- The "Close" button in the notification clears the queue but leaves `activeSource` in prefs. Harmless: the list looks active, and a tap still starts `playQueue` because the track isn't in `queueIds`.

---

## 2026-11-28 — Settings screen, Appearance moved there

### Added: `SettingsScreen.kt`
- **Not a tab but a screen over the tab content**, like `PlaylistDetailScreen`. `AppScaffold` has `var showSettings by remember { mutableStateOf(false) }`; inside `Box`: `if (showSettings) SettingsScreen(onBack = { showSettings = false }, themeSettings = themeSettings) else when (currentTab) { ... }`. `if` is an expression, so `else when` reads naturally.
- Closed three ways: back arrow, system back (`BackHandler(onBack = onBack)` at the top of the screen), tapping any tab (`onClick = { currentTab = tab; showSettings = false }`, `;` separates two statements on one line).
- `SettingsScreen(onBack, themeSettings, modifier = Modifier)`: required parameters first, `modifier` as the first optional one (Compose convention); `modifier` goes only on the outer element.
- Layout: `Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()))` → header `Row` (`IconButton` with `ic_arrow_back` + `Text("Settings", titleLarge)`) → sections. Not `LazyColumn`: a few sections don't need lazy loading, and each would need `item { }`.
- **`SettingsSection(title, content: @Composable ColumnScope.() -> Unit)`:** colored `titleSmall` title + a slot. `ColumnScope.()` is a receiver lambda: inside the block `this` is the column's scope, so `weight` / `align` work as if written inside `Column`. Called as `SettingsSection("Appearance") { AppearanceSettings(themeSettings) }` (trailing lambda).

### Added: gear on the Queue tab
- `QueueScreen(..., onSettingsClick: () -> Unit)`; `IconButton(onClick = onSettingsClick) { Icon(painterResource(R.drawable.ic_settings), contentDescription = "Settings") }` first in the buttons row. `AppScaffold` passes `onSettingsClick = { showSettings = true }` — the screen only reports the tap ("events go up").
- `ic_settings.xml` added via Vector Asset.

### Changed: `ThemePickerScreen` → `AppearanceSettings` (`ui/theme/AppearanceSettings.kt`)
- Renamed with Refactor → Rename, so the call and the import were updated and git sees a rename.
- Now section content, not a screen: outer `padding(16.dp)` → `padding(horizontal = 16.dp)` (vertical spacing and the title come from `SettingsSection`; horizontal matches the section title).
- "Get" tab shows `Placeholder("Get")` again; the "temporary" TODO is gone.

### Bugs fixed during development
- **`SettingsScreen{}`:** an empty trailing lambda passed as `onBack`. Together with `BackHandler` it would swallow the system back: neither close the screen nor leave the app.
- **New required parameter `onSettingsClick` not passed** at the `QueueScreen(...)` call → "No value passed for parameter". A parameter without a default must be passed everywhere.
- **`Icon(painterResource(...),)` without `contentDescription`:** it has no default on purpose; `null` only for decorative icons.
- **Gear icon on the back button** of the settings screen (copied from the Queue button).
- **`AM` in `git status`:** the file was staged earlier and changed after; without another `git add` the old version would be committed.

### Known issues / next steps
- Settings stages left: **Backup** (export/import buttons move from `PlaylistsScreen`, launchers stay in `AppScaffold`), **About** (`buildFeatures { buildConfig = true }`, `BuildConfig.VERSION_NAME`, `versionName` is still `"1.0"` while the tag is `v0.1.0`, repository link via `LocalUriHandler.current.openUri(...)`), **Library** statistics (tracks total / after the folder filter, folders, total duration with a new `formatTotalDuration`, playlists, favorites).
- The gear is only on the Queue tab, and the top row there is getting crowded; Shuffle/Repeat could become icons (`ic_shuffle_on`, `ic_repeat_on` already exist).
- Subheadings "Theme"/"Mode" use `titleMedium`, larger than the section title (`titleSmall`); `labelLarge` if it looks off.
- Listening statistics (hours, most played) need a new table and events from the service — moved to IDEAS.md next to achievements.

---

## 2026-11-29 — Settings finished: Backup, About, Library statistics

### Changed: backup export/import moved to Settings → Backup
- `PlaylistsScreen` lost `onImport` / `onExport` and both `IconButton`s; `SettingsScreen(onBack, onImport, onExport, themeSettings, stats, modifier)` got them. The lambdas moved unchanged: `importLauncher` / `exportLauncher` stay in `AppScaffold`, the screens only report the tap.
- **`BackupSettings(onImport, onExport)`:** two `ListItem`s. `ListItem` = a ready-made list row with slots: `headlineContent` (main text), `supportingContent` (grey line under it), `leadingContent` (icon), `trailingContent` (right side). Text styles come from the slot, so a plain `Text("...")` is enough; padding and height are built in. `Modifier.clickable(onClick = onExport)` makes the whole row tappable.
- Icons reuse `ic_backup` / `ic_backup_restore`, `contentDescription = null`: the row text already says it, TalkBack would read it twice.
- **Lists header height:** without the `IconButton`s (48dp) the header got shorter and the list jumped up. `Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(...)`: `heightIn(min)` = at least 48dp but may grow with a larger system font, unlike `height(48.dp)`. `Row` + `weight(1f)` are kept for future buttons.

### Added: Settings → About
- `build.gradle.kts`: `versionName = "0.2.0-dev"` (the tag `v0.1.0` is 39 commits old, 0.2 is in progress; see "Version name between releases" in DECISIONS.md), `buildFeatures { buildConfig = true }`. Gradle then generates `BuildConfig` in `io.github.ginchanyo.yorozuya` with `VERSION_NAME`, `VERSION_CODE`, `DEBUG`. Off by default in new AGP; red in the IDE until Make Project.
- `AboutSettings()`: "Version" (`Text(BuildConfig.VERSION_NAME)`, tap copies it with `LocalClipboardManager.current.setText(AnnotatedString(...))`), "Source code" (`REPO_URL`, tap → `LocalUriHandler.current.openUri(REPO_URL)`, opens the browser). New icons `ic_info`, `ic_code` (Vector Asset).
- `.current` of a `CompositionLocal` is read at the top of the composable body (`val uriHandler = LocalUriHandler.current`); `onClick` is not composable, so only `openUri` is called there.
- `private const val REPO_URL`: file-level constant, used in the text and in the click.

### Added: Settings → Library
- `data class LibraryStats(tracks, filteredTracks, folders, totalDurationMs, playlists, favorites)`: one object instead of six parameters.
- `AppScaffold`: `val libraryStats = remember(allTracks, tracks, playlists, favoritesCount) { LibraryStats(...) }`. Folders: `allTracks.map { it.relativePath }.distinct().size` (only folders that hold tracks). Duration: `allTracks.sumOf { it.duration }` (`Long`, type from the lambda). Everything else was already computed.
- `formatTotalDuration(ms)` next to `formatTime` in `NowPlayingBar.kt`: minutes via `ms / 60_000` (`_` only for readability), then `/` and `%` into days/hours/minutes; `when { }` without a subject picks `"2 d 3 h"` / `"12 h 5 min"` / `"45 min"`. `coerceAtLeast(0)` guards against a negative duration.
- `LibrarySettings(stats)`: one `ListItem` per number with the value in `trailingContent = { Text("${stats.tracks}") }`. "After folder filter" is wrapped in a plain `if (stats.filteredTracks != stats.tracks)`: when false, the row isn't composed at all.
- Section order: Appearance, Backup, Library, About.

### Bugs fixed during development
- **Placeholder texts copied from an example** ("Main line") ended up in both backup rows.
- **`supportingContent = { BuildConfig.VERSION_NAME }`:** the lambda returned a string instead of drawing it. Compiles (the value is dropped, `Unit` expected), shows an empty line. Needs `{ Text(...) }`.
- **`{ //github.com/... }`:** `//` started a comment, the closing `}` went into it → unbalanced braces. A string literal needs quotes.
- **`AboutSettings` written but never called** in `SettingsScreen` → nothing on screen.
- **Auto-import `android.provider.Settings`** appeared while typing "Settings" — unused, removed.
- **`stats = LibraryStats`:** the class name instead of the variable `libraryStats` → "Classifier 'LibraryStats' does not have a companion object". Kotlin is case-sensitive.

### Known issues / next steps
- `LocalClipboardManager` is deprecated (compiler warning): `LocalClipboard` with the suspend `setClipEntry(ClipEntry(...))` replaces it, needs a coroutine (`rememberCoroutineScope`).
- The gear is still only on the Queue tab, and the top row there is crowded; Shuffle/Repeat could become icons.
- Subheadings "Theme"/"Mode" use `titleMedium`, larger than the section title (`titleSmall`).
- Listening statistics → IDEAS.md #13.

---

## 2026-11-29 — Copy version: LocalClipboard instead of deprecated LocalClipboardManager

### Changed: `AboutSettings()` uses the new clipboard API
- `LocalClipboardManager` (deprecated, compiler warning) → `val clipboard = LocalClipboard.current`.
- `clipboard.setClipEntry(...)` is a `suspend` function: it can't be called directly from the `clickable` lambda. `val scope = rememberCoroutineScope()` at the top of the composable, then `Modifier.clickable { scope.launch { ... } }`. The scope is tied to the composable: leaving composition cancels the coroutine.
- The entry: `ClipData.newPlainText("Version", BuildConfig.VERSION_NAME).toClipEntry()`. `ClipData` is the Android clipboard object (the label is for the system, it isn't pasted), `toClipEntry()` wraps it into the Compose `ClipEntry`.
- Imports: `android.content.ClipData`, `LocalClipboard`, `toClipEntry`, `rememberCoroutineScope`, `kotlinx.coroutines.launch`; `AnnotatedString` and `LocalClipboardManager` removed.

### Known issues / next steps
- No feedback after copying on Android 12 and older (13+ shows a system popup); a Snackbar via `showMessage` if needed.
- The gear is still only on the Queue tab, and the top row there is crowded; Shuffle/Repeat could become icons.
- Subheadings "Theme"/"Mode" use `titleMedium`, larger than the section title (`titleSmall`).

---

## 2026-11-29 — Lyrics from LRCLIB: OkHttp, raw text on "Now", in-memory cache

### Added: OkHttp and the `INTERNET` permission
- `libs.versions.toml`: `okhttp = "5.4.0"` in `[versions]` and `okhttp = { module = "com.squareup.okhttp3:okhttp", version.ref = "okhttp" }` in `[libraries]`; `implementation(libs.okhttp)` in `app/build.gradle.kts`. Why not Retrofit/Ktor: see "Lyrics: plain OkHttp, state on the Now screen" in DECISIONS.md.
- Manifest: `<uses-permission android:name="android.permission.INTERNET" />`. A normal permission: granted at install, no dialog.

### Added: `Lyrics.kt`
- **`LrcLibResponse`:** `@Serializable` model of the `/api/get` answer (`id: Long`, `trackName`, `artistName`, `instrumental`, `plainLyrics?`, `syncedLyrics?`), every field with a default so a missing field doesn't break parsing.
- **`sealed interface LyricsResult`:** `Loading`, `NotFound`, `Instrumental` (`data object`) and `Found(plain?, synced?)`, `Error(message)` (`data class`). `Found` keeps only the texts: the screen doesn't need to know LRCLIB's format.
- **File-level helpers:** `private val httpClient by lazy { OkHttpClient() }` (one client per app, it holds a connection pool; `by lazy` = the `@Volatile` + double check from `YorozuyaDatabase.get()` in one word), `private val lyricsJson = Json { ignoreUnknownKeys = true }`, `USER_AGENT = "Yorozuya/${BuildConfig.VERSION_NAME} ($REPO_URL)"`. `REPO_URL` in `SettingsScreen.kt` lost `private` to be shared.
- **`suspend fun fetchLyrics(track)`:**
  - `track.artist == null` → `NotFound` before any network call; after the check `track.artist` is smart-cast to `String`.
  - The rest in `withContext(Dispatchers.IO)`: `"https://lrclib.net/api/get".toHttpUrl().newBuilder()` + `addQueryParameter` (escapes spaces and `&`), `duration` = `track.duration / 1000`, `album_name` added only inside `if (track.album != null)` — so the builder is kept in a `val` and built after the `if`.
  - `Request.Builder().url(...).header("User-Agent", USER_AGENT)`, then `httpClient.newCall(request).execute().use { response -> when { ... } }`: `use` closes the `Response`. `404` → `NotFound`, other non-2xx → `Error("HTTP code")`, otherwise `response.body.string()` → `lyricsJson.decodeFromString`, then `instrumental` → `Instrumental`, both texts `isNullOrBlank()` → `NotFound`, else `Found`.
  - `try` is an expression: `catch (e: IOException)` and `catch (e: SerializationException)` return `Error`. No `catch (e: Exception)`, so `CancellationException` passes through by itself.
  - The `when` is the last expression of `use { }` — no `return` inside lambdas.
- **`object LyricsCache`:** private `mutableMapOf<Long, LyricsResult>()`, `get(trackId) = cache[trackId]`, `put(trackId, result)` skips `Error` and `Loading` — the rule lives in one place. Plain map, so main thread only.

### Changed: `NowPlayingScreen` shows the lyrics
- `val lyrics by produceState<LyricsResult>(initialValue = LyricsCache.get(track.id) ?: Loading, track.id) { ... }` after the early `return` for `track == null`, so `track` is non-null. Explicit `<LyricsResult>`, otherwise the type would be `Loading` only.
- Body: cached → `value = cached; return@produceState` (labeled return leaves only the lambda); otherwise `value = Loading`, `fetchLyrics`, `LyricsCache.put`, `value = result`. Back on the main thread after `fetchLyrics`, so touching the cache is safe.
- `initialValue` from the cache: returning to the tab shows the lyrics on the first frame without a "Loading" flash.
- `Spacer(Modifier.weight(1f))` replaced with `Box(Modifier.weight(1f).padding(vertical = 16.dp).fillMaxWidth().verticalScroll(rememberScrollState()))`: `weight` sets the height from outside, scrolling works inside it; on the `Column` itself the two would crash (infinite height vs weight). Controls stay at the bottom.
- `when (val l = lyrics)` over the five variants, no `else`; `l` because a `by` property can't be smart-cast. `Found` → `Text(l.plain?.takeIf { it.isNotBlank() } ?: l.synced ?: "")` (synced text still with its `[mm:ss.xx]` stamps).
- Checked on the device: lyrics appear, no new `Fetching:` in Logcat after switching tabs, an earlier track's lyrics come from the cache.

### Bugs fixed during development
- **Retrofit + Gson + `logging-interceptor` 4.12 instead of OkHttp**, with versions only in `[versions]`: no `[libraries]` entries → `libs.retrofit` didn't exist. The catalog needs both: a version name and a library that refers to it via `version.ref`.
- **URL without the path** (`"https://lrclib.net"`) after a cleanup: compiles, the home page answers 200 with HTML, parsing fails → always `Error`.
- **Old lyrics stayed on screen after a track change.** `produceState` = `remember { mutableStateOf(initial) }` + `LaunchedEffect(key)`: the key restarts only the coroutine, the state keeps the previous value. Fixed by `value = Loading` before the request. It was then lost once more when the redundant `else` around it was removed — invisible on a fast network, shows up in airplane mode.
- **Unused auto-import `android.hardware.LutProperties`** in `NowPlayingScreen.kt`, removed.

### Known issues / next steps
- Synced display: parse `syncedLyrics` into `(time, line)` and highlight the current line by the player position (0.3).
- The lyrics area is small under a full-width cover; a cover ↔ lyrics toggle when styling.
- `execute()` is blocking and isn't cancelled with the coroutine: a stale request still finishes on fast skipping (`okhttp-coroutines` later if needed).
- `Found` may carry `""` in one of the fields; the screen handles it with `takeIf`, normalizing in `fetchLyrics` would be cleaner.
- `NotFound` is cached until restart; revisit with the metadata override table (0.4).
- Short texts ("Instrumental", "Lyrics not found") are left-aligned in a centered column.
- Unrelated: `AcceptedResultBuilder(MediaSession)` constructor deprecated warning in `PlaybackService.kt:246`.

---

## 2026-11-30 — Lyrics replace the artwork, new "Now" layout, synced lyrics parser

### Changed: lyrics are shown instead of the artwork
- `var showLyrics by remember { mutableStateOf(false) }` in `NowPlayingScreen`. A `var` with `by` also needs the `setValue` import (the delegate's `getValue`/`setValue` are extension operators). Plain `remember`: the mode resets to the artwork on a tab switch.
- `if (showLyrics) LyricsView(...) else Box(square artwork)`: one or the other, never both. Both the square and the lyrics have `.clickable { showLyrics = !showLyrics }`.
- `LyricsView` is a direct child of the `Column` with `Modifier.weight(1f).fillMaxWidth()`: lyrics stretch from the top icon row down to the title. `weight` only exists in `ColumnScope`/`RowScope`; inside a `Box` lambda the outer `Column`'s scope is hidden (`@LayoutScopeMarker` is a DSL marker).
- `Spacer(Modifier.weight(1f))` under the album only `if (!showLyrics)`: with two `weight(1f)` children the `Column` would split the space in half.
- New `@Composable fun LyricsView(lyrics, modifier)`: `Box(modifier.verticalScroll(rememberScrollState()))` + the `when` over `LyricsResult`. A plain parameter can be smart-cast, so the `val l = lyrics` copy is gone.
- Icon `ic_lyrics.xml` (Vector Asset). `contentDescription` follows the mode: "Show artwork" / "Show lyrics".

### Changed: "Now" layout follows the concept art
- Top row `Row(Arrangement.End)` with the `ic_lyrics` button; text options for lyrics mode go before it (TODO).
- Row above the slider: ♡, `Spacer(Modifier.weight(1f))`, shuffle, repeat (moved from the bottom row together with their `showMessage`). `weight` in a `Row` pushes the buttons to the edges.
- Bottom row: previous, play/pause, next with `SpaceEvenly`.
- `PlayerSeekBar` unchanged (time labels stay under the slider).

### Added: `parseSyncedLyrics` in `Lyrics.kt`
- `data class LyricLine(timeMs: Long, text: String)`; empty `text` = instrumental pause.
- `private val LRC_LINE = Regex("""^\[(\d+):(\d+)\.(\d+)]\s*(.*)$""")`: raw string (no `\\`), compiled once at file level. Groups: minutes, seconds, fraction, text.
- `synced.lines().mapNotNull { line -> LRC_LINE.find(line)?.let { match -> ... } }`: lines that don't match return `null` and are dropped. `val (min, sec, frac, text) = match.destructured`.
- Fraction: `frac.padEnd(3, '0').take(3).toLong()` — `.34` (centiseconds) → 340, `.345` → 345, `.3` → 300. Time = `min * 60_000 + sec * 1000 + ms`.
- Not yet used by the screen.

### Added: first unit tests, `src/test/.../LyricsParserTest.kt`
- JUnit 4 (`testImplementation(libs.junit)` was already there). Six tests: plain line, line without text, metadata/untagged lines skipped, fraction normalization, several lines in order (raw string + `trimIndent()`), `\r\n` line endings.
- Function names in backticks (`` fun `plain line is parsed`() ``); `assertEquals(expected, actual)`; `data class` equality lets whole lists be compared.
- Run from the gutter in Android Studio or `./gradlew :app:testDebugUnitTest`. All six pass.

### Bugs fixed during development
- **Two separate `if`s** (`if (showLyrics) LyricsView` + `if (artwork != null) Image`): the artwork was drawn on top of the lyrics. Fixed with `if / else if / else`.
- **`LyricsView` placed inside the artwork `Box`** with `Modifier.weight(1f)` → doesn't compile (no `weight` in `BoxScope`). Moved out as the other branch of `if (showLyrics)`.
- **`.clickable()` without arguments**, **`IconButton` without content** → compile errors (required `onClick` / `content`).
- **Old lyrics `Box` half-removed:** the empty `Box(weight(1f))` stayed and split the space with the new `Spacer`.
- **`.padding()` with no arguments** compiles but is `0.dp`.
- **Parser:** regex declared as `regex` but used as `LRC_LINE`; named argument `timestampMs =` for the field `timeMs`.
- **Test file in `src/main`** (JUnit is not on the main classpath) and class named `ExampleUnitTest` (redeclaration next to the example test). Moved to `src/test`, renamed `LyricsParserTest`.

### Known issues / next steps
- Use the parser in `LyricsView`, highlight the current line, tap a line to seek (replaces the tap-to-artwork click).
- Background from the artwork: Settings option, Palette vs blur.
- Several timestamps on one LRC line aren't supported yet.
- Text options row in lyrics mode (alignment, font, size, sync editor button).
- Ripple covers the whole lyrics area on tap.

## 2026-12-01 — Synced lyrics on "Now": highlight, auto-scroll, tap to seek; background from the artwork

### Changed: `LyricsView` shows synced lines
- The `when` over `LyricsResult` is the top level now; each branch picks its own container. Short messages in a plain `Box(modifier)`, plain text in `Box(modifier.verticalScroll(...))`, synced lyrics in a `LazyColumn(modifier)`. A `LazyColumn` inside `verticalScroll` would crash (infinite height).
- `val lines = remember(lyrics) { parseSyncedLyrics(lyrics.synced) }`: parsed once per result. `lyrics.synced` needs no `!!` — `isNullOrBlank()` has a contract that smart-casts it.
- Empty line (instrumental pause) shown as `"♪"` via `ifBlank`.

### Added: current line highlight and auto-scroll
- Parameter `positionMs: () -> Long`, call site passes `{ player.position }`: the position is read inside `LyricsView`, so `NowPlayingScreen` doesn't recompose on every poll.
- `val currentIndex by remember(lines) { derivedStateOf { lines.indexOfLast { it.timeMs <= positionMs() } } }`: `-1` before the first line; recomposition only when the line changes.
- `itemsIndexed`: current line `primary` + `FontWeight.Bold`, others `onSurfaceVariant`.
- `val listState = remember(lyrics) { LazyListState() }`; `LaunchedEffect(lyrics, currentIndex)` waits for `viewportSize.height > 0` (`snapshotFlow { }.first { }`) and calls `animateScrollToItem(currentIndex, -height / 3)` — the line sits at a third of the height.

### Added: tap a line to seek
- `onSeek: (Long) -> Unit`, the screen passes `{ ms -> player.seekTo(ms); player.position = ms }` (same as `SeekBar`: the highlight moves at once, also on pause).
- Each line: `Modifier.fillMaxWidth().clickable { onSeek(line.timeMs) }.padding(vertical = 4.dp)` — padding after `clickable` is part of the tap area.
- The whole-area `.clickable` that switched back to the artwork is gone; the `ic_lyrics` button is the way back.

### Added: background from the artwork (Settings → Appearance)
- `NowPlayingScreen` content wrapped in `Box(modifier.fillMaxSize())`: layers background → scrim → `Column` (padding moved to the `Column`, so the background reaches the edges). Layers use `matchParentSize()`.
- Scrim: `Box(matchParentSize().background(colorScheme.surface.copy(alpha = 0.6f)))`, always drawn; keeps theme text readable in light and dark mode.
- Blur: `Image(artwork, ContentScale.Crop, Modifier.matchParentSize().blur(40.dp))`.
- Color: new dependency `androidx.palette:palette-ktx:1.0.0`; `rememberArtworkColor(artwork)` in `Artwork.kt` — `produceState` + `withContext(Dispatchers.Default)`, `Palette.from(artwork.asAndroidBitmap()).generate()`, `vibrantSwatch ?: dominantSwatch`, resets to `null` when there is no artwork. Gets the artwork only in Color mode (`takeIf`).
- `enum class NowBackground(label) { NONE, COLOR, BLUR }` in `AppTheme.kt`; `ThemeSettings.nowBackground` (prefs key `nowBackground`, default `BLUR`) + `updateNowBackground()`; segmented row "Now playing background" in `AppearanceSettings`; `MainActivity` passes `themeSettings.nowBackground`. A `when` over the enum picks the layer (`NONE -> {}` required: `when` over an enum must be exhaustive).

### Bugs fixed during development
- **Two `animateScrollToItem` calls in a row** (top, then offset): `suspend` waits for each animation → the list jerked on every line. One call with `scrollOffset`.
- **Review fixes:** `player.position` read in `NowPlayingScreen` recomposed the whole screen twice a second → position lambda + `derivedStateOf`. `rememberLazyListState()` without a key kept the old scroll when the next track came from `LyricsCache` (`Found → Found`, no `Loading` in between) → `remember(lyrics) { LazyListState() }`. Viewport height could be `0` on the first effect run → wait for it.
- **Missing `}` of the new `Box`**: `LyricsView` became a local function → "Unresolved reference" before its declaration.
- **Wrong auto-imports:** `android.graphics.Color` instead of Compose `Color` ("Too many arguments for constructor"), `android.media.Image` clashing with Compose `Image`.
- **`if (useColorBackground && artworkColor)`**: no truthiness in Kotlin → `artworkColor != null`.
- **Copy-paste in settings:** `AppTheme.entries.find` for `nowBackground` → type inferred as `Enum<*>`, error only in `MainActivity`; the segmented row still iterated `ThemeMode` (would compile after the first fix and show a second theme-mode switch). Missing `private set` added.

### Known issues / next steps
- Manual lyrics offset (last item of 0.3).
- Auto-scroll pulls the list back while the user scrolls it by hand: pause it while `isScrollInProgress`.
- Highlight can lag up to 500 ms (position poll); poll faster only while lyrics are shown, if noticeable.
- Optional: `animateColorAsState` for a smooth color change between tracks.
- Text options row in lyrics mode (alignment, font, size, sync editor button).
- Several timestamps on one LRC line still unsupported.

## 2026-12-04 — Manual lyrics offset, saved per track in Room

### Added: offset applied to the synced lyrics
- `LyricsView` got `offsetMs: Long`. A line becomes current at `line.timeMs + offsetMs` (`offsetMs > 0` = lyrics appear later); a tap on a line seeks to the same shifted time, clamped with `coerceAtLeast(0)` so a negative offset can't seek before the start.
- `remember(lines, offsetMs) { derivedStateOf { ... } }`: `offsetMs` is a plain `Long`, not a `State`, so `derivedStateOf` can't see it change; as a `remember` key it rebuilds the derived state on every new offset.

### Added: offset controls in the "Now" top row
- Only in lyrics mode, left of the `ic_lyrics` button: `−` / value / `+`, step 100 ms; a tap on the value resets it to 0.
- Value text: `String.format(Locale.US, "%+.1fs", offsetMs / 1000.0)` — `+` always shows the sign, `Locale.US` keeps the decimal point on a Russian-locale phone.
- `Row(verticalAlignment = Alignment.CenterVertically)`: the text is centered between the 48 dp `IconButton`s.
- New vector drawables `ic_add.xml`, `ic_remove.xml`: the project has no `material-icons` library, all icons are XML in `res/drawable` and go through `painterResource`.

### Added: `lyrics_offsets` table (database version 4)
- `LyricsOffsetEntity(trackId, offsetMs)`, `trackId` is the primary key (same key as favorites).
- `LyricsOffsetDao`: `observe(trackId): Flow<Long?>` (`null` = no row), `@Upsert suspend fun set(entity)`, `suspend fun remove(trackId)`. Offset 0 deletes the row, so the table holds only real adjustments.
- `YorozuyaDatabase`: entity added, `version = 4`, `AutoMigration(from = 3, to = 4)`; schema `app/schemas/.../4.json` exported (commit it: the next AutoMigration diffs against it).
- `AppScaffold`: `remember(currentTrackId) { if (currentTrackId == null) flowOf(null) else dao.observe(currentTrackId) }.collectAsState(initial = null)`; `onLyricsOffsetChange` launches `remove` / `set` for the current track (`currentTrack?.id ?: return@launch`). `NowPlayingScreen` gets `offsetMs = lyricsOffset ?: 0L` and `onOffsetChange` — the database is the only source of truth, the screen holds no offset state.

### Bugs fixed during development
- **`Icons.Default.Add/Remove`** unresolved: no icons library → own vector drawables.
- **`"%+1.fs"`** (width 1, precision 0) instead of `"%+.1fs"`: the value showed whole seconds only.
- **`String.format(Locale.US, "%+.1fs".format(x))`**: formatted twice — the inner `format` already used the phone locale, the outer one got a finished string as the pattern. Pattern and value now go into one call.
- **`@Upsert fun set`** without `suspend`: Room would generate a blocking call, and a database query on the main thread throws.
- **`LyricsOffsetDao.observe()`**: called on the interface (type) instead of the `lyricsOffsetDao` instance, without the track id.
- **`onOffsetChange = onLyricsOffsetChange ?: 0L`**: Elvis on a non-null function → common type `Any`, type mismatch.
- **`val id`** at `AppScaffold` level shadowed the `id` parameters of lambdas below → renamed `currentTrackId`.

### Changed: adaptive position poll
- `PlayerState.fastPolling` (`mutableStateOf(false)`): a screen that needs a precise position asks for faster polling.
- The poll loop in `rememberPlayerState` has `state.fastPolling` as a third `LaunchedEffect` key (the loop restarts at once on a switch) and waits `if (state.fastPolling) 100.milliseconds else 500.milliseconds`. The lyrics highlight now lags at most 100 ms.
- `NowPlayingScreen`: `DisposableEffect(showLyrics) { player.fastPolling = showLyrics; onDispose { player.fastPolling = false } }`. On a key change `onDispose` runs first, then the body again, so the flag always equals `showLyrics`; leaving the tab (or the early `return` when the track becomes `null`) runs only `onDispose`. A `LaunchedEffect` has no exit block, so the flag would stay `true` after a tab switch.
- Not per-frame / zero delay: Player has no position callback, polling every frame would wake the main thread and recompose the slider 60–120 times a second for nothing. The lyrics editor will read `controller.currentPosition` directly when stamping, so stamps are exact at any interval.

### Known issues / next steps
- Offsets are not in the backup yet (would match tracks by path + file name, like favorites).
- Rapid taps could in theory lose a step: the next tap may read `offsetMs` before the Flow re-emits the written value.
- Offset buttons are shown even without synced lyrics, where they do nothing.
- Polish left from 0.3: pause auto-scroll while the user drags, `animateColorAsState` for the background.
- The poll loop still runs while paused.
- Next: lyrics editor (`conceptArt/LyricsEditor.png`), stage 1 — screen over the tabs, ✕/✓, Plain/Synced tabs, Plain text field.

## 2026-12-05 / 2026-12-06 — Lyrics editor: screen, Plain tab, Synced tab with tap-to-stamp

### Added: lyrics editor screen (stage 1)
- `LyricsEditorScreen.kt`: a screen over the tabs, like Settings. Top row: ✕ · `Plain | Synced` (`SingleChoiceSegmentedButtonRow`, `weight(1f)` between the icons) · ✓. `BackHandler` closes it. ✓ only closes for now (saving is stage 3).
- Plain tab: `OutlinedTextField` with the whole lyrics, `weight(1f)` fills the height. Text in `rememberSaveable`, survives rotation.
- Opened by `ic_edit` in the "Now" top row (lyrics mode only): `NowPlayingScreen` got `onEditLyrics`.
- `AppScaffold`: `lyricsEditorTrack: Track?` instead of a Boolean flag (null = closed): the editor stays on the track it was opened for even if playback moves on. Initial text from `LyricsCache`: `Found` → `synced ?: plain ?: ""`. The bottom bar (mini player + navigation) is hidden while the editor is open: a tab tap would silently drop the edits.
- New icons `ic_close`, `ic_check`.

### Changed: `showLyrics` hoisted to `AppScaffold`
- It lived in `remember` inside `NowPlayingScreen`, which leaves composition when the editor opens (and on every tab switch), so "Now" came back on the artwork. Now `NowPlayingScreen(showLyrics, onToggleLyrics)`, same pattern as `isFavorite` / `onToggleFavorite`. Side effect: lyrics mode survives tab switches too.

### Added: editor model (stage 2A), unit-tested
- `LyricsEditorModel.kt`: `EditorLine(timeMs: Long?, text)` — `null` = not stamped yet (`LyricLine` needs a time, so its own class).
- `formatLrcTime(ms)` → `"mm:ss.cc"` (truncated, minutes not wrapped). `textToEditorLines(text)`: drops metadata tags (`[ar: ...]`) and trailing blank lines, keeps blank lines in the middle (instrumental pause), trims. `editorLinesToText(lines)`: stamped pause = `[mm:ss.cc]` without a trailing space.
- `Lyrics.kt`: `parseLrcLine(line): LyricLine?` extracted from `parseSyncedLyrics`, which is now `lines().mapNotNull(::parseLrcLine)`.
- `LyricsEditorModelTest`: format, parsing, metadata, blank lines, serialization, round trip (Plain → Synced → Plain doesn't change the text), `withTime`.

### Added: tab link (stage 2B)
- `text` is the single source of truth; `val lines = remember(text) { textToEditorLines(text) }`. A stamp builds a new list and writes `text = editorLinesToText(...)`. No second state to sync between tabs, rotation-safe without a custom `Saver`; ms are truncated to centiseconds (LRC precision).

### Added: the editor drives playback (stage 2C1)
- Stamping and seeking work only in an editing session: started by the editor's own ▶, `active = started && player.currentTrackId == track.id` (the notification's "next" can still switch tracks).
- `PlayerState.playFromStart(trackId): Boolean` — seek to the track inside the current queue; not in the queue → message, the queue is never replaced.
- The track **pauses at its end** instead of moving on: ExoPlayer's `pauseAtEndOfMediaItems`, reachable only in the service → new custom session command `SET_PAUSE_AT_END` (same pattern as `stopCommand`; allowed in `onConnect`, handled in `onCustomCommand`; argument `enabled` in a `Bundle`). Constants `PlaybackService.CMD_PAUSE_AT_END` / `ARG_ENABLED` are shared with `PlayerState.setPauseAtEnd(enabled)`. The service keeps the `ExoPlayer` in a field, no cast from `session.player`.
- `DisposableEffect(started) { if (started) setPauseAtEnd(true); onDispose { setPauseAtEnd(false) } }` — derived from state, so it re-applies after recreation and resets on close. `DisposableEffect(Unit)` turns `fastPolling` on while the editor is open.
- ▶ near the end (≤ 500 ms) seeks to 0 first: after the pause at the end, `play()` alone would move to the next item.
- `EditorPlayerBar` (private composable, Synced tab only): `PlayerSeekBar` (drag) while active, ⏪ / ⏩ ∓5 s (`enabled = active`), ▶/⏸. New icons `ic_timer`, `ic_fast_rewind`, `ic_fast_forward`.

### Added: cards and tap-to-stamp (stage 2C2)
- `EditorLineCard` (private composable): `OutlinedCard` → stopwatch + time | `VerticalDivider` | text (`♪` for a pause) | ▶ (only for stamped lines). The card knows nothing about text or player: `onSelect`, `onStamp`, `onPlay` callbacks.
- `List<EditorLine>.withTime(index, ms)` extension (`mapIndexed` + `copy`); out-of-range index changes nothing.
- `PlayerState.currentPositionNow()` = `controller.currentPosition`: a stamp uses the exact position, not the polled one.
- Active line (`activeIndex`, `rememberSaveable`): highlighted border (`BorderStroke(2.dp, primary)`), moves to the next line after a stamp, a tap on a card selects it; `LaunchedEffect(activeIndex)` scrolls so the just-stamped line stays visible on top. `listState` lives outside the tab `when`, so the scroll survives Plain ↔ Synced.

### Bugs fixed during development
- **`weight(1f)` on the top `Row`** of the editor stretched the bar over the whole screen: `weight` goes on the child that should take the free space (tabs in the `Row`, text field in the `Column`).
- **`IconButton()` without `onClick`**, **`OutlinedTextField` without `value`/`onValueChange`**: required parameters.
- **Two independent `if`s** (editor, then settings/tab) drew the editor on top of the "Now" screen: `else if`.
- **`{ showLyrics != showLyrics }`**: a comparison, not an assignment — the toggle did nothing.
- **Stamped pause serialized as `"[00:04.00] "`**: trailing space broke the round trip (caught by a test).
- **`IconButton(R.drawable.x)` inside a `Button`**, **`formatLrcTime(position.toInt())`**: type mismatches.
- **`setPauseAtEnd(true)` in `onClick`** would be lost after recreation (`onDispose` resets it, `started` stays true) → moved into `DisposableEffect(started)`.
- **`OutlinedCard(...)` without a content lambda**, the `Row` placed after it instead of inside.

### Known issues / next steps
- **Rotation** recreates the Activity: `AppScaffold` state in `remember` is lost (back to the Queue tab, editor closed), and in landscape the square artwork covers the "Now" screen. Decided: lock portrait + `rememberSaveable` (see DECISIONS / Chat.md). Next session.
- Stage C3: fine-tune a stamp ±100 ms, optional reaction-time lead.
- Stage 3: save edited lyrics in Room; stage 4: LRCLIB search.
- ✕ discards without asking ("Discard changes?" dialog later).

## 2026-12-06 — Portrait lock, stamp fine-tune, user lyrics in Room, LRCLIB search, paste / open `.lrc`

### Changed: portrait only, navigation state survives recreation
- `android:screenOrientation="portrait"` on `MainActivity` (lint warns: Android 16+ ignores it on ≥ 600 dp screens, fine for phones).
- `currentTab`, `showSettings`, `showLyrics` and the open editor are in `rememberSaveable`; the editor is kept as `lyricsEditorTrackId: Long?` (a `Track` doesn't fit in a `Bundle`) and looked up via `tracksById`. Tested by switching system dark mode: tab, lyrics, Settings, the editor and its text survive.

### Added: fine-tune a stamp ±100 ms (stage C3)
- Tap the stopwatch / time column of a card → a row with −/+ 100 ms under it (`adjustIndex: Int?`, one card at a time; works without an editing session, via `withTime`).
- Reaction-time lead (auto −200 ms) dropped: tested on the device, stamps land fine without it.

### Added: user lyrics saved in Room (stage 3)
- 3a: table `user_lyrics` (`UserLyricsEntity(trackId PK, plain?, synced?)`), `UserLyricsDao` (`suspend get`, `@Upsert set`, `remove`; no `Flow`: read once per track). DB version 4 → 5 via `AutoMigration`.
- 3b: `List<EditorLine>.shifted(deltaMs)` (stamped lines only, clamped at 0) and `editorTextToFound(text)` (empty → `null`; any stamp → `synced`, else `plain`; text normalized), +4 tests. The editor opens with the track's **offset baked into the times** (it shows what is heard). ✓ → `onLyricsSave` in `AppScaffold`: write or delete the `user_lyrics` row, update `LyricsCache`, delete the `lyrics_offsets` row (the offset is in the times now), close. `LyricsCache.remove(id)`.
- 3c: Now reads `LyricsCache` → `user_lyrics` → LRCLIB. `NowPlayingScreen(loadUserLyrics: suspend (Long) -> UserLyricsEntity?)` — the screen still knows nothing about the database.

### Added: LRCLIB search in the editor (stage 4)
- 4a: `searchLyrics(query): LyricsSearchResult` (`Success(items)` / `Error(message)`) on `/api/search?q=`; nothing found = `200` + `[]` = `Success(emptyList())`. Pure `parseSearchResponse(body)` + `LyricsSearchTest` (3 tests). `LrcLibResponse` got `albumName?`, `duration: Double`. `lrcLibRequest(url)` builds every LRCLIB request with the `User-Agent`.
- 4b: `LyricsSearchDialog.kt` — query prefilled with "title artist", searches on open, on the field's 🔍 and on the keyboard's Search key (`ImeAction.Search`). Results: title + Synced/Plain/Instrumental/No lyrics badge, "artist · album · duration"; dimmed when the duration is > 2 s off or there are no lyrics (not clickable then). Tap replaces the editor text with `synced ?: plain`. A new search cancels the previous `Job`.
- 4c: Plain tab bottom row: search · paste (`LocalClipboard.getClipEntry`) · open `.lrc` (`OpenDocument` with `*/*`, files > 1 MB refused, read as UTF-8) · clear (pushed right by `Spacer(weight(1f))`, disabled on empty text). One `replaceText` lambda resets `activeIndex` / `adjustIndex` for all four. New icons `ic_search`, `ic_content_paste`, `ic_folder_open`, `ic_clear_all`.

### Fixed: the keyboard covered the Plain text field
- Edge-to-edge + `targetSdk` 37: `adjustResize` no longer shrinks the window. `.imePadding()` on the editor root + `consumeWindowInsets(innerPadding)` on the `AppScaffold` `Box` (the IME inset includes the navigation bar, which `innerPadding` already counts). The field shrinks smoothly together with the keyboard animation.

### Bugs fixed during development
- **`lyricsOffset != 0L` with `Long?`**: `null != 0L` is true, then `shifted(null)` doesn't compile → `val offset = lyricsOffset ?: 0L` first.
- **`IconButton(onSave)`** with `onSave: (String) -> Unit`: `onClick` takes no arguments → `onClick = { onSave(text) }`.
- **`LyricsCache.put(id, found)` followed by `remove(id)`**: Now refetched the old LRCLIB lyrics.
- **Offset row not deleted on save**: the offset would be applied twice.
- **Two overlapping searches**: the slower old response could overwrite newer results and reset `loading` early → cancel the previous `Job`.
- **Blank `""` lyrics from LRCLIB** counted as present (badge "Synced", tap cleared the field) → `takeIf { it.isNotBlank() }`.
- **`val replaceText: (String) -> Unit { }`**: no `=` before the lambda, and declared in the dialog instead of the editor that owns the state.

### Changed: quick fixes from the backlog
- `fetchLyrics`: blank `plainLyrics` / `syncedLyrics` become `null` (`takeIf { it.isNotBlank() }`), so `Found` never carries `""`.
- Now top row: offset −/value/+ shown only when the lyrics are synced (`hasSynced = (lyrics as? LyricsResult.Found)?.synced != null`); ✏️ stays.
- Position polling stops while paused: the loop reads once and `break`s when `!isPlaying` (the effect restarts on play). A paused position changes only through events, so `Player.Listener.onEvents` updates `position` / `duration` after every event batch (seek, track change, ready).
- Now background in Color mode: `animateColorAsState(artworkColor ?: Color.Transparent, tween(600))` — the color flows between tracks and fades out for a track without artwork.

### Bugs fixed during development
- **`if (hasSynced) {` added above the old offset buttons** without removing them or closing the brace: two "−" buttons, and the rest of the screen ended up inside the top row → "Unresolved reference 'LyricsView'" far from the real mistake.

### Known issues / next steps
- Fetched LRCLIB lyrics are not stored on disk: after a restart they need the network again (IDEAS #16).
- User lyrics and offsets are not in the backup yet.
- `.lrc` files are read as UTF-8 only (Shift-JIS / GBK come out garbled).
- ✕ still discards without asking; no warning on ✓ about unstamped lines.

## 2026-12-06 (later) — Closing 0.2: library off the main thread, empty-list hints, queue end, notification metadata. Release 0.2.0

### Changed: `loadTracks` off the main thread
- `suspend fun loadTracks(context)` with the whole body in `withContext(Dispatchers.IO)`: the MediaStore query and the cursor walk block, so the function moves itself off the main thread (same as `fetchLyrics`). Callers stay as they are: `LaunchedEffect` is already a coroutine. `return` inside the `withContext` lambda isn't allowed → `return@withContext tracks`.

### Added: hints for an empty Queue list
- `libraryLoaded` flag in `AppScaffold`: an empty `allTracks` alone can't tell "still loading" from "no music".
- `QueueScreen` picks one of five states: no permission · loading (spinner) · no music on the device · the folder filter hides everything (+ **Show all songs**) · empty Favorites / playlist. `EmptyHint(text, modifier, actionLabel?, onAction)`, the text chosen with `when` as an expression.
- `LibraryFilter.clear()`: a selected folder that no longer has tracks isn't listed on the Folders tab, so its checkbox couldn't be unticked — the filter was stuck hiding everything.
- Backup import tells "Library is not loaded yet" from "No music on this device".

### Changed: what happens when the queue ends
- The old note (play does nothing in `STATE_ENDED`) was already gone: since the move to `MediaSessionService`, play requests go through `MediaSessionImpl` → `Util.handlePlayButtonAction`, which seeks to the start of the current item in `STATE_ENDED`.
- Decided: the end of the queue restarts the queue. `onPlaybackStateChanged(STATE_ENDED)` in the service → `mainHandler.post { pause(); seekTo(0, 0) }`: parked on the first item, paused, so every play button (app, notification, headset) starts the queue over. `pause()` first because `playWhenReady` stays `true` after the end. Skipped while `pauseAtEndOfMediaItems` is on (lyrics editor session); re-checks the state inside `post`.

### Added: title/artist/album in the notification for untagged files
- `Track.toMediaItem()` (in `Track.kt`): `uri`, `mediaId`, `MediaMetadata` (title, artist, album). Fields set on the item override the file's tags; `null` leaves them. `playQueue` uses `tracks.map(Track::toMediaItem)`.
- A queue restored by the service from ids has no titles → `fillRestoredMetadata()`: `serviceScope` (`SupervisorJob() + Dispatchers.Main`, cancelled in `onDestroy`) loads the library with `loadTracks`, maps the items with `withMetadata(item, byId)` and replaces them in **one** `replaceMediaItems` call (one queue update; same uri → ExoPlayer updates in place, playback isn't interrupted). `originalOrder` is filled too, or shuffle off would bring untitled items back. The queue is read after loading, so a queue started meanwhile isn't overwritten.

### Bugs fixed during development
- **`fillRestoredMetadata()` called inside `object : Player.Listener { }`**: the body of an anonymous object only declares members → "Expecting member declaration".
- **`items.map { item -> /* nothing */ }`**: a lambda without a value returns `Unit` → `List<Unit>` instead of `List<MediaItem>`.

### Release
- 0.2.0: `versionName = "0.2.0"`, `versionCode = 2`, tag `v0.2.0`. The tag already contains the lyrics work of 0.3 (developed in parallel); `versionName` goes to `"0.3.0-dev"` right after.

### Known issues / next steps
- 0.3: "Discard changes?" dialog, warning about unstamped lines, export `.lrc`, user lyrics + offsets in the backup, pause lyrics auto-scroll while dragging.
- Notification artwork for files without embedded art comes with 0.4 (`cover.jpg`, online covers).

## 2026-12-08 — Finishing 0.3: auto-scroll pause, editor dialogs, `.lrc` export, lyrics in the backup

### Changed: lyrics auto-scroll pauses while the user drags the list
- `LyricsView` (synced): `listState.interactionSource.collectIsDraggedAsState()` → `isDragged`. Not `isScrollInProgress`: it is also `true` during our own `animateScrollToItem`, so "user scrolls" and "we scroll" couldn't be told apart.
- `userScrolling` (`remember(lyrics)`): `LaunchedEffect(isDragged)` sets it `true` while dragged and back to `false` 3 s after release (`delay`). A new drag changes the key and cancels the pending `delay` by itself.
- `userScrolling` is a key of the scroll effect: when the pause ends, the list jumps back to the current line right away instead of waiting for the next one. A tap on a line (seek) isn't a drag, so it still scrolls at once.

### Added: "Discard changes?" in the lyrics editor
- `requestClose` lambda used by ✕ and `BackHandler`: text unchanged (`text != initialText` is false) → close at once, otherwise an `AlertDialog` (Discard / Keep editing). Flag `showDiscardDialog` in `rememberSaveable`. While the dialog is open, system back closes only the dialog (`onDismissRequest`).

### Added: warning on ✓ about unstamped lines
- `requestSave` on ✓: some lines stamped **and** some not → `AlertDialog` "N lines have no timestamp and won't be shown in synced lyrics" (Now drops lines without a timestamp). **Save anyway** → `onSave(text)`; **Stamp them** → Synced tab, `activeIndex` = first unstamped line (`indexOfFirst`, the existing `LaunchedEffect(activeIndex)` scrolls to it), `adjustIndex` reset. Text without any stamp saves as plain without asking. Singular "1 line has".

### Added: export `.lrc` from the editor
- `buildLrcFile(title, artist, album, text)` in `LyricsEditorModel.kt`: `[ti:]`, then `[ar:]` / `[al:]` only when not blank (`listOfNotNull` + `takeIf`), then the editor text normalized through `textToEditorLines` → `editorLinesToText` (old metadata tags dropped, lines trimmed, no trailing newline). Takes plain fields, not a `Track`: `android.net.Uri` inside `Track` is a stub in JVM tests. +4 tests (22 in `LyricsEditorModelTest`).
- Exports the current editor text (unsaved edits included; the offset is already baked in).
- `lrcExportLauncher` = `CreateDocument("application/octet-stream")` (with `text/plain` the provider may append `.txt` → `song.lrc.txt`); suggested name = audio file name with `.lrc` (`song.mp3` → `song.lrc`): players pick up a sidecar `.lrc` with the same name. Written as UTF-8 off the main thread. Button `ic_save` after "open `.lrc`", enabled on non-blank text. `lrcLauncher` renamed to `lrcImportLauncher`.

### Added: user lyrics and offsets in the backup
- `BackupFile.lyrics: List<BackupLyrics(track: BackupTrackRef, plain?, synced?)>` and `offsets: List<BackupOffset(track, offsetMs: Long)>`: two lists like the two tables (an offset also exists for LRCLIB lyrics). `BACKUP_VERSION` stays 1: old files read the new fields as empty (defaults), old app versions skip them (`ignoreUnknownKeys`).
- DAOs: `getAll()` and `insertIfAbsent` (`@Insert(IGNORE)`; the lyrics one returns `Long`) in `UserLyricsDao` and `LyricsOffsetDao`.
- `buildBackup` / `restoreBackup` take both DAOs. Import: tracks found by `TrackMatcher` like favorites; **what is already on the device wins**, so an old backup can't undo fresh edits. A really inserted lyrics row → `LyricsCache.remove(id)`, so Now shows it without a restart (offsets come through a `Flow` anyway). Counted into `matched` / `missing`.

### Bugs fixed during development
- **`requestClose` written but not used**: ✕ and `BackHandler` still called `onClose`.
- **`backupJson.encodeToString(buildLrcFile(...))`**: encoding a `String` as JSON wraps it in quotes and turns line breaks into `\n`.
- **`onClick = exportLrc`** (a launcher, not a function) and then **`onClick = { lrcExportLauncher }`**: compiles, but only mentions the object → nothing happens. Needs `.launch(name)`.
- **`getAll(trackId: Long): UserLyricsEntity?`** / **`: LyricsOffsetDao`**: "all rows" takes no parameter and returns a list of entities.
- **Offsets built as `BackupLyrics(entity.plain, ...)`**: copy-paste from the lyrics line.

### Known issues / next steps
- `CreateDocument` never overwrites: a second export into the same folder gives `song (1).lrc` (tapping the existing file in the dialog doesn't work on the test phone). Fix: a lyrics folder (`OpenDocumentTree` + persistable permission), deferred.
- The `.lrc` export opens the stream with the default `"w"` mode, which may not truncate an existing file; `"wt"` like the backup export.
- 0.3 is complete: next is the 0.3.0 release.

## 2026-12-12 — Lyrics folder: `.lrc` export overwrites instead of `song (1).lrc`

### Added: `LyricsFolderSettings.kt`
- `LyricsFolderSettings(prefs)` — same pattern as `ThemeSettings`: `uri: Uri?` is Compose state with a `private set`, `update(value)` sets it and writes prefs `lyrics` (`putString` / `remove` for `null`). `rememberLyricsFolderSettings()` creates it once in `AppScaffold`.
- Stores only the **tree Uri** (`content://...tree/...`), not a path: SAF never gives paths. `"...".toUri()` (core-ktx) turns the saved string back into a `Uri`.

### Added: picking the folder (`AppScaffold`)
- `folderLauncher` = `ActivityResultContracts.OpenDocumentTree()`, launched with `null` (no initial location). The picker grants access only until the process dies, so the result goes through `contentResolver.takePersistableUriPermission(uri, READ or WRITE)`: the system remembers the grant across restarts, we remember the Uri.
- A new pick releases the old grant first (an app may hold only a limited number). `releaseFolder` wraps `releasePersistableUriPermission` in `runCatching`: releasing a grant we don't hold (folder deleted, access revoked) throws `SecurityException`, and then there is nothing to release.
- `clearLyricsFolder`: release + `update(null)`.
- `lyricsFolderName = remember(lyricsFolder.uri) { DocumentFile.fromTreeUri(...)?.name }`; a set folder whose name can't be read shows "Folder unavailable", so it can still be cleared.

### Added: Settings → "Lyrics" section
- `LyricsSettings(lyricsFolderName, onPickFolder, onClearFolder)` between Appearance and Backup: one `ListItem` "Lyrics folder" (name / "Not set"), tap = pick; trailing `IconButton` (`ic_clear_all`) only when a folder is set. The `IconButton` consumes its own tap, so the row's `clickable` doesn't fire too.

### Changed: `.lrc` export in the editor
- `LyricsEditorScreen` takes `lyricsFolderUri: Uri?`.
- `writeLrc(uri)` — local `suspend` function shared by both paths (`buildLrcFile` + `openOutputStream(uri, "wt")` on IO); callers handle errors and messages.
- `exportLrc()` — local function behind the export button. No folder → `lrcExportLauncher` (`CreateDocument`) as before. Folder set → on `Dispatchers.IO`: `canWrite()`, `findFile(name) ?: createFile("application/octet-stream", name)`, `folder.name` (all are queries to the documents provider; `findFile` lists the whole folder). Returns `file to folder.name`, destructured into `val (target, folderName)`. `null` target → "Lyrics folder unavailable" + the "Save as" dialog as a fallback; otherwise `writeLrc` overwrites the file → "Saved to folder/song.lrc".
- New dependency: `androidx.documentfile:documentfile:1.1.0` (`DocumentFile` — a `File`-like wrapper over a SAF Uri).

### Bugs fixed during development
- **`update()` wrote prefs but not `uri`**: the state didn't change, the name appeared only after a restart.
- **`releasePersistableUriPermission` called twice instead of `take...`**: no grant was taken, and the next pick crashed on releasing a grant that didn't exist.
- **Autoimports `android.graphics.pdf.models.ListItem` and `okhttp3.internal.http2.Settings`** in `SettingsScreen.kt`: the first clashes with material3 `ListItem`.

### Known issues / next steps
- Flat folder: audio files with the same name in different folders share one `.lrc`.
- `.lrc` files in the folder aren't read on Now yet (sidecar `.lrc`, 0.5).

## 2026-12-13 — Override table ("Edit tags"), LRCLIB fallback search, tags from a search result

### Added: table `track_overrides` (DB 5 → 6)
- `TrackOverrideEntity(trackId PK, title?, artist?, album?)`: user tag corrections; the audio file is never changed. `null` field = the file's own tag. One row per track, AutoMigration 5 → 6 (`6.json` schema committed).
- `TrackOverrideDao`: `observeAll(): Flow<List<…>>` (not `suspend`: Room emits a new list on every change), `get(trackId)`, `set` (`@Upsert`), `remove`, `getAll()` + `insertIfAbsent(): Long` for the backup.

### Added: corrections applied in one place
- `Track.withOverride(o)` (expression body: `if (o == null) this else copy(title = o.title ?: title, …)`) and `List<Track>.withOverrides(overrides)` (no corrections → the same list object, nothing downstream recomputes).
- `AppScaffold`: `allTracks` → `rawTracks` (exactly what MediaStore gives); `overrides` collected from the `Flow`; `allTracks = remember(rawTracks, overrides) { rawTracks.withOverrides(overrides) }`. Everything that reads `allTracks` — lists, Now, LRCLIB, new queues — gets the corrected tags without changes. `rawTracksById` keeps the originals.
- Renamed by hand in two places, not with Shift+F6: the IDE rename would have changed every reader too.

### Added: "Edit tags" dialog
- `EditTagsDialog(original, current, hasOverride, onSave, onDismiss)`: three `OutlinedTextField`s (`rememberSaveable`) prefilled with the current values, the file tag as `placeholder` (visible only in an empty field, and empty means "file tag"). Save: nothing changed → just close; otherwise `buildOverride(...)`. Reset (enabled only with a correction) → `onSave(null)`. Reset + Cancel share a `Row` in the `dismissButton` slot.
- `buildOverride(original, title, artist, album)` + private `normalized(value, original)` in `TrackOverrideEntity.kt`: blank or equal to the file tag → `null`; all `null` → no row.
- Entry points: `ic_edit_tag` next to the heart on Now; "Edit tags" in the long-press `TrackActionsDialog`. State `editTagsTrackId` (`rememberSaveable`, an id like `lyricsEditorTrackId`).
- `onTagsSave(id, entity?)`: `LyricsCache.remove(id)` **before** the write (a cached `NotFound` must be gone when the new tags arrive), then `set` / `remove`.
- `produceState` of the Now lyrics is keyed by `track.title, track.artist, track.album` too: after an edit the id stays the same, but LRCLIB has to be asked again.

### Changed: notification follows the corrections (`PlaybackService`)
- `fillRestoredMetadata()` → `syncMetadata()`: `loadTracks` once, then `trackOverrideDao.observeAll().collect { overrides -> … }`. The first emission fills a queue restored from ids, every later one applies an Edit tags change. Both the queue (`replaceMediaItems`, same uri → playback continues) and `originalOrder` (or turning shuffle off would bring the old titles back). The loop ends with `serviceScope.cancel()` in `onDestroy`.
- `withMetadata(item, byId)` now replaces stale items, not only fills empty ones: `val fresh = byId[item.mediaId]?.toMediaItem() ?: return item`, unchanged → the same object, so `filled != items` stays `false`.
- Known limit: the service's library is loaded at its start; songs added later keep the metadata the app gave them.

### Added: LRCLIB fallback search
- Cause of "lyrics don't load though the editor's search finds the song": `/api/get` is a strict signature match (title + artist + album + duration ±2 s), `/api/search` is fuzzy.
- `fetchLyrics`: exact `/api/get` only when the artist is not blank; result `NotFound` (404, or blank lyrics) → `/api/search?track_name=…&artist_name=…` → `pickBestMatch(items, durationSec)?.toLyricsResult() ?: NotFound`. Network errors of the exact lookup return at once.
- `pickBestMatch`: results with lyrics and length within `MATCH_TOLERANCE_SEC = 5.0` (wider than LRCLIB's ±2 s on purpose: more near matches; small drift is fixed with the offset), sorted `compareBy({ synced is blank }, { distance })` → synced first, then closest. The editor's search dialog dims by the same constant.
- Refactors: `LrcLibResponse.toLyricsResult()` (shared mapping, blank = missing), private `runSearch(url)` shared by `searchLyrics` and the fallback.
- +5 tests in `LyricsSearchTest`; the "too far" test computes its length from the constant.

### Added: tags from a picked search result
- `LyricsSearchDialog.onPick(lyrics, item)` gives the whole `LrcLibResponse` too.
- `enum class TagField(label)`, `data class TagChange(field, old?, new)`, `tagChanges(title, artist, album, item)` in `LyricsEditorModel.kt` (strings, not `Track`: `Uri` is a stub in JVM tests): trimmed LRCLIB values, blank or equal ones skipped. +4 tests (41 in total).
- Editor: after a pick with differing tags → "Use tags from LRCLIB?" listing only those fields (`Artist: yoasobi → YOASOBI`); Replace → `onApplyTags(title, artist, album)` → `buildOverride` + `onTagsSave` in `AppScaffold`; Keep closes. Never automatic: LRCLIB tags are often romanized or from another release. `pendingTagChanges` in plain `remember` (doesn't fit a `Bundle`).

### Added: tag corrections in the backup
- `BackupOverride(track, title?, artist?, album?)`, `BackupFile.overrides`; `BACKUP_VERSION` stays 1. Import inserts only where the device has no correction; a really inserted row drops the track's `LyricsCache` entry.
- **Backup refs use the file tags**: export gets `rawTracksById`, import matches against `rawTracks`. `TrackMatcher` falls back to tags; on another device the corrections don't exist yet, so refs with corrected tags wouldn't be found.
- Settings → Backup subtitles: "favorites, playlists, lyrics and tag edits".

### Bugs fixed during development
- **`WHERE trackId` on `observeAll` instead of `get`**: KSP stopped the build ("Unused parameter: trackId") — good, without that check `get` would return any row.
- **Long-press "Edit tags" opened `currentTrack`** (the playing one) instead of the pressed `track`.
- **`IconButton()` without `onClick`** and a missing `onEditTags` parameter on Now.
- **`syncMetadata` kept the old `loadTracks(...).associateBy`** inside `collect`: the library was reloaded on every change and without corrections, so the notification always showed file tags.
- **Autoimports** `onVisibilityChangedNode` in `Backup.kt` (unused).

### Known issues / next steps
- Overrides are keyed by MediaStore id like the other tables: a rescanned file with a new id loses them (a backup restore finds it again by path).
- 0.4 continues: Coil, `cover.jpg`, MusicBrainz, "Fetch all", offline LRCLIB lyrics.

---

## 2026-12-13 — Cover art: Coil, cover.jpg, custom covers, MusicBrainz, "Fetch all"

### Added: Coil 3 for every cover
- Why: covers had no cache — `LazyColumn` drops rows that scroll away, so scrolling back decoded each cover from the file again ("♪" flicker).
- Coil can't read a picture embedded in an audio file, so it is taught through its extension points: `data class TrackArtwork(uri)` (own type, so only our code handles it), `TrackArtworkFetcher` (`loadThumbnail` at the size Coil asks for, `options.size.width.pxOrElse { 512 }`, `isSampled = true`) + `Factory`, `TrackArtworkKeyer` (without a keyer Coil doesn't memory-cache a custom type). Registered once in `MainActivity` with `setSingletonImageLoaderFactory { ImageLoader.Builder(it).components { … }.crossfade(true).build() }`.
- `ArtworkThumb` (lists, mini player) = "♪" `Text` under an `AsyncImage`; no `sizePx` any more, Coil takes the size from the layout. `rememberArtwork` (Now: square, blur, Palette) keeps its `ImageBitmap?` signature, inside `imageLoader.execute(request)` with `.size(sizePx)` and `.allowHardware(false)` (Palette reads pixels, a hardware bitmap can't be read).
- Build: Coil 3.7.0 pulled Compose 1.13 (Gradle picks the newest version on a conflict), which requires `compileSdk` 37.1: `release(37) { minorApiLevel = 1 }`, platform 37.1 installed, `composeBom` → `2026.12.00` so the BOM matches what is built. `targetSdk` stays 37.

### Found: `cover.jpg` costs nothing
- Experiment: a coverless track next to a `cover.jpg` shows it. `loadThumbnail` asks MediaProvider, which falls back to `cover.jpg` / `folder.jpg` / `albumart` images in the same folder. All coverless tracks of that folder get it (folder = album). No code written.

### Added: notification artwork loader (`TrackBitmapLoader`)
- Notification / lock screen showed embedded art only (ExoPlayer extracts `artworkData` from the tags), not `cover.jpg`.
- `toMediaItem()` sets `artworkUri` (the audio file, or the custom cover file); `TrackBitmapLoader : BitmapLoader by default` (interface delegation, `default = DataSourceBitmapLoader(context)` kept in a field): `loadBitmap` → `file://` to the default loader, anything else → `loadThumbnail` on a Guava `listeningDecorator(newSingleThreadExecutor())`. `loadBitmapFromMetadata` overridden for the order custom file → `artworkData` → `loadThumbnail` (Media3's default tries `artworkData` first, so a custom cover would lose). Wrapped in `CacheBitmapLoader`, set with `MediaSession.Builder.setBitmapLoader`, executor shut down in `onDestroy`. Not Coil: the service can start without the Activity, where the Coil singleton lives.

### Added: custom covers (table `custom_artwork`, DB 6 → 7)
- `CustomArtworkEntity(trackId PK, fileName)` (column `filename` via `@ColumnInfo`: the device DB was already migrated when the field was renamed), `CustomArtworkDao`: `observeAll()`, `setAll(rows)`, `remove`, `removeAll(ids)` (`IN (:ids)`), `countByFile`.
- `ArtworkStorage` (`object`): images copied into `filesDir/artwork` under a random UUID name (album tracks share one file; a new pick = new path, so Coil's cache never serves the old image); `save(context, uri)` copies a `content://` uri or downloads an `http(s)` one, deletes a half-written file on `IOException`; `deleteIfUnused` removes a file no row points to.
- `Track.customArtwork: File?`, `List<Track>.withCustomArtwork(rows, dir)`, `Track.artworkModel(): Any = customArtwork ?: TrackArtwork(uri)` — the priority custom > embedded > `cover.jpg` lives in this one line. `allTracks = rawTracks.withOverrides(…).withCustomArtwork(…)`.

### Changed: "Edit tags" → "Edit tags & cover"
- Top of `EditTagsDialog`: thumbnail with ✕ (only when there is something to remove) + "From phone" (Photo Picker `PickVisualMedia(ImageOnly)`, no permission) + "MusicBrainz"; "Apply to whole album (N tracks)" (same album + artist) when the cover changes. Applied on Save like tags; Cancel discards everything. Long-press item renamed.
- `CoverEdit(uri?, wholeAlbum)`, `onSave(override, tagsChanged, cover?)`: tags are written only when they changed (no needless LRCLIB re-fetch). `onEditSave` in `AppScaffold`: old file names read before the write, `save` + `setAll` or `removeAll`, then `deleteIfUnused`.
- `ArtworkThumb(model: Any, …)` + an overload by `Track`.

### Changed: notification follows custom covers
- `syncMetadata()` in `PlaybackService` listens to `combine(overrides, customArtwork)` and applies both.

### Added: MusicBrainz + Cover Art Archive
- `Http.kt`: `httpClient`, `USER_AGENT`, `appRequest(url)` moved out of `Lyrics.kt`, shared with MusicBrainz and Coil (`OkHttpNetworkFetcherFactory(callFactory = { httpClient })`, `coil-network-okhttp`).
- `MusicBrainz.kt`: private `@Serializable` models with `@SerialName("release-groups")` etc., `CoverCandidate(mbid, title, artist, year?, type?, score)`, `parseReleaseGroups`, `buildReleaseGroupQuery(album, artist?)` (Lucene, escapes `\` then `"`), `coverArtUrl(mbid, size)`, `searchCovers(query)` (`limit=12`; 503 → "MusicBrainz is busy, try again later"), `pickAutoCandidates` (score ≥ `AUTO_COVER_MIN_SCORE = 90`, first 3). `MusicBrainzTest`: 10 tests, 51 in total.
- `CoverSearchDialog`: album + artist fields, auto-search, IME Search, previous search cancelled, `LazyVerticalGrid(GridCells.Fixed(3))` of `front-250` thumbnails; a cell is clickable only once its image loaded (many release groups have no art). The pick goes into the same `pickedUri` as a phone image (`front-500`).
- MusicBrainz **search** answered 503 "currently busy" all evening while lookups by id and Cover Art Archive worked: their search server, not our code. Search results not seen on the device yet.

### Added: "Fetch all" on Now
- `ic_sync` in the top row (both modes), spinner while running. `onFetchAll(track)` in `AppScaffold` fills only what is **missing**: a cover only when the track has none (`customArtwork == null && !hasFileArtwork()` — `runCatching { loadThumbnail(64px) }`), saved for the current track; lyrics only when the cache isn't `Found` / `Instrumental` → `fetchLyrics`, cache, `lyricsReload++` (an extra key of Now's lyrics `produceState`). One snackbar with the outcome.

### Decided: online sources
- Deezer rejected (terms: no local copies of content, approved developers only). Also rejected: iTunes Search (promotional use only), Last.fm / Discogs / TheAudioDB (keys), Spotify (no storing). Rule: an API with risky terms or one that asks the user for keys is dropped outright. MusicBrainz + Cover Art Archive stay the only cover source.

### Bugs fixed during development
- **Gradle "didn't build" twice**: missing Coil imports in `MainActivity`; then the AAR metadata check (only `assemble` runs it, `compileDebugKotlin` doesn't) wanted `compileSdk` 37.1.
- **`remove` in `CustomArtworkDao` without `suspend`**: would throw "Cannot access database on the main thread" from the Save coroutine.
- **`tracksById` declared after `onEditSave`**, which used it; the lyrics editor's "Use tags from LRCLIB?" still called the renamed `onTagsSave`.
- **`LrcLibResponse` turned into `sponse`** while moving the HTTP helpers out of `Lyrics.kt`.
- **Version catalog entry mixed `module = "group"` with `name`** → "Invalid module notation".

### Known issues / next steps
- MusicBrainz search not device-tested yet (both the dialog and Fetch all's cover part).
- Custom covers aren't in the backup; rows/files of tracks deleted from the library stay.
- `ArtworkStorage.save` copies a picked photo whole, no downscaling.
- Next: offline LRCLIB lyrics (design accepted: table with the tags it was fetched with, NotFound retried after 30 days, Settings → "Clear lyrics cache").

## 2026-12-19 — Reliable cover search: query chain, artist discography, 503 retry

### Added: fallback chain in `searchCovers`
- `searchCovers(album, artist, title)` now tries three steps and stops at the first non-empty one: exact `releasegroup:"…" AND artist:"…"` → loose `releasegroup:(w1 w2) AND artist:"…"` → `/ws/2/recording?query=recording:"…" AND artist:"…"`, whose releases give their release groups (`distinctBy(mbid).take(12)`).
- The loose step splits the album on `[^\p{L}\p{N}]+` instead of escaping Lucene's special characters: outside a quoted phrase there are a dozen of them, and tokens of letters/digits need none. `\p{L}`/`\p{N}` are Unicode classes, so Japanese titles stay one token. Noise is cut by `SEARCH_MIN_SCORE = 50`.
- `CoverSearchResult.Success(items, step)` + `enum CoverSearchStep(label)`; the label goes above the grid ("Exact album match" / "Loose album match" / "Found by song" / "Artist discography"), so it is visible how far the search had to stretch.
- `pickAutoCandidates(items, step)` became an allowlist: only EXACT and LOOSE may be saved automatically by "Fetch all". A match found by song name can sit on a compilation, and a browsed discography has no score at all.
- Both call sites lost the `album.ifBlank { title }` hack; "Fetch all" keeps it deliberately (for a single the title *is* the album, and only the album steps auto-save).

### Added: one gate for all MusicBrainz traffic, with retries
- `mbSend(url)` is one attempt: waits out the rest of `MB_MIN_INTERVAL_MS`, returns `null` only on 503, throws on anything else. `mbGet(url)` runs up to three attempts 1.5 s apart inside `mbLimiter.withLock`.
- A `Mutex` (a suspending lock, not a blocked thread) keeps the 1 req/s rule for the whole app — the chain's steps, "Fetch all", artist search, discography — and keeps one request's retries together. `withLock`, `repeat` and `let` are all inline, so `return@withLock` out of the loop is allowed. `SystemClock.elapsedRealtime()` is monotonic; `currentTimeMillis` can jump backwards on a clock sync.
- Why retry: 503 "server is currently busy" is random load shedding, not a block — measured about half of the requests on a bad evening, search and browse alike. Three attempts turn ~50% into ~87%.
- `mbSafe(error, block)` holds the shared error handling: runs the block on IO and turns `IOException` / `SerializationException` into the caller's own `Error` type, with `error` passed as a constructor reference (`CoverSearchResult::Error`).

### Added: Artist mode — find the artist, browse the discography
- Why: MusicBrainz keeps an artist's primary name in its original script (杏里) and the latin form ("Anri") only as an **alias**, while `artist:"…"` matches the name field. A correctly typed latin name finds nothing and the app looks broken. Release-group search has no `alias` field at all, so no query chain can fix it.
- `buildArtistQuery(name)` = `(artist:"X" OR alias:"X" OR sortname:"X")` (parentheses are mandatory: `OR` binds loosest), `searchArtists(name)` (a blank name never leaves the app), `ArtistCandidate(mbid, name, sortName, disambiguation, country, type, score)`, `parseArtists`.
- `browseArtistReleaseGroups(mbid)`: a **browse** request `/ws/2/release-group?artist=<mbid>&inc=artist-credits&limit=100` — a relationship filter rather than a Lucene search; `inc` keeps the artist line in the cards; the answer uses the same `release-groups` key, so `parseReleaseGroups` is reused. Then pure `sortDiscography` (newest first, undated last).
- The artist list is **always** shown and never auto-picked: searching "Anri" returns "ANRI Requiem", a Synthesizer V character, at score 100 — above the singer at 99.
- Checked live: 杏里 has `release-group-count: 105` against a `BROWSE_LIMIT` of 100, so the grid says "First 100 releases only".

### Changed: the dialog explains itself
- Album / Artist segmented switch; a third "Song" field, so clearing the album searches by song alone. `SearchField`, `CoverResults`, `ArtistResults`, `ArtistRow` extracted; `CoverResults` is shared by search results and a discography.
- `SEARCH_COOLDOWN_SEC = 5`: after a request the Search button shows "Search (5)" and counts down (`LaunchedEffect(cooldown)` restarts on every change — a ticking counter without a loop). The same guard sits inside the trigger, because the keyboard's Search action would bypass a disabled button.
- Successful answers are cached for the life of the dialog (`Triple(album, artist, song)`, artists by name, discographies by mbid): a query already seen comes back instantly and skips the cooldown. Errors are never cached, so a hiccup doesn't stick.
- `launchRequest { }` holds the bookkeeping every request shares; `loading = true` is set **before** `scope.launch`, since the body starts a frame later and two triggers in one frame would both pass the guard.
- Manual `searchJob` cancellation dropped: nothing can start while a request runs.
- 13 new unit tests (65 in total).

## 2026-12-20 — Faster cover thumbnails, a friendlier grid, text limits on Now

### Changed: three times more covers in flight
- Measured first: one `front-250` thumbnail is 14–34 KB but takes 5–19 s. `coverartarchive.org` redirects in 0.4 s, `archive.org/download/…` redirects in 2.7 s, the file node answers in 1.7 s (sometimes 500s; one took 28 s). That is their latency, not our bandwidth — 5G changes nothing.
- What *was* ours: Coil's OkHttp fetcher calls `Call.await()`, which is `enqueue`, so OkHttp's `Dispatcher` limits apply — and its default `maxRequestsPerHost = 5` capped the whole grid at five covers, because every thumbnail's first hop goes to the same host. The shared client is now built with `maxRequestsPerHost = 15` and `ConnectionPool(16, 5 min)` so the connections to those three hosts are reused instead of evicted after five. MusicBrainz is unaffected: its own rule is enforced by the mutex.
- Coil 3.7 keeps a disk cache by default (`diskCacheLazy ?: lazy { singletonDiskCache() }`, checked in its sources), so coming back to an artist costs nothing.

### Changed: a cell says what is happening
- `ThumbState` (LOADING / LOADED / MISSING): a spinner while the request runs, `ic_close` when there is no image, the picture once it arrives; clickable only when loaded. A "no cover" 404 comes back in 0.4 s, so an artist with no art at all (Qwai) is obvious immediately instead of looking like a slow load — before this, both were an empty cell with "♪".
- Type chips All / Album / Single / EP over a discography (`ReleaseTypeFilter` + pure `List<CoverCandidate>.filterByType`): filtering happens on the list already fetched, so switching costs no request and fewer cells ask Cover Art Archive at all. Kept across artists on purpose — whoever looks for singles keeps looking for singles.

### Changed: long titles and tags on Now
- `basicMarquee()` on the title, `maxLines = 1` + ellipsis on artist and album. A long artist used to wrap over several lines and push the playback controls out of thumb reach.

### Known issues / next steps
- Cover Art Archive latency is theirs; beyond parallelism and caching there is nothing left to tune.
- Delete a song from the device: steps given 2026-12-20, not written yet (system `createDeleteRequest` dialog, our rows and the artwork file cleaned up, the track dropped from the queue *and* from the service's `originalOrder`).
- "Track info" window by long press: album artist and genre from MediaStore, release date / country / label / type from MusicBrainz, all overridable. Design accepted 2026-12-20.
- Writing corrections into the audio file itself (tags and embedded cover) deferred to 0.6 — see the decision in DECISIONS.md.
- Offline LRCLIB lyrics still pending; it and the extra tags both want DB 7 → 8, whichever lands first.

## 2026-12-23 — Deleting a song from the device

### Added: "Delete from device" in the long-press menu
- `TrackActionsDialog` got a red last row; `ActionRow` grew a `color: Color = Color.Unspecified` parameter — "unspecified" is not a color but "take whatever the theme gives", so every other row stays untouched.
- No confirmation dialog of our own: `MediaStore.createDeleteRequest(resolver, listOf(uri))` returns a `PendingIntent` launched through `ActivityResultContracts.StartIntentSenderForResult` + `IntentSenderRequest.Builder`, and the system asks for confirmation itself, naming the file. `minSdk = 33`, so no `RecoverableSecurityException` fallback is needed.
- `pendingDeleteId` is a **`rememberSaveable` id, not a `Track`**: the system may kill the activity while its own dialog is on top, and only Bundle-able values come back afterwards. Storing the id turned out simpler rather than a compromise — the whole cleanup only ever used `track.id`.
- On `RESULT_OK`: `player.forgetTrack(id)` → `rawTracks` filtered in place (no MediaStore re-query; `allTracks` and everything downstream recompute) → `LyricsCache.remove` → the rows. The artwork file name is read **before** `customArtworkDao.remove`, otherwise `countByFile` counts the row we are about to delete and `deleteIfUnused` keeps the file forever.
- Rows cleaned: override, user lyrics, lyrics offset, favorite, custom artwork (+ file via `deleteIfUnused`), release info, LRCLIB cache, and every playlist through a new `PlaylistDao.removeTrackEverywhere(trackId)` — one `DELETE ... WHERE trackId = :trackId`, since `playlist_tracks` holds pairs.

### Added: `CMD_FORGET_TRACK` in the service
- Only the service holds `originalOrder` (the order from before shuffle), so removing the item through the controller alone would let "shuffle off" resurrect a file that no longer exists. The command removes the item by `mediaId` **and** filters `originalOrder`.
- The branch saves state itself: removing a non-current item fires no listener, so the deleted id would stay in prefs and `restoreState` would rebuild a dead `MediaItem` on the next launch. An emptied queue clears `KEY_QUEUE` / `KEY_ORIGINAL` by hand, because `saveState()` returns early when the player has no items.

## 2026-12-23 — "Track info": extra tags, overrides and a MusicBrainz fill

### Added: album artist and genre from MediaStore (stage A)
- `albumArtist` / `genre` in `Track` (nullable, `= null`, so every other `Track(...)` call site stays valid and `copy()` carries them for free); `ALBUM_ARTIST` and `GENRE` in the `TrackLoader` projection, read with `isNotBlank() && it != MediaStore.UNKNOWN_STRING` — ALBUM_ARTIST often comes back as `""` rather than `<unknown>`, and an empty string in the window looks like a broken tag.
- `TrackInfoDialog`: a scrollable `Column` of `InfoRow`s (label above value), an em dash for a missing tag so it is visible what could still be filled, `formatTime` reused for the duration.
- Two ways in: a "Track info" row in the long-press menu, and a long press on Now's artwork — the square's `clickable` became `combinedClickable(onClick = onToggleLyrics, onLongClick = onShowInfo)`, so a tap still swaps the cover for the lyrics.
- MediaStore's `GENRE` is empty for part of the library: the scanner fills it from its own genre table and not always from the file. That is the reason stage C exists for this field.

### Added: both fields are overridable (stage B, DB 7 → 8)
- Two nullable columns in `track_overrides`; the auto-migration is two `ALTER TABLE ... ADD COLUMN ... TEXT DEFAULT NULL` statements — possible only because the columns are nullable, a `NOT NULL` column without a default cannot be auto-migrated.
- `buildOverride` takes the two extra values and decides with `fields.all { it == null }` instead of a chain of `== null`; `withOverride` applies them; the "More tags" section of Edit tags & cover opens by itself when the track already has a correction in those fields.
- The dialog's outer `Column` became `verticalScroll`: `AlertDialog`'s text slot does not scroll on its own, and with the extra fields open the buttons would leave the screen.
- `BackupOverride` carries both fields with `BACKUP_VERSION` still at 1 — new fields with defaults are compatible in both directions (`ignoreUnknownKeys`).
- The LRCLIB-tags path in the lyrics editor passes the **current** extra tags into `buildOverride`: `track_overrides` stores one row per track, so passing blanks would silently erase a correction made in the dialog.
- A genre-only edit must not throw away cached lyrics. `tagsChanged` gated both the row write and `LyricsCache.remove`, so `onEditSave` now computes `lyricsTagsChanged` separately from the effective title/artist/album (`rawTracksById[id]?.withOverride(entity)`), which also covers Reset.

### Added: "Fill from MusicBrainz" (stage C, DB 8 → 9)
- New table `track_release_info`: `releaseGroupMbid` + release date, country, label, primary type. The mbid is written when a cover is picked (in Edit tags through `CoverEdit.releaseGroupMbid`, and in Fetch all when it saves a cover itself), so a later fill needs no search.
- `setMbid` is `@Insert(onConflict = IGNORE)` + `UPDATE` inside a `@Transaction`, the same shape as `PlaylistDao.addTrack`: a plain `@Upsert` replaces the whole row and would wipe already fetched fields when only the mbid is known.
- `fetchReleaseInfo(mbid)` makes two gated requests: `release-group/{mbid}?inc=genres` for primary type, first-release-date and the top genre by count, then `release?release-group=<mbid>&inc=labels` for the country and label of the earliest release. Two, because `inc=labels` exists only on a release, not on a release group.
- With no stored mbid the window searches exactly like Fetch all (`searchCovers` → `pickAutoCandidates`, score ≥ 90, never the "found by song" step) and stores what it picked. Genre is written as an override **only when the effective genre is empty**; album artist stays file-only; the release fields are deliberately not in the backup, being re-fetchable.
- Known and accepted: country comes from the earliest release, which for "OK Computer" is the Japanese edition.

## 2026-12-23 — Offline LRCLIB lyrics

### Added: `lrclib_lyrics` (DB 9 → 10)
- One row per track: the tags it was fetched with (title, artist?, album?, `durationSec`) plus `plain?`, `synced?`, `instrumental`, `fetchedAt`. A row is trusted only while those tags still match the track, so "Edit tags" or a retagged file makes it stale by itself — nothing has to invalidate anything.
- No separate "not found" flag: no text and not instrumental **is** NotFound, the same mapping as `LrcLibResponse.toLyricsResult()`. NotFound is stored on purpose, or every restart would ask LRCLIB about the same track again.
- The rules live as pure functions next to the entity so they can be unit-tested without Room: `LyricsTags` + `Track.lyricsTags()` (`durationSec` computed exactly as `fetchLyrics` sends it, so a row and a request can never disagree), `matches`, `toLyricsResult`, `isStaleNotFound` with `NOT_FOUND_RETRY_MS` = 30 days, and `LyricsResult.toCacheEntity`, which returns `null` for `Error` / `Loading` — that is where "an error is never stored" now lives. A `Track` could not be used in those tests: it carries `android.net.Uri`, which a plain JVM test has no.

### Changed: the whole chain is one function
- `loadLyrics(track, userLyricsDao, cacheDao, refresh = false)`: memory → `user_lyrics` → stored row → LRCLIB → store. Deliberately **not** wrapped in `withContext(Dispatchers.IO)` — `LyricsCache` is a plain map touched from the main thread only, Room switches to IO itself (`setQueryCoroutineContext`) and `fetchLyrics` has its own switch.
- `NowPlayingScreen` lost its `loadUserLyrics` parameter in favour of `loadLyrics: suspend (Track) -> LyricsResult`, and its `produceState` body shrank to "show what the cache has, otherwise ask". The screen no longer knows the chain exists.
- Fetch all calls it with `refresh = true` instead of its own `LyricsCache.remove` / `fetchLyrics` / `put` dance; `refresh` is also what gives a stored NotFound its retry.
- Settings → Lyrics → "Clear lyrics cache" empties the table and calls the new `LyricsCache.clear()` — otherwise memory would keep serving what the database no longer holds.

## 2026-12-24 — A picked cover names the album and spreads over it

### Changed: picking a cover fills the album field
- The MusicBrainz dialog's `onPick` now types the release group's title into the Album field. Into the **form**, not the database: Save still stores it as an ordinary correction and Cancel still drops it.
- Singles are excluded (`type != "Single"`): a single is named after the song itself, which in an album tag is noise. EP and compilations are filled (a compilation's primary type is `Album` anyway).
- Side effect, and a welcome one: the album takes part in the LRCLIB search, so the save drops the lyrics cache and the lyrics are fetched again with the corrected album.

### Added: the cover spreads over the album's other tracks
- After a cover picked from MusicBrainz is saved, `release?release-group=<mbid>&inc=recordings` brings the track list of **all** editions (so a deluxe edition's bonus tracks count as part of the album), `parseReleaseTrackTitles` collects track titles and recording titles (editions rename tracks: "Lull" / "Lull (remastered)") and dedupes them.
- Matching is by the track list rather than by the album tag, because a missing or wrong album tag is exactly the situation here. The artist is compared through **our own** tags on both sides, which sidesteps the 杏里/Anri problem; titles through `titleKey` — lowercase with punctuation and spaces stripped (`[^\p{L}\p{N}]+`), other scripts untouched.
- The image is already on disk, so the extra tracks need one `custom_artwork` row each (several rows may share one file). Tracks that already carry a custom cover of their own are skipped: an explicit choice is never overwritten — "Apply to whole album" remains the way to overrule that.
- A failed request says nothing, since the cover itself is already saved; a success reports "Cover applied to N more tracks".

### Known issues / next steps
- **Next session's first topic:** custom covers in the backup — the last open item of 0.4. Open question: base64 inside the JSON (a fat file) or changing the backup format to a zip with the images beside it.
- If the activity is killed behind the system delete dialog, the observed `customArtwork` list may still be empty when the cleanup runs, so the row goes but its file stays orphaned in `filesDir/artwork`; closing that honestly needs a `CustomArtworkDao` query by `trackId`.
- Writing corrections into the audio file itself stays deferred to 0.6 (TagLib through a file descriptor; whether KTagLib builds with our NDK is still unscouted).
- `ArtworkStorage.save` still copies a picked photo whole, without downscaling.

## 2026-12-26 — Custom covers in the backup

### Changed: the backup is a zip now
- `backup.json` as the first entry, the images under `artwork/<name>`. Base64 inside the JSON was the alternative and lost on memory: the export was one big `String`, and 200 covers of ~100 KB would have been ~20 MB raw, a third more as base64, doubled again as UTF-16. A zip copies the images stream to stream, so memory stays flat; `java.util.zip` is part of the JDK.
- New `BackupArchive.kt` holds only `java.io` — `Backup.kt` keeps no Android or IO imports and both stay JVM-testable. `writeBackupArchive` writes each shared file once (`distinct()`: album tracks share one image), `readBackupArchive` peeks at the first four bytes with `mark` / `reset` and still reads an old bare `.json`.
- `BACKUP_VERSION` stays 1: `artwork` is a new JSON field with a default, and the container change is nothing a version field could describe.

### Rules
- An image the archive doesn't carry gets **no row** — a row pointing at a missing file would show "no cover" forever. Export drops rows whose file is already gone.
- A cover picked on this device wins (`CustomArtworkDao.insertIfAbsent`), the same rule as lyrics, offsets and tag corrections.
- Entry names are foreign data: only the last path segment is used and `..` refused (Zip Slip). A name already present locally is neither overwritten nor reported, so importing twice is a no-op and the cleanup never deletes a local file; images unpacked for tracks this device lacks are removed afterwards through `deleteIfUnused`.

## 2026-12-26 — Automatic backups

### Added
- Settings → Backup: "Backup folder" (picked once, persistable grant, like the lyrics folder), "Auto backup" Off / Daily / Weekly / Monthly with a "Last backup" line, "Keep backups" 5 / 10 / 15 (hidden while Off). `AutoBackupSettings.kt` (SharedPreferences `backup`), `AutoBackup.kt` (pure rules + the SAF writer).
- Checked **at app launch**, not with WorkManager: one `LaunchedEffect` keyed on `libraryLoaded`, folder and period. It waits for the library — the refs are built from `rawTracksById`, an early run would write an empty backup. Nothing is written when there is nothing to back up; `lastBackupAt` moves only after a real write; a snackbar appears only on failure.
- Manual export names now carry the time (`yorozuya-2026-12-26-2159.zip`), so exporting twice a day no longer makes the system add " (1)".

### Fixed (three device rounds on the limit)
- **The limit did nothing:** rotation lived inside the write, so it only ran when a backup was due. It became an invariant of the folder: `rotateBackups` in its own effect keyed on folder / period / keep / `lastBackupAt` (the last key re-runs it right after a write, with the new file already listed).
- **Manual exports were not counted** — by design at first (prefix `yorozuya-auto-` only). The user chose that the folder holds the limit for every Yorozuya backup, so the filter became `yorozuya-*.zip` and the order comes from `DocumentFile.lastModified()`: names stopped being comparable (`(10)` sorts before `(2)`).
- **A manual export didn't trim:** `exportLauncher` now calls the same trim after a successful write.

## 2026-12-26 / 27 — Spring cleaning (five stages)

### What changed
- **Stage 1, dead code:** `Color.kt`, `colors.xml`, `observeIdsNewestFirst`, both template tests and the four androidTest dependencies; `edit { }` from core-ktx in eight places, primitive `mutable*StateOf`, `TrackList`'s `modifier` order, 11 declarations made `private`. Found: the whole `SeekBar.kt` was indented by four spaces.
- **Stage 2, deprecated APIs**, each replacement read in the library sources first: `ListItem` ×13 (the `onClick` overload, three row composables in Settings), `Slider` with `SliderState`, `DataSourceBitmapLoader.Builder`, and `AcceptedResultBuilder()` + `DEFAULT_PLAYER_COMMANDS` — the suggested `(session, controller)` constructor would have given untrusted controllers read-only commands. First build with zero warnings.
- **Stage 3, logic out of `AppScaffold`:** `BackupActions.kt`, `TrackEdits.kt`, `OnlineFill.kt`, `PersistedFolder.kt`, `YorozuyaDatabase.removeTrackRows`. The new functions take `db` and return the snackbar text.
- **Stage 4:** `MusicBrainz.kt` → models / queries / parsing / network, `Lyrics.kt` → `LrcParser.kt` / `LrcLib.kt` / `Lyrics.kt`, no visibility widened (`parseReleaseInfo` pulled the last JSON parsing out of the network code).
- **Stage 5, big composables:** `AppBars.kt`, `PlaylistsTab`, `LrcFiles.kt`, private parts of the editor, Edit tags & cover and Now.

### In numbers
- `AppScaffold` 1044 → 615 lines; the next largest functions are 255, 159 and 135. Compiler warnings 17 → 0, lint 37 → 14, tests 93 → 101. The code grew 8709 → 9062 lines (headers, signatures, comments): the goal was structure.

### Fixed on the way
- Deleting a song could leave its custom cover file behind (the observed list was empty after the activity was recreated) — the file name is read from the table now.
- The "Unstamped lines" dialog showed only "1 line has" for a single line.

## 2026-12-27 — Mini player, Find cover

### Fixed: the mini player in Settings
- Tapping it switched the tab to Now but left Settings open on top, so the mini player just vanished. It now calls the same `onTabClick(Tab.NOW_PLAYING)` as the tab; one callback, so the two can't drift apart again.

### Changed: Find cover doesn't search by itself
- The fields are prefilled from the form, the request goes only from Search; until then the dialog says "Check the fields, then press Search". A placeholder album tag ("New Music Folder") used to send the first request straight to a wrong release.

## 2026-12-27 — Hiding the cover from the files

### Added: `hidden_artwork` (DB 10 → 11)
- The ✕ in Edit tags & cover now works on embedded art and `cover.jpg` too: it hides them **in the app** (♪ everywhere, the notification included), the files stay untouched; "Show file cover" brings it back; "whole album" applies.
- Priority custom > hidden > file cover, the first two independent: a fetched cover shows over a hidden one, removing it later gives ♪ again.
- **For Fetch all a hidden cover counts as missing** — that was the user's real goal: correct the tags, hide the wrong cover, and Fetch all finds the right one by the new tags.
- The notification needed care: Media3 merges our metadata over the file's with `MediaMetadata.populate`, which drops the embedded picture whenever an `artworkUri` is set. A hidden track gets `Uri.EMPTY` (with `null` the embedded art would come back) and `TrackBitmapLoader` answers it with "no picture".
- `CoverEdit` became `newCover / removeCustom / hideFileCover / wholeAlbum / releaseGroupMbid`; the flags travel in the backup.

### Known issues / next steps
- Fetch all saves a found cover for the current track only; a hidden album needs it per track. Spreading the result over the album like a MusicBrainz pick does is a possible follow-up.
- Open from the cleaning: the stricter `AcceptedResultBuilder(session, controller)`; a separate day for the 13 dependency updates lint lists; `AppScaffold` lower than ~600 lines only with state-holder classes, a design step.
- Writing corrections into the audio file stays in 0.6; `ArtworkStorage.save` still copies a picked photo without downscaling.


---

## 2026-12-27 — Trusted controllers, Close keeps the queue, dependency day · Release 0.4.0

### Changed: who may send our custom commands (`PlaybackService.onConnect`)
- Player commands (play, pause, skip, seek) stay open to every controller — pausing from a watch or a remote app should work.
- Our custom session commands (Close, pause-at-end, forget track) only for `controller.isTrusted`: our app (UI + Media3's notification controller), the system UI, apps with `MEDIA_CONTENT_CONTROL` or a notification listener. Others get `DEFAULT_SESSION_COMMANDS`.
- `val commands = if (controller.isTrusted) { … } else { … }` — `if` is an expression, both branches give `SessionCommands`. The first try had `.build()` in the wrong branch, so one branch returned a builder.
- Not `AcceptedResultBuilder(session, controller)`: it would leave untrusted controllers read-only.

### Fixed: Close in the notification emptied the Queue tab
- Close did `stop()` + `clearMediaItems()` + `stopSelf()`. The app's `MediaController` keeps the service bound, so `stopSelf()` didn't end it: the service lived on with an empty player, and the queue came back only after starting another one. The saved queue in the prefs was fine — `saveState` skips an empty queue — but only `onCreate` reads it.
- `clearMediaItems()` was there just to hide the notification (Media3's default keeps it after `stop()`). Now `setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)` in `onCreate` and Close only stops: the notification goes, the queue and position stay, Play prepares the stopped player by itself (`Util.handlePlayButtonAction`, checked in the Media3 sources).

### Changed: dependencies (four batches, one commit each)
- Patches: Media3 1.11.0 → 1.11.2, OkHttp 5.4.0 → 5.5.1, MaterialKolor 6.0.0 → 6.1.0, Palette 1.0.0 → 1.1.0, KSP 2.3.12 → 2.3.16.
- Old AndroidX from the project template: core-ktx 1.10.1 → 1.20.0, lifecycle-runtime-ktx 2.6.1 → 2.11.1, activity-compose 1.8.0 → 1.13.1.
- Kotlin 2.4.21 → 2.5.0 (one `kotlin` line; the Compose and serialization plugins follow it).
- Gradle 9.6.0 → 9.9.4. Editing only `distributionUrl` fails with "Verification of Gradle distribution failed": the wrapper pins `distributionSha256Sum`. The right way is `./gradlew wrapper --gradle-version … --gradle-distribution-sha256-sum …`, run twice (the second run, already on the new Gradle, refreshes `gradlew` and `gradle-wrapper.jar`).
- Lint doesn't check every library; Room3, sqlite, Compose BOM, Coil, reorderable, kotlinx-serialization, documentfile and JUnit were checked by hand and are already the latest stable.
- Three new compiler warnings came with the updates, all fixed: Kotlin 2.5 flags the ignored `runCatching` result in `PersistedFolder` → `try { } catch (_: SecurityException) { }` (catches only what is expected); core-ktx 1.20 deprecates `bundleOf` → `Bundle().apply { putBoolean / putLong }` in `PlayerConnection`.
- Result: zero compiler warnings, 101/101 tests, lint only the three deliberate warnings.

### Release 0.4.0
- 0.4 "metadata and cover art" is complete; `versionName = "0.4.0"`, tag `v0.4.0`.
- New versioning rule from 0.5: patch releases (0.5.1, 0.5.2, …) for features, fixes and polish while a theme is open (see DECISIONS "Version name between releases").

### Known issues / next steps
- Next: "Version 0.5.0-dev, versionCode 4", then 0.5 "lyrics: language and look".
- Small leftovers for 0.5.x patches: `ArtworkStorage.save` copies a picked photo without downscaling; rapid offset taps could lose a step; OkHttp `execute()` isn't cancelled with the coroutine; several timestamps on one LRC line unsupported.
- Dropped: Fetch all spreading a found cover over the album.
