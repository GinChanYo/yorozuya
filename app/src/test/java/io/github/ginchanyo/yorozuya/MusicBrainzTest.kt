package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Unit tests for the MusicBrainz release-group search helpers (no network)
class MusicBrainzTest {
    @Test
    fun `two release groups are parsed, missing optional fields become null`() {
        val body = """
            {
              "created": "2026-12-13T00:00:00.000Z",
              "count": 2,
              "release-groups": [
                {
                  "id": "b1392450-e666-3926-a536-22c65f834433",
                  "score": 100,
                  "title": "OK Computer",
                  "primary-type": "Album",
                  "first-release-date": "1997-05-21",
                  "artist-credit": [ { "name": "Radiohead", "artist": { "id": "x", "name": "Radiohead" } } ]
                },
                {
                  "id": "id-2",
                  "title": "OK Computer OKNOTOK",
                  "artist-credit": [ { "name": "Radiohead" } ]
                }
              ]
            }
        """.trimIndent()

        val result = parseReleaseGroups(body)

        assertEquals(2, result.size)
        assertEquals(
            CoverCandidate("b1392450-e666-3926-a536-22c65f834433", "OK Computer", "Radiohead", "1997", "Album", 100),
            result[0]
        )
        assertNull(result[1].year)
        assertNull(result[1].type)
        // No score in the JSON -> 0, never picked automatically
        assertEquals(0, result[1].score)
    }

    @Test
    fun `auto candidates keep order, drop low scores, take at most three`() {
        fun c(id: String, score: Int) = CoverCandidate(id, "T", "A", null, null, score)
        val items = listOf(c("a", 95), c("b", 80), c("c", 100), c("d", 90), c("e", 99))

        assertEquals(listOf("a", "c", "d"), pickAutoCandidates(items).map { it.mbid })
    }

    @Test
    fun `no confident candidates gives an empty list`() {
        val items = listOf(CoverCandidate("a", "T", "A", null, null, AUTO_COVER_MIN_SCORE - 1))
        assertTrue(pickAutoCandidates(items).isEmpty())
    }

    @Test
    fun `several artists are joined with their join phrases`() {
        val body = """
            {
              "release-groups": [
                {
                  "id": "id-1",
                  "title": "Song",
                  "artist-credit": [
                    { "name": "A", "joinphrase": " feat. " },
                    { "name": "B" }
                  ]
                }
              ]
            }
        """.trimIndent()

        assertEquals("A feat. B", parseReleaseGroups(body)[0].artist)
    }

    @Test
    fun `empty result list`() {
        assertTrue(parseReleaseGroups("""{"release-groups": []}""").isEmpty())
    }

    @Test
    fun `blank first-release-date gives no year`() {
        val body = """{"release-groups": [{"id": "1", "title": "T", "first-release-date": ""}]}"""
        assertNull(parseReleaseGroups(body)[0].year)
    }

    @Test
    fun `query with album and artist`() {
        assertEquals(
            """releasegroup:"OK Computer" AND artist:"Radiohead"""",
            buildReleaseGroupQuery("OK Computer", "Radiohead")
        )
    }

    @Test
    fun `quotes and backslashes are escaped`() {
        assertEquals(
            """releasegroup:"Say \"Hi\" \\ Bye"""",
            buildReleaseGroupQuery("""Say "Hi" \ Bye""", null)
        )
    }

    @Test
    fun `blank or null artist gives the album part only`() {
        val expected = """releasegroup:"Album""""
        assertEquals(expected, buildReleaseGroupQuery("Album", null))
        assertEquals(expected, buildReleaseGroupQuery("Album", "  "))
    }

    @Test
    fun `cover art url`() {
        assertEquals(
            "https://coverartarchive.org/release-group/abc/front-250",
            coverArtUrl("abc", 250)
        )
    }
}
