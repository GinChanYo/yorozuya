# Yorozuya Ideas

1. Add a bunch of queue filtering methods. **→ 0.6**
2. *Done in 0.1 (library filter by folder) → DECISIONS.md*
3. Play a directory as a separate song queue. **→ 0.6**
4. *Done in 0.1 (notification tap opens the playing song) → DECISIONS.md*
5. *Done in 0.1 ("Close" button in the notification) → DECISIONS.md*
6. One the first app setup app should ask user to point to the songs' directory. If user does not have any dedicated song directory on the phone, or hasn't stored them locally before, suggest creating custom "yorozuya_songs/" or something similar. **→ 1.0**
7. In addition to simple lyrics scraping, provide feature to translate/transliterate any non-latin song lyrics. For example for japanese songs use romaji. One option is to use Kuromoji, but if anything better appears, swap. **→ 0.5**
8. For lyrics there should be option to either create .lrc file, or embed them to the song directly in the app. For lyrics there will be dedicated directory. **→ 0.3 (export `.lrc`), 0.5 (embed)**
9. Add customizable navigation bar **→ 0.6**
10. Implement offline/online lyrics translation and save it locally if needed **→ 0.5**
11. Implement Achievement system **→ 1.0**
12. *Done in 0.2 (backup and restore of Favorites and playlists with their order, JSON file via the system file dialog) → DECISIONS.md*
13. Listening statistics: hours listened, most played tracks/artists. Needs a new table and events from the service on every track change; the base for the achievement system (#11). Library statistics (already loaded data) go to Settings instead. **→ 0.6**
14. *Done in 0.3 (lyrics editor: Plain + Synced tabs, tap-to-stamp, search, import) → DECISIONS.md*
15. "Fetch all" button on the "Now" tab: fetch cover art and lyrics online for the current track in one tap. **→ 0.4**
16. Offline LRCLIB lyrics: store fetched lyrics on disk (Room table or files), so tracks show lyrics without network after a restart. Right now only user lyrics (`user_lyrics`) survive; LRCLIB results live in the in-memory `LyricsCache`. Fits together with "Fetch all" (#15), which could download everything ahead of time. **→ 0.4**
