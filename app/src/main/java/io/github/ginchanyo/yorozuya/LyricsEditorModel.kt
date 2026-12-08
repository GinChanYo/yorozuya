package io.github.ginchanyo.yorozuya

import java.util.Locale

// One line in the editor; timeMs == null = not stamped yet. Empty text = instrumental pause
data class EditorLine(val timeMs: Long?, val text: String)

private val LRC_METADATA_TAG = Regex("""^\[[a-z]+:.*]$""", RegexOption.IGNORE_CASE)

fun formatLrcTime(ms: Long): String {
    val safeMs = ms.coerceAtLeast(0L)
    val minutes = safeMs / 60_000
    val seconds = (safeMs / 1000) % 60
    val centiseconds = (safeMs / 10) % 100
    return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, centiseconds)
}

fun textToEditorLines(text: String): List<EditorLine> {
    return text.lines()
        .dropLastWhile { it.isBlank() }
        .filterNot { LRC_METADATA_TAG.matches(it.trim()) }
        .map { line ->
            parseLrcLine(line.trim())?.let { parsed ->
                EditorLine(timeMs = parsed.timeMs, text = parsed.text)
            } ?: EditorLine(timeMs = null, text = line.trim())
        }
}

fun editorLinesToText(lines: List<EditorLine>): String {
    return lines.joinToString("\n") { line ->
        if (line.timeMs != null) {
            val time = formatLrcTime(line.timeMs)
            if (line.text.isEmpty()) "[$time]" else "[$time] ${line.text}"
        } else {
            line.text
        }
    }
}

// Returns a copy of the list where line [index] gets timeMs = ms
fun List<EditorLine>.withTime(index: Int, ms: Long): List<EditorLine> {
    return mapIndexed { i, line -> if (i == index) line.copy(timeMs = ms) else line }
}

fun List<EditorLine>.shifted(deltaMs: Long): List<EditorLine> {
    return map { it.copy(timeMs = it.timeMs?.let { (it + deltaMs).coerceAtLeast(0L) }) }
}

fun editorTextToFound(text: String): LyricsResult.Found? {
    val lines = textToEditorLines(text)
    if (lines.isEmpty()) return null

    val normalized = editorLinesToText(lines)
    return if (lines.any { it.timeMs != null }) {
        LyricsResult.Found(plain = null, synced = normalized)
    } else {
        LyricsResult.Found(plain = normalized, synced = null)
    }
}

// Formats .lrc content with optional artist/album tags and re-normalized lines (plain text passes through too).
// Separate fields avoid android.net.Uri dependencies in unit tests
fun buildLrcFile(
    title: String,
    artist: String?,
    album: String?,
    text: String
): String {
    val headers = listOfNotNull(
        "[ti:$title]",
        artist?.takeIf { it.isNotBlank() }?.let { "[ar:$it]" },
        album?.takeIf { it.isNotBlank() }?.let { "[al:$it]" }
    )
    val body = editorLinesToText(textToEditorLines(text))
    return if (body.isEmpty()) {
        headers.joinToString("\n")
    } else {
        (headers + body).joinToString("\n")
    }
}
