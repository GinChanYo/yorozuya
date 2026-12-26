package io.github.ginchanyo.yorozuya

// LRC format: "[mm:ss.xx] text" lines into timed lines for the synced view and the editor.
// Pure functions, tested without Android

// [mm:ss.xx] text -> groups: minutes, seconds, fraction, text
private val LRC_LINE = Regex("""^\[(\d+):(\d+)\.(\d+)]\s*(.*)$""")

// Empty text means pause
data class LyricLine(
    val timeMs: Long,
    val text: String
)

// Parses one LRC line; null if it has no timestamp
fun parseLrcLine(line: String): LyricLine? {
    return LRC_LINE.find(line)?.let { match ->
        val (min, sec, frac, text) = match.destructured

        // ".34" = centiseconds, ".345" = milliseconds: normalize both to 3 digits
        val ms = frac.padEnd(3, '0').take(3).toLong()
        val timestamp = min.toLong() * 60_000 + sec.toLong() * 1000 + ms

        LyricLine(timeMs = timestamp, text = text.trim())
    }
}

// Line without tag ([ar: ...], trash) gets thrown away
fun parseSyncedLyrics(synced: String): List<LyricLine> {
    return synced.lines().mapNotNull(::parseLrcLine)
}
