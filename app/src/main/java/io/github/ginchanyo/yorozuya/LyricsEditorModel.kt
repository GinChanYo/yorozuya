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

// The text the editor opens with: the cached lyrics (synced preferred, else plain; nothing cached -> empty),
// with the manual offset baked into the times, so the editor shows what is heard
fun editorInitialText(cached: LyricsResult?, offsetMs: Long): String {
    val raw = when (cached) {
        is LyricsResult.Found -> cached.synced ?: cached.plain ?: ""
        else -> ""
    }
    return if (offsetMs != 0L) editorLinesToText(textToEditorLines(raw).shifted(offsetMs)) else raw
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

// The three tags that can be corrected; label is the text shown in the dialog
enum class TagField(val label: String) { TITLE("Title"), ARTIST("Artist"), ALBUM("Album") }

// One tag that differs between the track and a picked LRCLIB result; old = null when the track has no such tag
data class TagChange(val field: TagField, val old: String?, val new: String)

// Diffs current track tags against an LRCLIB search hit; blank or identical LRCLIB fields are skipped.
// Separate strings avoid android.net.Uri dependencies in unit tests
fun tagChanges(
    title: String,
    artist: String?,
    album: String?,
    item: LrcLibResponse
): List<TagChange> {
    // Local function: visible only inside tagChanges
    fun diff(field: TagField, old: String?, rawNew: String?): TagChange? {
        val trimmed = rawNew?.trim()
        if (trimmed.isNullOrEmpty() || trimmed == old) return null
        return TagChange(field = field, old = old, new = trimmed)
    }

    // listOfNotNull - builds a list and drops the nulls (fields that don't differ)
    return listOfNotNull(
        diff(TagField.TITLE, title, item.trackName),
        diff(TagField.ARTIST, artist, item.artistName),
        diff(TagField.ALBUM, album, item.albumName)
    )
}

// The value a "Replace" in "Use tags from LRCLIB?" saves for one field: the result's value when that field
// changed, the current tag otherwise (a missing tag becomes "", i.e. no correction)
fun List<TagChange>.valueFor(field: TagField, current: String?): String =
    find { it.field == field }?.new ?: current ?: ""
