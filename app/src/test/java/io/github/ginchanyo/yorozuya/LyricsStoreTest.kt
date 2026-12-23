package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Rules of the offline lyrics table, kept as pure functions so they can be tested without Room or a Track
// (a Track needs android.net.Uri, which does not exist in a plain JVM test)
class LyricsStoreTest {

    private val tags = LyricsTags(
        trackId = 1,
        title = "Song",
        artist = "Artist",
        album = "Album",
        durationSec = 180,
    )

    private fun row(
        plain: String? = "text",
        synced: String? = null,
        instrumental: Boolean = false,
        fetchedAt: Long = 0,
        tags: LyricsTags = this.tags,
    ) = LrcLibLyricsEntity(
        trackId = tags.trackId,
        title = tags.title,
        artist = tags.artist,
        album = tags.album,
        durationSec = tags.durationSec,
        plain = plain,
        synced = synced,
        instrumental = instrumental,
        fetchedAt = fetchedAt,
    )

    @Test
    fun `row matches the tags it was fetched with`() {
        assertTrue(row().matches(tags))
    }

    @Test
    fun `edited tag makes the row stale`() {
        assertFalse(row().matches(tags.copy(album = "Deluxe")))
        assertFalse(row().matches(tags.copy(artist = null)))
        // Retagged file: same text, different length
        assertFalse(row().matches(tags.copy(durationSec = 181)))
    }

    @Test
    fun `stored answers map back to results`() {
        assertEquals(LyricsResult.Found("text", null), row().toLyricsResult())
        assertEquals(LyricsResult.Instrumental, row(plain = null, instrumental = true).toLyricsResult())
        assertEquals(LyricsResult.NotFound, row(plain = null).toLyricsResult())
    }

    @Test
    fun `not found is retried only after the retry window`() {
        val notFound = row(plain = null, fetchedAt = 0)
        assertFalse(notFound.isStaleNotFound(NOT_FOUND_RETRY_MS - 1))
        assertTrue(notFound.isStaleNotFound(NOT_FOUND_RETRY_MS))
        // A found answer never goes stale on its own, only tags can invalidate it
        assertFalse(row(fetchedAt = 0).isStaleNotFound(NOT_FOUND_RETRY_MS * 10))
    }

    @Test
    fun `error and loading are never stored`() {
        assertNull(LyricsResult.Error("no network").toCacheEntity(tags, now = 5))
        assertNull(LyricsResult.Loading.toCacheEntity(tags, now = 5))
    }

    @Test
    fun `found instrumental and not found are stored`() {
        val found = LyricsResult.Found("plain", "synced").toCacheEntity(tags, now = 5)
        assertEquals(row(plain = "plain", synced = "synced", fetchedAt = 5), found)

        val instrumental = LyricsResult.Instrumental.toCacheEntity(tags, now = 5)
        assertEquals(row(plain = null, instrumental = true, fetchedAt = 5), instrumental)

        val notFound = LyricsResult.NotFound.toCacheEntity(tags, now = 5)
        assertEquals(row(plain = null, fetchedAt = 5), notFound)
        // Round trip: what was stored reads back as the same result
        assertEquals(LyricsResult.NotFound, notFound?.toLyricsResult())
    }
}
