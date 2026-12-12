package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Test

// Unit tests for the lyrics editor model: text <-> List<EditorLine> conversion
class LyricsEditorModelTest {
    @Test
    fun `time is formatted as mm ss cc`() {
        assertEquals("01:02.34", formatLrcTime(62_340))
        assertEquals("00:00.00", formatLrcTime(0))
        // Milliseconds are truncated to centiseconds, not rounded
        assertEquals("00:01.99", formatLrcTime(1_999))
        // Minutes are not wrapped into hours
        assertEquals("61:00.00", formatLrcTime(61 * 60_000L))
    }

    @Test
    fun `stamped line keeps its time`() {
        assertEquals(listOf(EditorLine(62_340, "Hello")), textToEditorLines("[01:02.34] Hello"))
    }

    @Test
    fun `line without timestamp is not stamped`() {
        assertEquals(listOf(EditorLine(null, "Hello")), textToEditorLines("Hello"))
    }

    @Test
    fun `metadata tags are dropped`() {
        val result = textToEditorLines("[ar: Artist]\n[ti:Title]\n[00:01.00] First")
        assertEquals(listOf(EditorLine(1_000, "First")), result)
    }

    // Blank line in the middle = instrumental pause; blank lines at the end are just stray Enters
    @Test
    fun `blank lines in the middle stay, trailing ones are trimmed`() {
        val result = textToEditorLines("First\n\nSecond\n\n\n")
        val expected = listOf(
            EditorLine(null, "First"),
            EditorLine(null, ""),
            EditorLine(null, "Second")
        )
        assertEquals(expected, result)
    }

    @Test
    fun `empty text gives no lines`() {
        assertEquals(emptyList<EditorLine>(), textToEditorLines(""))
    }

    @Test
    fun `lines are serialized back to text`() {
        val lines = listOf(
            EditorLine(1_000, "First"),
            EditorLine(null, "Not stamped"),
        )
        assertEquals("[00:01.00] First\nNot stamped", editorLinesToText(lines))
    }

    // A stamped pause must not get a trailing space after the tag
    @Test
    fun `stamped pause has no trailing space`() {
        assertEquals("[00:04.00]", editorLinesToText(listOf(EditorLine(4_000, ""))))
    }

    @Test
    fun `withTime stamps only the given line`() {
        val lines = listOf(EditorLine(null, "A"), EditorLine(null, "B"), EditorLine(500, "C"))
        val expected = listOf(EditorLine(null, "A"), EditorLine(12_340, "B"), EditorLine(500, "C"))
        assertEquals(expected, lines.withTime(1, 12_340))
    }

    // Re-stamping a line replaces the old time
    @Test
    fun `withTime overwrites an existing stamp`() {
        val lines = listOf(EditorLine(1_000, "A"))
        assertEquals(listOf(EditorLine(2_000, "A")), lines.withTime(0, 2_000))
    }

    // The original list is not modified: a new list is returned (State must get a new value to recompose)
    @Test
    fun `withTime does not change the original list`() {
        val lines = listOf(EditorLine(null, "A"))
        lines.withTime(0, 1_000)
        assertEquals(listOf(EditorLine(null, "A")), lines)
    }

    // Out-of-range index (e.g. stale activeIndex after editing in Plain) changes nothing instead of crashing
    @Test
    fun `withTime ignores an index out of range`() {
        val lines = listOf(EditorLine(null, "A"))
        assertEquals(lines, lines.withTime(5, 1_000))
    }

    // Stamp -> text -> lines keeps the time (truncated to centiseconds, the LRC precision)
    @Test
    fun `stamp survives the text round trip`() {
        val text = editorLinesToText(listOf(EditorLine(null, "A")).withTime(0, 12_345))
        assertEquals(listOf(EditorLine(12_340, "A")), textToEditorLines(text))
    }

    // Main guarantee: switching Plain -> Synced -> Plain doesn't change the text
    @Test
    fun `text survives a round trip`() {
        val text = """
            [00:01.20] I found a place where I'm not alone
            Not stamped yet
            [00:04.00]

            [00:13.11] You know I could take you
        """.trimIndent()
        assertEquals(text, editorLinesToText(textToEditorLines(text)))
    }

    @Test
    fun `shifted shifts stamped lines, clamps at zero, and keeps unstamped lines`() {
        val lines = listOf(
            EditorLine(1_000, "First"),
            EditorLine(null, "Unstamped"),
            EditorLine(500, "Second")
        )

        val shiftedForward = listOf(
            EditorLine(1_500, "First"),
            EditorLine(null, "Unstamped"),
            EditorLine(1_000, "Second")
        )
        assertEquals(shiftedForward, lines.shifted(500))

        val shiftedBackward = listOf(
            EditorLine(200, "First"),
            EditorLine(null, "Unstamped"),
            EditorLine(0, "Second")
        )
        assertEquals(shiftedBackward, lines.shifted(-800))
    }

    @Test
    fun `editorTextToFound returns null for empty or whitespace text`() {
        assertEquals(null, editorTextToFound(""))
        assertEquals(null, editorTextToFound("   \n\n  \t  "))
    }

    @Test
    fun `editorTextToFound returns plain when no lines are stamped`() {
        val result = editorTextToFound("First line\nSecond line\n\n")
        assertEquals(
            LyricsResult.Found(plain = "First line\nSecond line", synced = null),
            result
        )
    }

    @Test
    fun `editorTextToFound returns synced when at least one line is stamped`() {
        val result = editorTextToFound("First line\n[00:05.00] Second line")
        assertEquals(
            LyricsResult.Found(plain = null, synced = "First line\n[00:05.00] Second line"),
            result
        )
    }

    @Test
    fun `lrc file starts with tags from the track`() {
        val result = buildLrcFile("Title", "Artist", "Album", "[00:01.00] First")
        assertEquals("[ti:Title]\n[ar:Artist]\n[al:Album]\n[00:01.00] First", result)
    }

    // Untagged files: no artist/album -> no empty [ar:]/[al:] lines
    @Test
    fun `null or blank artist and album give no tag lines`() {
        assertEquals("[ti:Title]\nFirst", buildLrcFile("Title", null, null, "First"))
        assertEquals("[ti:Title]\nFirst", buildLrcFile("Title", " ", "", "First"))
    }

    // Tags pasted into the editor are replaced by the ones built from the track, not duplicated
    @Test
    fun `old metadata tags in the text are not duplicated`() {
        val result = buildLrcFile("Title", "Artist", null, "[ti:Old]\n[ar:Old]\n[00:01.00] First")
        assertEquals("[ti:Title]\n[ar:Artist]\n[00:01.00] First", result)
    }

    // Body goes through the editor model: trimmed lines, trailing blank lines dropped
    @Test
    fun `lrc body is normalized and has no trailing newline`() {
        val result = buildLrcFile("Title", null, null, "  [00:01.00]   First  \n\n\n")
        assertEquals("[ti:Title]\n[00:01.00] First", result)
        assertEquals("[ti:Title]", buildLrcFile("Title", null, null, ""))
    }

    // tagChanges: which tags of a picked LRCLIB result differ from the track's

    @Test
    fun `same tags give no changes`() {
        val item = LrcLibResponse(trackName = "Idol", artistName = "YOASOBI", albumName = "Idol")

        assertEquals(emptyList<TagChange>(), tagChanges("Idol", "YOASOBI", "Idol", item))
    }

    @Test
    fun `only differing fields are listed, case counts`() {
        val item = LrcLibResponse(trackName = "Idol", artistName = "YOASOBI", albumName = "Idol")

        val result = tagChanges("Idol", "yoasobi", "Idol", item)

        assertEquals(listOf(TagChange(TagField.ARTIST, "yoasobi", "YOASOBI")), result)
    }

    @Test
    fun `missing track tag is a change, blank or missing LRCLIB field is not`() {
        val item = LrcLibResponse(trackName = "Idol", artistName = "  ", albumName = "THE BOOK 3")

        val result = tagChanges("Idol", null, null, item)

        assertEquals(listOf(TagChange(TagField.ALBUM, null, "THE BOOK 3")), result)
        assertEquals(emptyList<TagChange>(), tagChanges("Idol", null, null, LrcLibResponse(trackName = "Idol")))
    }

    @Test
    fun `LRCLIB values are trimmed before comparing`() {
        val item = LrcLibResponse(trackName = " Idol ", artistName = "YOASOBI ")

        assertEquals(emptyList<TagChange>(), tagChanges("Idol", "YOASOBI", null, item))
    }
}
