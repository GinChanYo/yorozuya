package io.github.ginchanyo.yorozuya

// What gets sent to MusicBrainz: Lucene query strings for the search endpoint, and the Cover Art Archive
// image address. Pure string building, tested without network

// Inside a quoted Lucene phrase only \ and " are special. Backslash first, or the escapes added for quotes double
private fun escapeLucenePhrase(value: String): String =
    value.replace("\\", "\\\\").replace("\"", "\\\"")

private fun phrase(field: String, value: String): String =
    """$field:"${escapeLucenePhrase(value)}""""

// Lucene query for the release-group search: releasegroup:"Album" AND artist:"Artist"; blank artist -> album part only.
// "?: return" - Elvis with return: no artist -> leave the function with the album part right away
fun buildReleaseGroupQuery(album: String, artist: String?): String {
    val albumPart = phrase("releasegroup", album)
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return albumPart
    return "$albumPart AND ${phrase("artist", cleanArtist)}"
}

// Tokenized fallback when punctuation/editions break an exact phrase; null if no alphanumeric tokens remain
fun buildLooseReleaseGroupQuery(album: String, artist: String?): String? {
    val tokens = album.split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }
    if (tokens.isEmpty()) return null
    val albumPart = "releasegroup:(${tokens.joinToString(" ")})"
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return albumPart
    return "$albumPart AND ${phrase("artist", cleanArtist)}"
}

// Last step of the chain: the song itself, so a blank or wrong album tag still finds something
fun buildRecordingQuery(title: String, artist: String?): String {
    val titlePart = phrase("recording", title)
    val cleanArtist = artist?.takeIf { it.isNotBlank() } ?: return titlePart
    return "$titlePart AND ${phrase("artist", cleanArtist)}"
}

// Matches localized/scripted names via aliases and romanized sort-name (e.g. Japanese "杏里" <-> "Anri").
// Parentheses are mandatory because Lucene OR has lower precedence than adjacent clauses.
fun buildArtistQuery(name: String): String =
    "(${phrase("artist", name)} OR ${phrase("alias", name)} OR ${phrase("sortname", name)})"

// Cover Art Archive front image URL for a release group (e.g. 250 for thumbnails, 500 for saving)
fun coverArtUrl(mbid: String, size: Int): String =
    "https://coverartarchive.org/release-group/$mbid/front-$size"
