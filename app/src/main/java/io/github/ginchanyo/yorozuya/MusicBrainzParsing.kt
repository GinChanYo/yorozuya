package io.github.ginchanyo.yorozuya

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// How MusicBrainz answers look, and their translation into the domain types of MusicBrainzModels.kt.
// The raw models are private to this file: every parser that reads them lives here too, so nothing else
// in the app depends on MusicBrainz's JSON format. Pure functions, unit-tested without network calls

// Own parser: other Json instances have domain-specific settings, here only unknown keys matter
private val mbJson = Json { ignoreUnknownKeys = true }

// Raw response models, private: nothing outside this file sees MusicBrainz's format, only domain models.
// @SerialName - JSON key differs from the Kotlin name (dashes aren't allowed in names), like C# [JsonPropertyName].
// Defaults: MusicBrainz omits fields it has no data for
@Serializable
private data class MbSearchResponse(
    @SerialName("release-groups")
    val releaseGroups: List<MbReleaseGroup> = emptyList(),
)

@Serializable
private data class MbReleaseGroup(
    val id: String,
    val title: String,
    // How well the result matches the query, 0-100
    val score: Int = 0,
    @SerialName("primary-type")
    val primaryType: String? = null,
    @SerialName("first-release-date")
    val firstReleaseDate: String? = null,
    @SerialName("artist-credit")
    val artistCredit: List<MbArtistCredit> = emptyList(),
)

// One credited artist; joinphrase glues it to the next one (" feat. ", " & "), "" for the last
@Serializable
private data class MbArtistCredit(
    val name: String,
    val joinphrase: String = "",
)

// Recording search (last step of the chain): every recording carries the releases it appears on, and only
// their release group matters here (one album, all editions). The score sits on the recording, not on the group
@Serializable
private data class MbRecordingResponse(
    val recordings: List<MbRecording> = emptyList(),
)

@Serializable
private data class MbRecording(
    val score: Int = 0,
    val releases: List<MbRelease> = emptyList(),
)

@Serializable
private data class MbRelease(
    @SerialName("release-group")
    val releaseGroup: MbReleaseGroup? = null,
)

@Serializable
private data class MbArtistSearchResponse(
    val artists: List<MbArtist> = emptyList(),
)

@Serializable
private data class MbArtist(
    val id: String,
    val name: String,
    @SerialName("sort-name")
    val sortName: String = "",
    val disambiguation: String = "",
    val country: String? = null,
    val type: String? = null,
    val score: Int = 0,
)

@Serializable
private data class MbGenre(
    val name: String,
    val count: Int = 0,
)

@Serializable
private data class MbReleaseGroupDetail(
    @SerialName("primary-type")
    val primaryType: String? = null,
    @SerialName("first-release-date")
    val firstReleaseDate: String? = null,
    val genres: List<MbGenre> = emptyList(),
)

@Serializable
private data class MbReleaseBrowseResponse(
    val releases: List<MbReleaseFull> = emptyList(),
)

@Serializable
private data class MbReleaseFull(
    val date: String? = null,
    val country: String? = null,
    @SerialName("label-info")
    val labelInfo: List<MbLabelInfo> = emptyList(),
)

@Serializable
private data class MbLabelInfo(
    val label: MbLabel? = null,
)

@Serializable
private data class MbLabel(
    val name: String? = null,
)

// Track list of a release group: every edition (release) carries its media, every medium its tracks.
// A track's own title can differ from the recording's ("Airbag (remastered)"), so both are collected
@Serializable
private data class MbReleaseTracksResponse(
    val releases: List<MbReleaseTracks> = emptyList(),
)

@Serializable
private data class MbReleaseTracks(
    val media: List<MbMedium> = emptyList(),
)

@Serializable
private data class MbMedium(
    val tracks: List<MbTrack> = emptyList(),
)

@Serializable
private data class MbTrack(
    val title: String = "",
    val recording: MbRecordingTitle? = null,
)

@Serializable
private data class MbRecordingTitle(
    val title: String = "",
)

// Shared by both parsers; the score comes from outside, since a release group nested in a release carries none
private fun MbReleaseGroup.toCandidate(score: Int): CoverCandidate = CoverCandidate(
    mbid = id,
    title = title,
    artist = artistCredit.joinToString("") { it.name + it.joinphrase },
    year = firstReleaseDate?.take(4)?.takeIf { it.isNotBlank() },
    type = primaryType,
    score = score,
)

// Pure parser so unit tests can verify JSON mapping without network calls
fun parseReleaseGroups(body: String): List<CoverCandidate> {
    val parsed = mbJson.decodeFromString<MbSearchResponse>(body)
    return parsed.releaseGroups.map { rg -> rg.toCandidate(rg.score) }
}

// Recording search returns many editions of the same album; keep the first (highest-scoring) per release-group
fun parseRecordingReleaseGroups(body: String): List<CoverCandidate> {
    val parsed = mbJson.decodeFromString<MbRecordingResponse>(body)
    return parsed.recordings
        .flatMap { recording ->
            recording.releases.mapNotNull { release ->
                release.releaseGroup?.toCandidate(recording.score)
            }
        }
        .distinctBy { it.mbid }
        .take(12)
}

// Pure parser for /ws/2/artist, tested without network like the others
fun parseArtists(body: String): List<ArtistCandidate> {
    val parsed = mbJson.decodeFromString<MbArtistSearchResponse>(body)
    return parsed.artists.map { artist ->
        ArtistCandidate(
            mbid = artist.id,
            name = artist.name,
            sortName = artist.sortName,
            disambiguation = artist.disambiguation,
            country = artist.country,
            type = artist.type,
            score = artist.score,
        )
    }
}

// Every distinct song title of a release group, across all its editions
fun parseReleaseTrackTitles(body: String): List<String> =
    mbJson.decodeFromString<MbReleaseTracksResponse>(body)
        .releases
        .flatMap { release -> release.media }
        .flatMap { medium -> medium.tracks }
        .flatMap { track -> listOf(track.title, track.recording?.title.orEmpty()) }
        .filter { it.isNotBlank() }
        .distinct()

// Release info from the two answers fetchReleaseInfo collects: the release group itself (type, first date,
// genres) and the browse of its releases (every edition with its date, country and labels).
// The earliest dated edition gives date, country and label; the genre with the most votes wins;
// with no dated edition at all the group's first-release-date stands in for the date
fun parseReleaseInfo(groupBody: String, releasesBody: String): ReleaseInfo {
    val group = mbJson.decodeFromString<MbReleaseGroupDetail>(groupBody)
    val releases = mbJson.decodeFromString<MbReleaseBrowseResponse>(releasesBody).releases

    val earliest = releases
        .sortedBy { it.date?.takeIf { d -> d.isNotBlank() } ?: "9999" }
        .firstOrNull()

    val topGenre = group.genres
        .filter { it.name.isNotBlank() }
        .maxByOrNull { it.count }
        ?.name

    val labelName = earliest
        ?.labelInfo
        ?.firstNotNullOfOrNull { it.label?.name?.takeIf { n -> n.isNotBlank() } }

    val date = earliest?.date?.takeIf { it.isNotBlank() }
        ?: group.firstReleaseDate?.takeIf { it.isNotBlank() }

    val country = earliest?.country?.takeIf { it.isNotBlank() }

    return ReleaseInfo(
        date = date,
        country = country,
        label = labelName,
        primaryType = group.primaryType?.takeIf { it.isNotBlank() },
        genre = topGenre,
    )
}
