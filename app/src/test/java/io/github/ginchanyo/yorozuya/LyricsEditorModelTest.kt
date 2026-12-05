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
}
