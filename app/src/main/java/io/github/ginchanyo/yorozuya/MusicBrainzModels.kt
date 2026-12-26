package io.github.ginchanyo.yorozuya

// MusicBrainz as the rest of the app sees it: the domain types of the search, browse and lookup answers,
// plus the small rules that work on them. No network and no JSON here (those are in MusicBrainz.kt and
// MusicBrainzParsing.kt), so everything in this file is plain Kotlin and covered by JVM tests

// Fetch all saves a cover without asking, so only confident matches (MusicBrainz score 0-100).
// const - compile-time constant, like C# const
const val AUTO_COVER_MIN_SCORE = 90

// One search result for the cover grid. year - first 4 chars of first-release-date; type - "Album", "Single", ...
data class CoverCandidate(
    val mbid: String,
    val title: String,
    val artist: String,
    val year: String?,
    val type: String?,
    val score: Int,
)

// One row of the artist list. name is what MusicBrainz stores (often the original script), sortName is
// usually its latin form, disambiguation separates same-named artists ("Japanese city pop singer")
data class ArtistCandidate(
    val mbid: String,
    val name: String,
    val sortName: String,
    val disambiguation: String,
    val country: String?,
    val type: String?,
    val score: Int,
)

// Same shape as CoverSearchResult, for the artist lookup that precedes a discography browse
sealed interface ArtistSearchResult {
    data class Success(val items: List<ArtistCandidate>) : ArtistSearchResult
    data class Error(val message: String) : ArtistSearchResult
}

data class ReleaseInfo(
    val date: String?,
    val country: String?,
    val label: String?,
    val primaryType: String?,
    val genre: String?,
)

sealed interface TrackTitlesResult {
    data class Success(val titles: List<String>) : TrackTitlesResult
    data class Error(val message: String) : TrackTitlesResult
}

sealed interface ReleaseInfoResult {
    data class Success(val info: ReleaseInfo) : ReleaseInfoResult
    data class Error(val message: String) : ReleaseInfoResult
}

// Which step of the chain produced the results; the label goes above the grid, so the user sees
// how far the search had to stretch for them
enum class CoverSearchStep(val label: String) {
    EXACT("Exact album match"),
    LOOSE("Loose album match"),
    SONG("Found by song"),
    ARTIST("Artist discography"),
}

// Same shape as LyricsSearchResult: a list (maybe empty, step = null) or an error text for the dialog / Fetch all
sealed interface CoverSearchResult {
    data class Success(val items: List<CoverCandidate>, val step: CoverSearchStep?) : CoverSearchResult
    data class Error(val message: String) : CoverSearchResult
}

// Allowlist for Fetch all: only album-level search steps can auto-save by score.
// SONG scores reflect recording match (could be a compilation), and ARTIST browse has no score / is manual.
fun pickAutoCandidates(items: List<CoverCandidate>, step: CoverSearchStep?): List<CoverCandidate> =
    if (step == CoverSearchStep.EXACT || step == CoverSearchStep.LOOSE) {
        items.filter { it.score >= AUTO_COVER_MIN_SCORE }.take(3)
    } else {
        emptyList()
    }

// Sort discography newest-first by year (missing year at the end), then alphabetically by title
fun sortDiscography(items: List<CoverCandidate>): List<CoverCandidate> =
    items.sortedWith(compareByDescending<CoverCandidate> { it.year ?: "0000" }.thenBy { it.title })

// What a browsed discography can be narrowed to. ALL keeps everything, including compilations, live albums
// and groups with no primary type at all
enum class ReleaseTypeFilter(val label: String, val type: String?) {
    ALL("All", null),
    ALBUM("Album", "Album"),
    SINGLE("Single", "Single"),
    EP("EP", "EP"),
}

// Narrows an already browsed discography; no extra request, just fewer cells asking Cover Art Archive
fun List<CoverCandidate>.filterByType(filter: ReleaseTypeFilter): List<CoverCandidate> =
    if (filter.type == null) this else this.filter { it.type == filter.type }

// Key for comparing a file's title with a MusicBrainz one: case, spaces and punctuation differ far too often
// ("Paranoid Android" / "paranoid android" / "Paranoid-Android"), everything else is left alone so that
// titles in any script still compare correctly
fun titleKey(title: String): String =
    title.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), "")
