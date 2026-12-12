package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Unit tests for parsing the LRCLIB /api/search response (no network)
class LyricsSearchTest {
    @Test
    fun `two results are parsed, missing optional fields get defaults`() {
        val body = """
            [
              {
                "id": 1,
                "trackName": "Kick Back",
                "artistName": "Kenshi Yonezu",
                "albumName": "KICK BACK",
                "duration": 193.5,
                "instrumental": false,
                "plainLyrics": "First line",
                "syncedLyrics": "[00:01.23] First line"
              },
              {
                "id": 2,
                "trackName": "Kick Back",
                "artistName": "Kenshi Yonezu",
                "duration": 193,
                "instrumental": false,
                "plainLyrics": "First line"
              }
            ]
        """.trimIndent()

        val result = parseSearchResponse(body)

        assertEquals(2, result.size)
        assertEquals("Kick Back", result[0].trackName)
        assertEquals("KICK BACK", result[0].albumName)
        assertEquals(193.5, result[0].duration, 0.0)
        // Integer in JSON fits a Double field
        assertEquals(193.0, result[1].duration, 0.0)
        // Absent in JSON -> default values
        assertNull(result[1].albumName)
        assertNull(result[1].syncedLyrics)
    }

    @Test
    fun `empty array means nothing found`() {
        assertTrue(parseSearchResponse("[]").isEmpty())
    }

    @Test
    fun `unknown fields are ignored`() {
        val body = """[{"id": 3, "name": "Kick Back", "trackName": "Kick Back", "extra": {"a": 1}}]"""

        val result = parseSearchResponse(body)

        assertEquals(1, result.size)
        assertEquals(3L, result[0].id)
    }

    // pickBestMatch: fallback when the exact /api/get lookup finds nothing. Track length is 200 s in all cases

    @Test
    fun `result too far from the track length is rejected`() {
        // Just outside the tolerance, so the test keeps working if the constant changes
        val items = listOf(
            LrcLibResponse(id = 1, duration = 200.0 + MATCH_TOLERANCE_SEC + 0.5, syncedLyrics = "[00:01.00] a")
        )

        assertNull(pickBestMatch(items, 200.0))
    }

    @Test
    fun `synced wins over a closer plain result`() {
        val items = listOf(
            LrcLibResponse(id = 1, duration = 200.0, plainLyrics = "a"),
            LrcLibResponse(id = 2, duration = 201.5, syncedLyrics = "[00:01.00] a")
        )

        assertEquals(2L, pickBestMatch(items, 200.0)?.id)
    }

    @Test
    fun `among synced results the closest length wins`() {
        val items = listOf(
            LrcLibResponse(id = 1, duration = 201.8, syncedLyrics = "[00:01.00] a"),
            LrcLibResponse(id = 2, duration = 199.6, syncedLyrics = "[00:01.00] a")
        )

        assertEquals(2L, pickBestMatch(items, 200.0)?.id)
    }

    @Test
    fun `results with blank lyrics are skipped`() {
        val items = listOf(
            LrcLibResponse(id = 1, duration = 200.0, plainLyrics = "", syncedLyrics = "  "),
            LrcLibResponse(id = 2, duration = 201.0, plainLyrics = "a")
        )

        assertEquals(2L, pickBestMatch(items, 200.0)?.id)
    }

    @Test
    fun `nothing with lyrics means no match`() {
        val items = listOf(LrcLibResponse(id = 1, duration = 200.0, instrumental = true))

        assertNull(pickBestMatch(items, 200.0))
    }
}
