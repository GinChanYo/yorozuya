package io.github.ginchanyo.yorozuya

// Lyrics as the screens see them: the result states, the in-memory cache, and loadLyrics - the one chain
// every screen asks (memory -> the user's own lyrics -> the stored LRCLIB answer -> LRCLIB itself).
// The LRCLIB client is in LrcLib.kt, the LRC parser in LrcParser.kt, the stored-answer rules in LrcLibLyricsEntity.kt

// Lyrics loading states; the compiler enforces exhaustive handling in when expressions.
sealed interface LyricsResult {
    data object Loading : LyricsResult
    data object NotFound : LyricsResult
    data object Instrumental : LyricsResult
    data class Found(val plain: String?, val synced: String?) : LyricsResult
    data class Error(val message: String) : LyricsResult
}

// In-memory lyrics cache by track id. object = singleton (like a static class in C#): created on first
// access and lives as long as the app process, so it survives the Now screen leaving composition on tab switch.
// Plain mutableMapOf is not thread-safe: use it only from the main thread (the produceState body),
// never from inside fetchLyrics, which runs on Dispatchers.IO
object LyricsCache {
    private val cache = mutableMapOf<Long, LyricsResult>()

    // cache[id] returns null when the key is missing (like TryGetValue, without the out parameter)
    fun get(trackId: Long): LyricsResult? = cache[trackId]

    // The "what to cache" rule lives here, so callers can't break it. Error is never stored: one lost
    // connection would stick to the track until restart. NotFound is stored - the database won't change in a minute
    fun put(trackId: Long, result: LyricsResult) {
        if (result is LyricsResult.Error || result == LyricsResult.Loading) {
            return
        }
        cache[trackId] = result
    }

    fun remove(trackId: Long) {
        cache.remove(trackId)
    }

    // Settings -> "Clear lyrics cache": without this the memory would keep serving what the table no longer has
    fun clear() {
        cache.clear()
    }
}

// The whole lyrics chain in one place: memory -> the user's own lyrics -> the stored LRCLIB answer -> the network.
// Deliberately not wrapped in withContext(Dispatchers.IO): LyricsCache is a plain map touched from the main
// thread only, Room switches to IO by itself (setQueryCoroutineContext) and fetchLyrics has its own withContext.
// refresh = true (Fetch all) skips the memory and the stored row - but never the user's lyrics, which always win
suspend fun loadLyrics(
    track: Track,
    userLyricsDao: UserLyricsDao,
    cacheDao: LrcLibLyricsDao,
    refresh: Boolean = false,
): LyricsResult {
    if (!refresh) {
        LyricsCache.get(track.id)?.let { return it }
    }

    val user = userLyricsDao.get(track.id)
    if (user != null) {
        val userResult = LyricsResult.Found(plain = user.plain, synced = user.synced)
        LyricsCache.put(track.id, userResult)
        return userResult
    }

    val tags = track.lyricsTags()
    if (!refresh) {
        val stored = cacheDao.get(track.id)
        // A row whose tags no longer match the track is simply ignored here and overwritten below
        if (stored != null && stored.matches(tags) && !stored.isStaleNotFound(System.currentTimeMillis())) {
            val storedResult = stored.toLyricsResult()
            LyricsCache.put(track.id, storedResult)
            return storedResult
        }
    }

    val fetched = fetchLyrics(track)
    LyricsCache.put(track.id, fetched)
    // null for an Error: both caches keep the same rule, so one lost connection never sticks to the track
    fetched.toCacheEntity(tags, System.currentTimeMillis())?.let { cacheDao.set(it) }
    return fetched
}
