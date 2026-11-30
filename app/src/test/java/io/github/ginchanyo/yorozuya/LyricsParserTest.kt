package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Test

// Unit tests for parseSyncedLyrics: plain JVM, no device or emulator needed
class LyricsParserTest {
    @Test
    fun `plain line is parsed`() {
        val result = parseSyncedLyrics("[01:02.34] Hello")
        assertEquals(listOf(LyricLine(62_340, "Hello")), result)
    }

    // Empty text after the tag is an instrumental pause in LRC, the line must be kept
    @Test
    fun `line without text becomes a pause`() {
        val result = parseSyncedLyrics("[00:19.02]")
        assertEquals(listOf(LyricLine(19_020, "")), result)
    }

    // Metadata tags ([ar:], [ti:], ...) and untagged text are not lyric lines
    @Test
    fun `metadata and untagged lines are skipped`() {
        val result = parseSyncedLyrics("[ar: Artist]\nJust some text\n[ti:Title]")
        assertEquals(emptyList<LyricLine>(), result)
    }

    // Two digits = centiseconds, three digits = milliseconds
    @Test
    fun `fraction is normalized to milliseconds`() {
        val result = parseSyncedLyrics("[00:00.34] a\n[00:00.345] b\n[00:00.3] c")
        assertEquals(listOf(340L, 345L, 300L), result.map { it.timeMs })
    }

    // Raw string: real line breaks, no \n needed. trimIndent() removes the common leading indentation
    @Test
    fun `multiple lines keep their order`() {
        val lrc = """
            [00:01.00] First
            [00:02.50] Second
            [00:04.00]
            [00:05.75] Third
        """.trimIndent()

        val expected = listOf(
            LyricLine(1_000, "First"),
            LyricLine(2_500, "Second"),
            LyricLine(4_000, ""),
            LyricLine(5_750, "Third")
        )
        assertEquals(expected, parseSyncedLyrics(lrc))
    }

    // Windows line endings: lines() splits on \r\n too, so no stray \r ends up in the text
    @Test
    fun `crlf line endings are handled`() {
        val result = parseSyncedLyrics("[00:01.00] First\r\n[00:02.00] Second")
        assertEquals(listOf("First", "Second"), result.map { it.text })
    }
}
