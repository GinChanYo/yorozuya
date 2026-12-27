# Yorozuya Project Decisions

Why this file: to record made decisions and reasons so as not to rethink in circles and forget arguments.

## What it is

An Android player for personal use. Local playback, synchronized lyrics, downloading audio from YouTube. Open source, distributed via GitHub Releases, not the Play Store.

Motivation: Namida met all needs, but updated rarely and some features broke. Want the same thing, but own and maintained.

## Stack

* Kotlin + Jetpack Compose
* Media3 (ExoPlayer) — playback, queue, shuffle, background service
* Room — favorites, playlists, metadata overrides
* kotlinx.serialization — backup file (JSON)
* MaterialKolor — color themes from one seed color
* Coil 3 — album art: memory/disk cache, our own `Fetcher` for embedded covers, `coil-network-okhttp` for Cover Art Archive
* youtubedl-android — downloading from YouTube
* LRCLIB — synchronized lyrics
* OkHttp — HTTP for LRCLIB, MusicBrainz and Coil (one shared client, `Http.kt`); responses parsed with kotlinx.serialization
* MusicBrainz + Cover Art Archive — online album art

`compileSdk` 37.1 (minor SDK release; required by Compose 1.13 / Coil 3.7, compile-time only), `targetSdk` 37.

`minSdk 33`. Reason: NewPipe/yt-dlp doesn't require desugaring on 33+, and no branching permission code is needed — `READ_MEDIA_AUDIO` exists since 33.

## Decisions

### yt-dlp instead of NewPipeExtractor

yt-dlp updates from within the app via `updateYoutubeDL()`. The extractor is fixed without rebuilding the APK — critical for a solo project.

### Keep file in original format without redecoding it, locally every format will be played. Converting to mp3 will be added as a feature "share as mp3" if necessary. 
### Intent ACTION_SEND instead of built-in WebView

Receiving links from other apps is handled by an intent filter in the manifest. In-app search uses `ytsearch20:` in yt-dlp, and data comes structured. WebView would provide an HTML page that would need scraping and would break with every YouTube redesign.

### Override table instead of rewriting tags

Bad metadata is fixed by writing to Room (track ID + corrected fields) rather than writing to the file. No write permissions needed, no tag library needed, user files are untouched, and everything is reversible. Side benefit: the same table fixes LRCLIB lyric searches.

*Built 2026-12-13.* Table `track_overrides`, `null` field = the file tag; a blank field or one equal to the file tag stores nothing, so there's no "erase the artist". Corrections are applied **in one place**: `rawTracks` (MediaStore) + the overrides `Flow` → `allTracks`, which everything else reads. The service subscribes to the same `Flow` and rewrites the queue's `MediaItem`s, so the notification follows without the app telling it anything. Backup refs keep the **file** tags: they are what is identical on another device, while corrections are local data.

### Track info: which field comes from where

A read-only window by long press (on a track in a list, or on Now's artwork), not another line on the Now screen — the tab is crowded enough.

*Built 2026-12-23.* Three sources, three different rules. **From the file (MediaStore):** album artist and genre, overridable exactly like the title; year, track number and composer were dropped on purpose — nothing reads them. **From MusicBrainz:** release date, country, label, primary type — the file has no counterpart for them, so they are not overridable and live in their own table `track_release_info` together with the `releaseGroupMbid` that a cover pick leaves behind. **Genre is the overlap:** MediaStore fills it only sometimes, so "Fill from MusicBrainz" writes it as an override, but **only when it is empty** — a tag the user sees in the file is never overwritten by a guess. Release fields are not in the backup: they are re-fetchable, like the lyrics cache. The new tags never reach the LRCLIB or cover searches, which take their parameters explicitly — and a genre-only edit must not even drop the cached lyrics, so the "tags changed" flag that writes the row is computed separately from the one that invalidates lyrics.

### Album art search order

0. Picked by the user (from the phone or from MusicBrainz) — wins over everything; see "Custom covers"
   * Next: hidden by the user — the file's own cover below is not shown, ♪ instead (since 2026-12-27); see "Hidden file covers"
1. Embedded in the file — done in 0.1 via `ContentResolver.loadThumbnail(uri, Size, null)` instead of `MediaMetadataRetriever.embeddedPicture`: it reads the same embedded picture, but decodes it straight to the requested size (128px for a list row instead of the full cover), and needs no retriever object to open and release
2. `cover.jpg` / `folder.jpg` in the same folder — **free**: `loadThumbnail` asks MediaProvider, which falls back to images in the track's folder (checked on the device 2026-12-13). Folder = album, so every coverless track of the folder gets it; a flat mixed folder is solved by picking covers by hand
3. Network (MusicBrainz → release group → Cover Art Archive) — **only on request** (the dialog or "Fetch all"), never in the background: MusicBrainz allows 1 request per second, a library of 1000 songs would be 1000 requests. How the album is found there: see "Cover search: a chain of queries, then the artist's discography"

The order is one line, `Track.artworkModel() = customArtwork ?: if (artworkHidden) null else TrackArtwork(uri)` (null = nothing to load, ♪). MusicBrainz requires a meaningful User-Agent with the app name and repository link.

### Coil with our own Fetcher

Coil gives a memory cache (lists no longer re-decode covers after scrolling back), cancellation, sizing from the layout and a disk cache for network images. It can't read a picture embedded in an audio file, so the track's cover is its own data type `TrackArtwork(uri)` with a `Fetcher` (calls `loadThumbnail`) and a `Keyer` (without one Coil doesn't memory-cache a custom type). Registered once with `setSingletonImageLoaderFactory` in `MainActivity` — there is no `Application` class. The Now screen needs the bitmap itself (square, blur and Palette), so it calls `imageLoader.execute` with `allowHardware(false)`: Palette reads pixels, a hardware bitmap can't be read.

### Notification artwork: own `BitmapLoader`

ExoPlayer extracts only the embedded picture for the notification. `artworkUri` points to the audio file (or the custom cover file), and `TrackBitmapLoader` turns it into a bitmap with `loadThumbnail` — so `cover.jpg` reaches the notification too. `loadBitmapFromMetadata` is overridden for the order custom → embedded → `loadThumbnail`: Media3's default tries the embedded bytes first. Not Coil: the service can start without the Activity, where the Coil singleton is registered.

Found in the Media3 sources on 2026-12-27: `ExoPlayerImpl` lays the item's metadata over the file's with `MediaMetadata.populate`, which replaces `artworkData` (the embedded bytes) whenever the item sets an `artworkUri` — and we always set one. So the embedded picture reaches the notification through `loadThumbnail` on the audio uri, never as `artworkData`. A hidden cover uses that rule: its `artworkUri` is `Uri.EMPTY` — not `null`, which would let the embedded bytes back in — and the loader answers EMPTY with `null`, which `CacheBitmapLoader` passes on and the notification shows as no picture.

### Custom covers: copied into app storage

A picked image (a phone photo or a Cover Art Archive download) is **copied** into `filesDir/artwork` under a random UUID name; table `custom_artwork(trackId, filename)` keeps only the name (paths differ after a reinstall). A copy needs no persistable permission, works offline and survives the original being moved. The random name lets an album share one file ("Apply to whole album") and gives every pick a new path, so Coil's cache never serves the previous picture; a file is deleted once no row points to it. Applied on Save together with the tags; ✕ removes the custom cover (and, with no custom cover left, hides the file's one — see below).

### Hidden file covers: custom > hidden > file

*Built 2026-12-27.* A cover from the files — embedded in the audio file or a folder's `cover.jpg` — can't be removed by the app: embedded art needs tag writing (0.6), and `cover.jpg` belongs to every track of its folder. So ✕ on it **hides** it in the app: table `hidden_artwork(trackId)`, ♪ in lists, on Now and in the notification, the files untouched, "Show file cover" undoes it, "whole album" applies. Deleting `cover.jpg` through the system's trash request was the alternative and lost: it would hit the whole folder and still couldn't touch embedded art.

Custom and hidden are **independent** layers: a fetched or picked cover shows over a hidden one, and removing it later brings back ♪ — what the user hid stays hidden. For "Fetch all" a hidden cover counts as missing, which is the reason the feature exists: correct the tags, hide the wrong cover, and Fetch all finds the right one by the new tags. Letting Fetch all overwrite file covers was the other way and was rejected — embedded art is usually right, and Fetch all never overwrites.

### A picked cover names the album and spreads over it

*Built 2026-12-24.* Picking a cover in the MusicBrainz dialog types the release group's title into the Album field — into the form, so Save stores it as an ordinary correction and Cancel drops it; no second path into the database. Singles are excluded: a single carries the song's own name, which in an album tag is noise.

After the save the same image goes to the artist's other songs of that release. The album is identified by **MusicBrainz's track list** (`release?release-group=<mbid>&inc=recordings`, all editions, so deluxe bonus tracks belong too), not by the album tag — a missing or wrong album tag is exactly the case this feature exists for, while "every track of the artist" would smear one cover over a whole discography. The artist is matched through our own tags on both sides (no 杏里/Anri mismatch) and titles through `titleKey`, which lowercases and strips punctuation but leaves other scripts alone. The file is already in `filesDir/artwork`, so the extra tracks only need one row each — and a track that already has a custom cover of its own is left alone: an explicit choice is never overwritten.

### Cover search: a chain of queries, then the artist's discography

An exact Lucene phrase over the album tag fails more often than it works: one extra word ("Deluxe"), a typo, or an empty tag, and nothing comes back. Worse, MusicBrainz keeps an artist's primary name in its original script and the latin form only as an alias, so `artist:"Anri"` finds nothing while 杏里 sits right there — and release-group search has no `alias` field to fix that with. So the dialog has two ways in: a chain of queries (exact album → loose album words → by song name, stopping at the first that returns anything) and, when the tags are hopeless, the artist's whole discography in one browse request. The artist list is always shown for picking and never resolved automatically: the top score may be another entity entirely (a Synthesizer V character above the singer). Every result carries a label saying which step produced it, and automatic saving ("Fetch all") is allowed only from the album steps, where a high score really means that album.

### Find cover never searches by itself

*2026-12-27.* The dialog opens with the fields filled from the form and waits for Search. Tags are often wrong exactly when a cover is missing — a placeholder album like "New Music Folder" sent the automatic first request straight to a wrong release, and spent the rate limit on it.

### MusicBrainz traffic: one gate, one request per second, retries on 503

Every request goes through `mbGet` under a `Mutex`. The limit belongs to the service, not to a feature, so one queue for the whole app is easier to reason about than throttling each caller — and a chain of three steps spaces itself out for free. A 503 "server is currently busy" is random load shedding rather than a block (about half the requests on a bad evening), so the gate retries twice, 1.5 s apart, before giving up; because the retries happen inside the lock, they cannot break the rule either. On top of that the UI freezes its Search button for 5 seconds and caches successful answers for the life of the dialog, so exploring costs no extra traffic.

### Cover thumbnails: a question of parallelism, not bandwidth

Cover Art Archive serves one 250px thumbnail (14–34 KB) over three hosts in 5–19 seconds; the bytes are nothing, the waiting is everything. The real cap was ours: Coil fetches through OkHttp's async path, and OkHttp allows 5 concurrent requests per host by default, while every thumbnail's first hop goes to the same host. The shared client allows 15 and keeps 16 idle connections, which fills a screen in one wave. A cell shows a spinner while loading and a cross when there is no image — a "no cover" 404 arrives in 0.4 s, so "missing" and "slow" must not look alike.

### Online sources: only open ones without keys

A source with risky terms or one that asks the user for a key is dropped outright, even if it works better. Rejected (2026-12-13): Deezer (no local copies of content, approved developers only), iTunes Search (promotional use only), Last.fm / Discogs / TheAudioDB (keys), Spotify (no storing, Spotify playback only). MusicBrainz + Cover Art Archive (open data) stay the only cover source — when their search is down, we wait.

### "Fetch all" fills only what is missing

One tap on Now: a cover only when the track has none at all (no custom, no embedded, no `cover.jpg` — or the file's cover is hidden, since 2026-12-27) — the first MusicBrainz result with score ≥ 90 that really has an image, saved for the current track only (an automatic action stays narrow; the whole album is a checkbox in the dialog); lyrics only when they aren't found yet. Anything the user chose or the file has is never replaced.

### Typography: one main typeface, one accent, one monospace

Space Grotesk for all title/body/label roles, Bogle only for display/headline, JetBrains Mono for time labels. Four typefaces were tried first and looked random together; roles differ by size and weight, as Material intends. Space Grotesk is a variable font, so one file gives real Regular/Medium/Bold instead of faked bold. Monospace for timestamps: in a proportional font "1" is narrower than "8", so a ticking label jumps in width.

### Mini player in `Scaffold`'s `bottomBar`

The mini player sits in `bottomBar` above `NavigationBar`, not on top of a screen. `Scaffold` then adds its height to `innerPadding`, so no screen needs a manual bottom padding, and the bar is on every tab except "Now" (which has the full controls). It shows only a thin progress line; seeking is done on "Now".

### Backup: what is saved and how tracks are found again

* **Content:** Favorites and playlists with their order; user lyrics from the editor and manual lyrics offsets (since 2026-12-08, as two lists like the two tables); tag corrections; custom covers with their images (2026-12-26); hidden file covers (2026-12-27). Theme and folder filter are not included — they take a minute to set again by hand. Downloaded lyrics and MusicBrainz release info are not either: they can be fetched again.
* **Track identity:** MediaStore ids are assigned anew on every phone, so each track is saved as folder + file name + title/artist/duration. On restore: folder + file name → file name alone → tags (title + artist + duration in seconds). The last two accept only a single candidate: skipping a track is better than restoring the wrong one.
* **No 4th rule (same folder + exact duration).** It only covers "renamed an untagged file" (MediaStore puts the file name into `TITLE` when there is no tag, so name and "tag" change together) and adds another way to match the wrong file. The real fix is the metadata override table: with real tags the third rule works.
* **Where the file goes:** the system file dialog (SAF `CreateDocument` / `OpenDocument`), no storage permission. Not app storage — it would be deleted together with the app.
* **Format:** since 2026-12-26 a **zip**: `backup.json` first, then the cover images under `artwork/`. Base64 inside the JSON would have held every image in one string in memory; the zip streams them. Import tells a zip from an old bare `.json` by its first bytes and reads both. Entry names are taken as foreign data (last path segment only, no `..`). The JSON itself: kotlinx.serialization (worked with AGP 9; the fallback was the built-in `org.json`). A `version` field (`BACKUP_VERSION`) at the top so older files can still be read after the format changes; `encodeDefaults = true`, otherwise a field equal to its default — the version included — isn't written at all.
* **Merge, not replace.** Nothing is deleted. Existing favorites are skipped, a playlist with the same name is extended at the end instead of duplicated, so importing twice changes nothing and a re-import repairs a playlist after a renamed file. Replace would need a confirmation and could still wipe data by mistake. User lyrics, offsets, tag corrections and custom covers already on the device win over the file: an old backup can't undo fresh edits. A cover whose image the archive doesn't carry gets no row at all.
* **Format version only for incompatible changes.** New fields with defaults keep `BACKUP_VERSION` at 1: old files read them as empty, older app versions skip them (`ignoreUnknownKeys`).

### Automatic backups: checked at launch, the folder keeps the limit

*Built 2026-12-26.* Settings → Backup: a folder picked once (persistable grant, like the lyrics folder), a period (Off / Daily / Weekly / Monthly — a month is 30 days), and how many to keep (5 / 10 / 15). The manual export stays "Save as".

* **When:** a check at app launch, not WorkManager — a player is opened often enough, it needs no new dependency and no background job touching a SAF folder at random times. Known limit: no launch, no backup. The check waits for the library (refs are built from it; an early run would write an empty backup), writes nothing when there is nothing to back up, and moves `lastBackupAt` only after a real write, so a failure is retried next launch. A message only on failure: nobody asked for this backup, but a silently broken one is worse than noise.
* **The limit belongs to the folder, not to the write.** Whatever puts a backup there — the automatic one, a manual export, a copy by hand — is followed by the trim, and so is every settings change. The first version trimmed only inside the write and let the folder grow whenever no backup was due.
* **Every Yorozuya backup counts** (user's choice): `yorozuya-*.zip`, manual exports and the system's " (N)" copies included; anything else in the folder is never touched. Ordered by `DocumentFile.lastModified()`, because those names don't compare (`(10)` sorts before `(2)`). Manual exports carry the time in their name so a second export of the day doesn't become " (1)".
* Nothing runs while the period is Off: a folder the user switched off is left alone.

### Deleting a song: the system asks, we clean up

*Built 2026-12-23.* `MediaStore.createDeleteRequest` returns a `PendingIntent` whose dialog already names the file, so the app adds no confirmation of its own; `minSdk = 33` means there is no older branch to keep. Which track is being deleted is remembered as a **`rememberSaveable` id**, because the system may kill the activity while that dialog is on top — and the id is all the cleanup ever needed.

Deleting the file is only half of it. Every row that pointed at the track goes too (override, user lyrics, offset, favorite, custom artwork plus its file when no one else uses it, hidden-cover flag, release info, downloaded lyrics, lyrics cache, and all playlists — the list of tables lives in `YorozuyaDatabase.removeTrackRows`), and the track leaves the queue **and** the service's `originalOrder` through a custom command: only the service holds the pre-shuffle order, so without that second step turning shuffle off would bring a deleted file back. The command also saves the queue state itself, since removing a non-current item fires no player listener and the stale id would be restored on the next launch.

This is the one case where rows are deleted rather than kept (see below): the file is gone on purpose, by the user's own hand, and cannot come back by putting an SD card in.

### Rows for missing tracks are kept

When a file disappears from the library (renamed, SD card removed), its rows in `favorites` / `playlist_tracks` stay. Put the card back or rename the file back, and they work again. Only the display filters them: lists and track counts show tracks present in the library.

### Shuffle reorders the real queue (in the service)

ExoPlayer's built-in shuffle changes only the play order, not the queue, so the UI can't show it, and a custom `ShuffleOrder` can't be set through `MediaController`. Instead, ExoPlayer's shuffle is neutralized (`UnshuffledShuffleOrder`) and `PlaybackService` reorders the queue itself:

* On: current track first, the rest shuffled; a new order on every toggle.
* Off: the original order comes back without interrupting the current track. The original order is saved in prefs, so it survives a restart.
* A new list started while shuffle is on is shuffled at once, the tapped track first (`MediaSession.Callback.onSetMediaItems`).
* The queue is changed with `Handler.post`, never inside a player listener callback: `MediaSession` would see an inconsistent state and crash.

### Queue tab: one list at a time, picked from a dropdown

A dropdown at the top picks "All songs", Favorites or a playlist. The list that is playing (`QueueSource`, remembered in `PlayerState`) shows the real, possibly shuffled, queue; any other list shows its own order and is dimmed. Tapping a track in the playing list jumps to it inside the queue instead of restarting the list, so the shuffled order is kept.

* **The playing list survives a restart.** `activeSource` is saved by `PlayerState` in its own prefs file `ui_state` (as `"library"` / `"favorites"` / `"playlist:<id>"`), not by the service: it is set only in `playQueue` on the UI side, and passing it to the service would need extras or a custom command. The dropdown starts at the saved list.
* **Deleted playlist → "All songs".** Deleting is done in one place (`onDelete`; backup import never deletes), so the fallback lives there instead of watching the playlist list: the dropdown goes to "All songs" and a saved `activeSource` for that playlist is forgotten. The music keeps playing; the queue then belongs to no list.

### Settings: a screen over the tabs, not a tab

Opened by the gear on the Queue tab (`showSettings` flag in `AppScaffold`), closed by the back arrow, system back or any tab. A sixth tab would crowd the navigation bar for something opened rarely. Sections (`SettingsSection(title) { content }`) in a scrolling `Column` — a few sections don't need `LazyColumn`.

Sections:

* **Appearance:** theme, light/dark mode, AMOLED.
* **Backup:** export/import moved here from the Lists tab: they save favorites and playlists together, a whole-app operation. The rows only report the tap; the file dialogs (launchers) stay in `AppScaffold`.
* **Library:** statistics from data already loaded (see below), passed in as one `LibraryStats` object. Folders = folders that hold tracks directly; total duration is over the whole library, not the filtered part. "After folder filter" is shown only when the filter hides something.
* **About:** version from `BuildConfig.VERSION_NAME` (tap copies it), link to the repository.

**Statistics split in two.** Library statistics (tracks, folders, total duration, playlists, favorites) are computed from what is already loaded — a Settings section. Listening statistics (hours listened, most played) need a new table and events written by the service on every track change; they are separate work and the base for achievements (IDEAS.md).

### Lyrics: plain OkHttp, state on the Now screen

**OkHttp, not Retrofit or Ktor.** LRCLIB needs one GET that returns JSON. Retrofit brings annotated interfaces and code generation (plus a second JSON parser, Gson) for one endpoint; Ktor is three more dependencies with its own engines and plugins. OkHttp only runs the request and returns a string, which is parsed with kotlinx.serialization like the backup. Own `lyricsJson` instance: the backup's settings belong to the backup format.

**Request rules.** `/api/get` with `track_name`, `artist_name`, `duration` (seconds, `Track.duration` is ms) and `album_name` only when the album is known. No artist → `NotFound` without a request: LRCLIB matches by title + artist, and an untagged file's title is its file name. A `User-Agent` with the app name and repo link, as LRCLIB asks. 404 = `NotFound`, not an error.

**State on the screen, cache in an `object`.** Lyrics are needed by one screen, so `produceState` lives in `NowPlayingScreen`, not in `AppScaffold`. The screen leaves composition on every tab switch, so the cache is a file-level `object LyricsCache` (in memory, until the app restarts). `Error` is never cached — one lost connection would stick to the track; `NotFound` is cached — the database won't change in a minute. *Since 2026-12-23* the chain lives in `loadLyrics` instead of the screen, and the memory cache sits in front of the on-disk one (see "Offline lyrics: a row is valid while its tags are").

**Lyrics replace the artwork, not share the screen with it.** Under a full-width cover only a few lines fit. Tapping the cover (or the lyrics button in the top row) swaps the square for the lyrics, which stretch from the top row down to the title/artist/album. Once lines are synced, a tap on a line seeks to it, so the lyrics button stays in the top row in both modes as the way back. The background follows the artwork (see below).

**Synced lines in a `LazyColumn`.** Its `LazyListState.animateScrollToItem` is what auto-scroll needs. The current line is `derivedStateOf` over a position lambda, so the view recomposes when the line changes, not on every 500 ms poll; the list state is keyed by the lyrics, so a cached track doesn't inherit the previous song's scroll. A tap on a line seeks (`onSeek` callback, the screen knows nothing about the player); the way back to the artwork is the lyrics button only.

**Background from the artwork, on the whole Now screen.** A Settings → Appearance option: None, Color (`androidx.palette`, `vibrantSwatch ?: dominantSwatch`) or Blur (`Modifier.blur`, available on our minSdk 33). Palette over MaterialKolor's `ImageBitmap.themeColor`, which is deprecated in 6.0 and removed in 7.0. Readability comes from a scrim — the theme `surface` at 0.6 alpha over the background — so text keeps the theme colors in light and dark mode. Palette runs only in Color mode.

**Manual offset is saved per track, in Room.** Fine-tuning a sync takes effort, so it must survive restarts: table `lyrics_offsets(trackId, offsetMs)`, keyed like favorites, no row = 0 (setting 0 deletes the row). The database is the only source of truth — `AppScaffold` observes the current track's offset as a `Flow` and passes value + callback to the screen, the same pattern as favorites. `offsetMs > 0` = lyrics appear later; highlight and tap-to-seek both use `timeMs + offsetMs`. Controls (`−` / value / `+`, 100 ms) sit in the top row in lyrics mode. In the backup since 2026-12-08.

**Built-in lyrics editor, not only an offset.** A single offset can't fix lyrics whose lines drift apart, are missing or are wrong, so the app gets a full editor (concept: `conceptArt/LyricsEditor.png`). A screen over the tabs, opened from the "Now" top row in lyrics mode, with ✕ / ✓ and two tabs. **Plain:** the whole text in one editable field — paste found lyrics, edit, Enter separates song lines; search, select all and paste at the bottom. **Synced:** one card per line (stopwatch + time, text, ▶ to play from it) and player controls at the bottom; while the song plays, a tap on a line's stopwatch stamps it with the current position. The tap-to-stamp workflow is borrowed from a lyrics app used before; the README credits the inspirations. The offset stays as the quick fix for lyrics that are only shifted as a whole.

**Editor model: the text is the only state.** Lines are `EditorLine(timeMs: Long?, text)` (`null` = not stamped yet), but they are never stored separately: `lines = remember(text) { textToEditorLines(text) }`, and a stamp writes the whole text back (`editorLinesToText`). Two states (text + list) synced on tab switch would invite bugs and need a custom `Saver` to survive rotation; the cost is re-parsing a few dozen lines per stamp and ms truncated to centiseconds — LRC's own precision. Metadata tags are dropped, blank lines in the middle are instrumental pauses (stamped like lines).

**The editor drives playback itself.** Stamping and seeking are inactive until the edited track is started from the editor's own ▶ (seek inside the current queue; if the track isn't there, a message — the user's queue is never replaced). While the session runs the track **pauses at its end** instead of moving on: `pauseAtEndOfMediaItems` exists only on the service's ExoPlayer, so the UI sets it through a custom session command (same mechanism as the notification's Close button). No repeat mode: it would change a visible user setting. The notification's "next" can still switch tracks, so the session is active only while the playing track is the edited one. Stamps read the exact `controller.currentPosition`, not the polled value.

**Storage: a Room table of user lyrics.** `user_lyrics(trackId, plain, synced)`; any stamped line → saved as `synced`, otherwise `plain`; empty text deletes the row (back to LRCLIB). Now reads `LyricsCache` → `user_lyrics` → LRCLIB. The offset is **baked in when the editor opens** (the editor shows what is heard), ✓ deletes the offset row, ✕ changes nothing. LRC metadata tags are not stored (not used for display; the `.lrc` export generates them from the track tags). Embedding into the audio file later.

**Search and import in the editor.** LRCLIB `/api/search` with an editable query in a dialog (helps untagged files): a list to pick from, versions whose duration is more than 2 s off are dimmed, a pick replaces the text. The Plain tab also pastes from the clipboard and opens an `.lrc` file through the system picker (`READ_MEDIA_AUDIO` doesn't cover `.lrc`; any MIME type allowed since `.lrc` has none, files over 1 MB refused). "Select all" was replaced by "Clear": the text field already selects all on long press. Fetched LRCLIB lyrics stay in memory only (offline storage: IDEAS #16).

**Editor safety dialogs.** ✕ / back ask "Discard changes?" only when the text differs from what the editor opened with — asking when nothing can be lost is just noise. ✓ warns when synced lyrics still have unstamped lines (Now drops lines without a timestamp, they would vanish silently); "Stamp them" jumps to the first one on the Synced tab. Plain text without any stamp saves without asking.

**Export `.lrc`: the editor text, named after the audio file.** The export writes what is in the editor (unsaved edits included, the offset is already baked in) with `[ti:]` / `[ar:]` / `[al:]` from the track. The suggested name is the audio file's (`song.mp3` → `song.lrc`) instead of "Artist - Title.lrc": many players pick up a `.lrc` with the same name next to the audio, and untagged files still get a sensible name. MIME `application/octet-stream`, because with `text/plain` the provider may append `.txt`. Known limit: the system "Save as" dialog never overwrites (a second export gives `song (1).lrc`); a lyrics folder chosen once (`OpenDocumentTree`) would allow overwriting — deferred.

**Lyrics auto-scroll pauses while the user drags.** Detected with the list's `interactionSource` (`collectIsDraggedAsState`), not `isScrollInProgress`, which is also true during the app's own scroll animation. The pause lasts 3 s after release (time to read ahead or tap a line), then the list returns to the current line at once.

**Pure logic gets unit tests.** Parsing (`parseSyncedLyrics`) has no Android dependencies, so it is tested with JUnit in `src/test` on the JVM, without a device.

### Portrait only; navigation state survives recreation

*Done 2026-12-06.*

Rotation recreates the Activity. The "Now" layout (full-width square artwork) doesn't fit landscape, and a landscape layout isn't worth it for a phone music player now, so `MainActivity` is locked to portrait (`android:screenOrientation="portrait"`). Android 16+ ignores this on large screens (≥ 600 dp, `targetSdk` 37) — a landscape layout would be needed for tablets. Recreation also happens without rotation (system dark mode, font size, language, split screen), so the navigation state in `AppScaffold` (`currentTab`, `showSettings`, `showLyrics`, open editor) goes into `rememberSaveable`; the open editor is saved as a track **id** (a `Track` doesn't fit in a `Bundle`) and looked up in `allTracks`.

### Edge-to-edge: insets are applied by hand

`enableEdgeToEdge()` with `targetSdk` 37: the app draws under the system bars and the keyboard, and `adjustResize` no longer shrinks the window. `Scaffold`'s `innerPadding` covers the system bars; a screen with text input adds `Modifier.imePadding()` itself, and the parent calls `consumeWindowInsets(innerPadding)` so the navigation bar (part of the IME inset) isn't counted twice. The padding follows the keyboard animation frame by frame.

### The end of the queue restarts it

*Decided 2026-12-06.* With repeat off, when the last track ends the service pauses and seeks to the first item of the queue (the shuffled order if shuffle is on). Every play button — app, notification, headset, Bluetooth — then starts the queue over, with no per-button code: the player simply isn't in `STATE_ENDED` any more. Media3's default (replay the last track) was the alternative. The lyrics editor session is excluded (`pauseAtEndOfMediaItems`): the edited track must stay.

### Who may control the player; Close keeps the queue

*Decided 2026-12-27.* **Player commands** (play, pause, skip, seek) go to every controller that connects: pausing from a watch or a remote app is what people expect. **Our custom commands** (Close, pause-at-end, forget track) go only to trusted controllers — `ControllerInfo.isTrusted`: our own app (the UI and Media3's notification controller), the system UI, apps with `MEDIA_CONTENT_CONTROL` or an enabled notification listener. A third-party app can't remove tracks from the queue. Media3's suggested `AcceptedResultBuilder(session, controller)` was not taken: it gives untrusted controllers read-only player commands, so a watch could see the track but not pause it.

**Close stops, it doesn't empty the queue.** It used to call `clearMediaItems()` only to make the notification go away, but the app's `MediaController` keeps the service bound, so `stopSelf()` doesn't end it — the service lived on with an empty player and the Queue tab stayed empty until another queue was started. Now the service sets `setShowNotificationForIdlePlayer(SHOW_NOTIFICATION_FOR_IDLE_PLAYER_NEVER)` (Media3's default keeps the notification after `stop()`) and Close only stops: the notification goes, the queue and position stay, and Play prepares the stopped player by itself (`Util.handlePlayButtonAction`). A paused player is `STATE_READY` and keeps its notification.

### Notification metadata comes from the library

`MediaItem`s carry `MediaMetadata` (title, artist, album) from MediaStore, built by `Track.toMediaItem()`. Set fields override the file's own tags, so untagged files show the same title in the notification as in the app (MediaStore falls back to the file name). A queue restored by the service has only ids, so the service loads the library in the background and replaces the items in one call; ExoPlayer keeps playing because the uri is the same.

### LRCLIB: exact lookup first, fuzzy search as a fallback

*Decided 2026-12-13.* `/api/get` needs title + artist + album + duration to match, so one differing album name gave `NotFound`. On `NotFound` (or without an artist) the app asks `/api/search` by title and artist and takes a result with lyrics within `MATCH_TOLERANCE_SEC` (5 s, deliberately wider than LRCLIB's 2 s), synced first, then the closest length. The editor's search dialog dims results by the same constant. A picked search result may offer its tags ("Use tags from LRCLIB?", only the differing fields), but tags are **never replaced automatically**: LRCLIB entries are often romanized or from another release.

### Offline lyrics: a row is valid while its tags are

*Built 2026-12-23.* Downloaded lyrics are kept in `lrclib_lyrics`, one row per track, **together with the tags they were fetched with** (title, artist, album, duration in seconds). A row is trusted only while those tags still match the track, so an edited tag or a retagged file makes it stale by itself and nothing has to invalidate anything. A stale row is never deleted either — it stops matching and is overwritten by the next answer.

What is stored: Found, Instrumental and **NotFound** — without the last one every restart would ask LRCLIB about the same track again; a stored NotFound is retried after 30 days or by "Fetch all" (`refresh = true`). An `Error` is never stored, the same rule the in-memory cache already had: one lost connection must not stick to a track. There is no separate "not found" column: no text and not instrumental *is* NotFound, the same mapping the LRCLIB response already uses.

The whole chain lives in one `loadLyrics(track, daos, refresh)` — memory → user lyrics → stored row → network → store — and the Now screen only asks for a result. It is deliberately not wrapped in `withContext(Dispatchers.IO)`: the memory cache is a plain map touched from the main thread, Room switches to IO by itself and the network call has its own switch. The rules (tag matching, staleness, result ↔ row) are pure functions beside the entity, which is what makes them unit-testable — a `Track` carries an `android.net.Uri` and cannot be built in a plain JVM test at all. Not in the backup: the data is re-downloadable, and Settings → "Clear lyrics cache" drops the table and the memory copy together.

### Lyrics folder: chosen once, export overwrites

*Decided 2026-12-12.* `CreateDocument` never overwrites, so a re-export gave `song (1).lrc`. Now a folder is picked once in Settings (`OpenDocumentTree` + `takePersistableUriPermission`, the tree Uri kept in SharedPreferences — DataStore isn't in the project and one string doesn't justify it). Export finds or creates `song.lrc` there through `DocumentFile` and overwrites it without a dialog; no folder or lost access → the old "Save as" dialog. The folder can be cleared (grant released). Accepted limit: the folder is flat, same audio file names share one `.lrc`.

### Code layout: `AppScaffold` holds state, files hold the work

*After the spring cleaning, 2026-12-27.* `AppScaffold` keeps the state, the launchers (they must be composable), the loading flags and the snackbar; the work lives in plain suspend functions grouped by topic — `BackupActions.kt`, `TrackEdits.kt`, `OnlineFill.kt`, `LrcFiles.kt` — which take `db: YorozuyaDatabase` and **return the message** instead of showing it, so they know nothing about the UI. Functions that encode rules worth testing (`buildBackup`, `restoreBackup`, `loadLyrics`) keep their DAO parameters. They run on the caller's dispatcher on purpose: `LyricsCache` is a main-thread map, and Room and the file helpers switch to IO themselves. Pure rules sit apart from Android and network code (`MusicBrainzParsing.kt`, `MusicBrainzQueries.kt`, `LrcParser.kt`, `AutoBackup.kt`'s top half) so a plain JVM test covers them. Going below ~600 lines in `AppScaffold` would need state-holder classes; that is a design step, not done.

A cleanup changes no behaviour. The exceptions were deliberate and each one written down: the orphaned cover after deleting a song, the cut-off "Unstamped lines" text, and the mini player leaving Settings open.

### Version name between releases

`versionName` ends in `-dev` while work goes on, and the release drops it; About shows `versionName`, so it never claims a release that the code isn't. Tags: `v0.1.0`, `v0.2.0` (2026-12-06), `v0.3.0` (2026-12-09), `v0.4.0` (2026-12-27) — up to 0.4 a release happened only when a version's theme closed.

**From 0.5 on, patch releases too** (*decided 2026-12-27*). One branch, `main` always works. `X.Y.0` is released at the first notable piece of the X.Y theme, then `X.Y.1`, `X.Y.2`, … for each feature, fix or polish batch while the theme is open; when the theme closes, the next release is `X.(Y+1).0`. Between releases `versionName` is the next one with `-dev` (after `0.5.0` → `"0.5.1-dev"`).

**`versionCode` goes up when a `-dev` version starts**, not at the release: the release keeps it (`0.4.0-dev` and `0.4.0` are both 3). Every release thus has its own code, larger than any earlier one, which is what Android needs to install an update over it.

A release: a "Release X.Y.Z" commit (`versionName` without `-dev`, docs), an annotated tag `vX.Y.Z`, push of the commit and the tag; then a "Version … -dev, versionCode N+1" commit.

### A version is one theme; leftovers move on

*Decided 2026-12-06.* Versions kept growing because new work was added to the current one, so none of them closed. Now each version has **one theme** and closes when that theme works; optional items move to the next version instead of blocking the release. Unplanned work done along the way goes to "Done beyond the plan" of the version in progress. Ideas without a version stay in IDEAS.md; an idea that gets a version is marked there with `→ X.Y`. There is no "Postponed" list any more.

0.2 and 0.3 were developed in parallel (lyrics while 0.2 was still open), so the `v0.2.0` tag will already contain the lyrics; 0.3 follows right after.

### GPLv3

A consequence of using certain libraries. Matches the desired outcome: open source, forks allowed, but must remain open.

## Version 0.1 — done (2026-11-15)

Planned:

* file scanning via MediaStore ✅
* track list ✅
* background playback with notification ✅
* queue ✅
* shuffle ✅

Definition of done: I listen to music through this app myself. ✅

### Done beyond the plan

From IDEAS.md:

* Library filter by folder, with optional subfolders — now its own "Folders" tab (IDEAS #2)
* Tapping the notification opens the app and shows the playing song (IDEAS #4)
* "Close" button in the notification that stops playback and the service (IDEAS #5)

Not in any list, came up along the way:

* Previous / Next, repeat mode (Off → All → One)
* Seek bar with position and duration
* Queue, current track, position, shuffle and repeat restored after a restart
* Audio focus and pause on headphones unplug
* Mini player, auto-scroll to the playing track
* Bottom navigation with five tabs; "Now" tab with full controls
* Embedded cover art in the list, mini player and "Now" tab (step 1 of "Album art search order")

## Roadmap (2026-12-06)

| Version | Theme |
|---|---|
| 0.1 ✅ | Player basics |
| 0.2 ✅ | Library, lists, settings |
| 0.3 ✅ | Synchronized lyrics |
| 0.4 ✅ | Metadata and cover art |
| 0.5 | Lyrics: language and look |
| 0.6 | Managing the music |
| 0.7 | YouTube downloading |
| 1.0 | First real release |

## Version 0.2 — library, lists, settings — done (2026-12-06)

Started as "library and cover art"; cover art beyond the embedded picture moved to 0.4, where the rest of the artwork work is.

* ✅ Embedded cover art
* ✅ "Folders" tab
* ✅ Position polling stops while paused (2026-12-06)
* ✅ `loadTracks` off the main thread
* ✅ Hints for an empty Queue list: loading, no music, folder filter hides everything (+ "Show all songs"), empty Favorites / playlist
* ✅ Queue end: the service parks on the first track, paused — every play button restarts the queue (see "The end of the queue restarts it")
* ✅ Title/artist/album in the notification for untagged files (`MediaMetadata` on `MediaItem`, also filled into a restored queue); artwork for files without embedded art → 0.4

### Done beyond the plan

From IDEAS.md and the old "Postponed" list:

* Favorites and playlists on the "Lists" tab (Room came earlier than planned): create, rename, delete, add/remove tracks, track counts, drag-and-drop order
* Backup and restore of Favorites and playlists (IDEAS #12, see "Backup: what is saved and how tracks are found again")
* Settings screen over the tabs: Appearance, Backup, Library statistics, About (see "Settings: a screen over the tabs")

Not in any list:

* Theme system: wallpaper or seed palettes, light/dark/system, AMOLED (in Settings → Appearance)
* Custom fonts (see "Typography")
* Mini player on every tab, tap opens "Now"; auto-centering on the playing track in playlists too
* Vector icons instead of emoji in player controls
* Shuffle that reorders the visible queue, original order restored on "off" and after a restart (see "Shuffle reorders the real queue")
* Queue tab dropdown: All songs / Favorites / playlists, playing list shows the real queue, others dimmed, the playing list remembered after a restart (see "Queue tab: one list at a time")

## Version 0.3 — synchronized lyrics — done (2026-12-09)

* ✅ LRCLIB search, in-memory cache (see "Lyrics: plain OkHttp, state on the Now screen")
* ✅ Lyrics shown instead of the cover (tap or top-row button), "Now" layout after the concept art
* ✅ Parse `[mm:ss.xx]` into `LyricLine(timeMs, text)`, unit-tested
* ✅ Synced display on the "Now" tab: highlight the current line, auto-scroll, tap a line to seek
* ✅ Background from the artwork: None / Color (Palette) / Blur, in Settings → Appearance
* ✅ Manual lyrics offset adjustment, saved per track (see "Manual offset is saved per track, in Room")
* ✅ Lyrics editor: Plain + Synced tabs, tap-to-stamp, edited lyrics saved locally (see "Built-in lyrics editor, not only an offset")
  * ✅ Stage 1: screen over the tabs, Plain tab (2026-12-05)
  * ✅ Stage 2: model + tests, Synced tab with cards, tap-to-stamp, editor player bar (2026-12-06)
  * ✅ Stage 2 polish: fine-tune a stamp ±100 ms (reaction-time lead not needed, tested) (2026-12-06)
  * ✅ Stage 3: save in Room, offset baked in, Now reads user lyrics first (2026-12-06)
  * ✅ Stage 4: LRCLIB search dialog, paste, open `.lrc`, clear (2026-12-06)
  * ✅ "Discard changes?" dialog on ✕ / back when the text changed (2026-12-08)
  * ✅ Warning on ✓ about unstamped lines in synced lyrics (2026-12-08)
  * ✅ Export `.lrc` (`CreateDocument`, `[ti:]`/`[ar:]`/`[al:]` from the track tags, named after the audio file) (2026-12-08)
* ✅ User lyrics and offsets in the backup (by `relativePath` + `fileName`, like favorites) (2026-12-08)
* ✅ Pause lyrics auto-scroll while the user drags the list (2026-12-08)
* ✅ Polish: offset buttons only for synced lyrics, blank LRCLIB fields treated as missing, animated Color background (2026-12-06)

### Done beyond the plan

* ✅ Portrait lock + navigation state in `rememberSaveable` (2026-12-06)
* ✅ Keyboard no longer covers the editor text (`imePadding`) (2026-12-06)

## Version 0.4 — metadata and cover art — done (2026-12-27)

Everything about fetching what a file lacks and remembering it.

* ✅ Room override table, "Edit tags" from Now and the long-press menu, notification follows, corrections in the backup (see "Override table instead of rewriting tags") (2026-12-13)
* ✅ Coil 3 for loading and caching artwork (see "Coil with our own Fetcher") (2026-12-13)
* ✅ `cover.jpg` / `folder.jpg` fallback — comes from MediaProvider, also in the notification (see "Album art search order", "Notification artwork: own `BitmapLoader`") (2026-12-13)
* ✅ Online cover art: MusicBrainz → Cover Art Archive, "Find cover" in Edit tags & cover (2026-12-13, device-tested 2026-12-19)
* ✅ "Fetch all" button on the "Now" tab: missing cover and lyrics for the current track in one tap (IDEAS #15) (see the decision about "Fetch all" above) (2026-12-13)
* ✅ Fetched LRCLIB lyrics stored on disk, available offline (IDEAS #16) (see "Offline lyrics: a row is valid while its tags are") (2026-12-23)
* ✅ Custom covers in the backup — the backup became a zip (see "Backup: what is saved and how tracks are found again") (2026-12-26)
* ✅ Extra tags in a "Track info" window (long press): album artist and genre from MediaStore, release date / country / label / type from MusicBrainz (see "Track info: which field comes from where") (2026-12-23)
* ✅ Revisit `NotFound` caching together with the override table: a tag edit drops the track's cache entry and re-fetches (2026-12-13)

### Done beyond the plan

* ✅ Custom session commands only for trusted controllers; Close in the notification keeps the queue (it used to empty it) (see "Who may control the player; Close keeps the queue") (2026-12-27)
* ✅ Dependency day: Media3 1.11.2, OkHttp 5.5.1, MaterialKolor 6.1.0, Palette 1.1.0, KSP 2.3.16, core-ktx 1.20.0, lifecycle 2.11.1, activity-compose 1.13.1, Kotlin 2.5.0, Gradle 9.9.4; zero compiler warnings kept (2026-12-27)
* ✅ Hide the cover from the files; "Fetch all" fills a hidden one (see "Hidden file covers: custom > hidden > file") (2026-12-27)
* ✅ Spring cleaning: `AppScaffold` 1044 → 615 lines, zero compiler warnings, no behaviour change beyond three listed fixes (see "Code layout…") (2026-12-27)
* ✅ Find cover waits for Search instead of searching on open (see "Find cover never searches by itself") (2026-12-27)
* ✅ Automatic backups with a folder, a period and a limit (see "Automatic backups…") (2026-12-26)
* ✅ Delete a song from the device — planned for 0.6, written earlier because the cleanup touches every table 0.4 added (see "Deleting a song: the system asks, we clean up") (2026-12-23)
* ✅ A picked cover names the album and spreads over the release's other tracks (see "A picked cover names the album and spreads over it") (2026-12-24)
* ✅ Reliable cover search: query chain, artist discography browsing, 503 retries, a cooldown and caches, three times faster thumbnails (see "Cover search…", "MusicBrainz traffic…", "Cover thumbnails…") (2026-12-20)
* ✅ Custom covers: picked from the phone or MusicBrainz, whole album at once, notification follows (see "Custom covers: copied into app storage") (2026-12-13)
* ✅ LRCLIB fallback search when the exact lookup finds nothing; tags from a picked search result on confirmation (see "LRCLIB: exact lookup first, fuzzy search as a fallback") (2026-12-13)
* ✅ Lyrics folder chosen once in Settings: `.lrc` export overwrites `song.lrc` instead of creating `song (1).lrc` (see "Lyrics folder: chosen once, export overwrites") (2026-12-12)

## Version 0.5 — lyrics: language and look

* Translation of lyrics, optionally saved locally (IDEAS #10)
* Romaji for non-Latin lyrics with an offline tool, e.g. Kuromoji (IDEAS #7)
* Text options row in lyrics mode: alignment, font, size
* Embed lyrics into the audio file (IDEAS #8)
* Find a sidecar `.lrc` next to the audio file automatically
* Encodings besides UTF-8 for `.lrc` files (Shift-JIS, GBK)

## Version 0.6 — managing the music

* ~~Delete a song from the device~~ — done in 0.4 (2026-12-23), see "Deleting a song: the system asks, we clean up"
* Write corrections into the audio file itself — tags **and** the embedded cover — behind an explicit "Write to file" button, never automatically: the override table stays the source of truth and is always reversible, while a file write is not. Needs a TagLib wrapper that takes a file descriptor (scoped storage gives no path) plus a `createWriteRequest` consent and a rescan afterwards. Updating MediaStore columns alone is not enough: a media rescan reverts them from the file's tags, and there is no artwork column to write at all
* More queue filtering methods (IDEAS #1)
* Play a folder as its own queue (IDEAS #3)
* Customizable navigation bar (IDEAS #9)
* Listening statistics: hours listened, most played tracks/artists (IDEAS #13)

## Version 0.7 — YouTube downloading

* "Get" tab (a placeholder until then), yt-dlp (see "yt-dlp instead of NewPipeExtractor"), original format kept, share via `ACTION_SEND`

## Version 1.0 — first real release

* First-run onboarding: permission, "where is your music" (folder filter), short skippable tour (IDEAS #6)
* Achievements, built on the listening statistics (IDEAS #11)
* General polish, publishing (F-Droid / GitHub Releases)
