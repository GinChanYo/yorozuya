package io.github.ginchanyo.yorozuya

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Unit tests for the MusicBrainz search helpers: release-group and recording parsing, query building (no network)
class MusicBrainzTest {
    @Test
    fun `two release groups are parsed, missing optional fields become null`() {
        val body = """
            {
              "created": "2026-12-13T00:00:00.000Z",
              "count": 2,
              "release-groups": [
                {
                  "id": "b1392450-e666-3926-a536-22c65f834433",
                  "score": 100,
                  "title": "OK Computer",
                  "primary-type": "Album",
                  "first-release-date": "1997-05-21",
                  "artist-credit": [ { "name": "Radiohead", "artist": { "id": "x", "name": "Radiohead" } } ]
                },
                {
                  "id": "id-2",
                  "title": "OK Computer OKNOTOK",
                  "artist-credit": [ { "name": "Radiohead" } ]
                }
              ]
            }
        """.trimIndent()

        val result = parseReleaseGroups(body)

        assertEquals(2, result.size)
        assertEquals(
            CoverCandidate("b1392450-e666-3926-a536-22c65f834433", "OK Computer", "Radiohead", "1997", "Album", 100),
            result[0]
        )
        assertNull(result[1].year)
        assertNull(result[1].type)
        // No score in the JSON -> 0, never picked automatically
        assertEquals(0, result[1].score)
    }

    @Test
    fun `auto candidates keep order, drop low scores, take at most three`() {
        fun c(id: String, score: Int) = CoverCandidate(id, "T", "A", null, null, score)
        val items = listOf(c("a", 95), c("b", 80), c("c", 100), c("d", 90), c("e", 99))

        assertEquals(listOf("a", "c", "d"), pickAutoCandidates(items, CoverSearchStep.EXACT).map { it.mbid })
    }

    @Test
    fun `no confident candidates gives an empty list`() {
        val items = listOf(CoverCandidate("a", "T", "A", null, null, AUTO_COVER_MIN_SCORE - 1))
        assertTrue(pickAutoCandidates(items, CoverSearchStep.LOOSE).isEmpty())
    }

    @Test
    fun `several artists are joined with their join phrases`() {
        val body = """
            {
              "release-groups": [
                {
                  "id": "id-1",
                  "title": "Song",
                  "artist-credit": [
                    { "name": "A", "joinphrase": " feat. " },
                    { "name": "B" }
                  ]
                }
              ]
            }
        """.trimIndent()

        assertEquals("A feat. B", parseReleaseGroups(body)[0].artist)
    }

    @Test
    fun `empty result list`() {
        assertTrue(parseReleaseGroups("""{"release-groups": []}""").isEmpty())
    }

    @Test
    fun `blank first-release-date gives no year`() {
        val body = """{"release-groups": [{"id": "1", "title": "T", "first-release-date": ""}]}"""
        assertNull(parseReleaseGroups(body)[0].year)
    }

    @Test
    fun `query with album and artist`() {
        assertEquals(
            """releasegroup:"OK Computer" AND artist:"Radiohead"""",
            buildReleaseGroupQuery("OK Computer", "Radiohead")
        )
    }

    @Test
    fun `quotes and backslashes are escaped`() {
        assertEquals(
            """releasegroup:"Say \"Hi\" \\ Bye"""",
            buildReleaseGroupQuery("""Say "Hi" \ Bye""", null)
        )
    }

    @Test
    fun `blank or null artist gives the album part only`() {
        val expected = """releasegroup:"Album""""
        assertEquals(expected, buildReleaseGroupQuery("Album", null))
        assertEquals(expected, buildReleaseGroupQuery("Album", "  "))
    }

    @Test
    fun `cover art url`() {
        assertEquals(
            "https://coverartarchive.org/release-group/abc/front-250",
            coverArtUrl("abc", 250)
        )
    }

    @Test
    fun `a song-step candidate is never saved automatically`() {
        // Score 100 is the recording's, not the album's: the song may sit on a compilation
        val items = listOf(CoverCandidate("a", "T", "A", null, null, 100))
        assertTrue(pickAutoCandidates(items, CoverSearchStep.SONG).isEmpty())
    }

    @Test
    fun `loose query drops punctuation and keeps every word`() {
        assertEquals(
            """releasegroup:(OK Computer OKNOTOK 1997) AND artist:"Radiohead"""",
            buildLooseReleaseGroupQuery("OK Computer: OKNOTOK (1997)", "Radiohead")
        )
    }

    @Test
    fun `loose query keeps non-latin words`() {
        // Han, hiragana and katakana are all \p{L}, so the title stays one token
        assertEquals(
            "releasegroup:(残響のテロル)",
            buildLooseReleaseGroupQuery("残響のテロル", "  ")
        )
    }

    @Test
    fun `an album without letters or digits has no loose query`() {
        assertNull(buildLooseReleaseGroupQuery("??? - ???", "Radiohead"))
        assertNull(buildLooseReleaseGroupQuery("", null))
    }

    @Test
    fun `recording query with and without an artist`() {
        assertEquals(
            """recording:"Paranoid Android" AND artist:"Radiohead"""",
            buildRecordingQuery("Paranoid Android", "Radiohead")
        )
        assertEquals("""recording:"Intro"""", buildRecordingQuery("Intro", " "))
    }

    @Test
    fun `recording search keeps one candidate per release group, scored by the recording`() {
        val body = """
            {
              "recordings": [
                {
                  "score": 100,
                  "title": "Paranoid Android",
                  "releases": [
                    {
                      "id": "rel-1",
                      "release-group": {
                        "id": "rg-1",
                        "title": "OK Computer",
                        "primary-type": "Album",
                        "first-release-date": "1997-05-21",
                        "artist-credit": [ { "name": "Radiohead" } ]
                      }
                    },
                    {
                      "id": "rel-2",
                      "release-group": {
                        "id": "rg-1",
                        "title": "OK Computer",
                        "artist-credit": [ { "name": "Radiohead" } ]
                      }
                    }
                  ]
                },
                {
                  "score": 78,
                  "title": "Paranoid Android (live)",
                  "releases": [
                    {
                      "id": "rel-3",
                      "release-group": {
                        "id": "rg-1",
                        "title": "OK Computer",
                        "artist-credit": [ { "name": "Radiohead" } ]
                      }
                    },
                    {
                      "id": "rel-4",
                      "release-group": {
                        "id": "rg-2",
                        "title": "Best Of",
                        "primary-type": "Compilation",
                        "artist-credit": [ { "name": "Radiohead" } ]
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val result = parseRecordingReleaseGroups(body)

        // Editions of the same album collapse into one candidate, the first (best-scoring) one wins
        assertEquals(listOf("rg-1", "rg-2"), result.map { it.mbid })
        assertEquals(
            CoverCandidate("rg-1", "OK Computer", "Radiohead", "1997", "Album", 100),
            result[0]
        )
        // Score comes from the recording: a release-group inside a release carries none
        assertEquals(78, result[1].score)
    }

    @Test
    fun `releases without a release group and empty results are skipped`() {
        assertTrue(parseRecordingReleaseGroups("""{"recordings": [{"score": 90, "releases": [{"id": "r1"}]}]}""").isEmpty())
        assertTrue(parseRecordingReleaseGroups("""{"recordings": []}""").isEmpty())
    }

    @Test
    fun `recording search returns at most twelve candidates`() {
        // One recording on 15 different albums - the grid must not grow without bound
        val releases = (1..15).joinToString(",") { i ->
            """{"release-group": {"id": "rg-$i", "title": "Album $i"}}"""
        }
        val body = """{"recordings": [{"score": 95, "releases": [$releases]}]}"""

        assertEquals(12, parseRecordingReleaseGroups(body).size)
    }

    @Test
    fun `an artist query also looks at aliases and sort names`() {
        // MusicBrainz keeps the primary name in its original script, latin forms live as aliases / sort-name
        assertEquals(
            """(artist:"Anri" OR alias:"Anri" OR sortname:"Anri")""",
            buildArtistQuery("Anri")
        )
    }

    @Test
    fun `an artist query escapes every clause`() {
        val expected = """(artist:"A\"B" OR alias:"A\"B" OR sortname:"A\"B")"""
        assertEquals(expected, buildArtistQuery("""A"B"""))
    }

    @Test
    fun `artists are parsed, missing optional fields fall back to defaults`() {
        val body = """
            {
              "count": 2,
              "artists": [
                {
                  "id": "2e178faf-fbe6-44b3-8339-1b13e8ecc754",
                  "score": 99,
                  "name": "杏里",
                  "sort-name": "Anri",
                  "country": "JP",
                  "type": "Person",
                  "disambiguation": "Japanese city pop singer-songwriter"
                },
                { "id": "id-2", "name": "ANRI" }
              ]
            }
        """.trimIndent()

        val result = parseArtists(body)

        assertEquals(
            ArtistCandidate(
                "2e178faf-fbe6-44b3-8339-1b13e8ecc754",
                "杏里",
                "Anri",
                "Japanese city pop singer-songwriter",
                "JP",
                "Person",
                99,
            ),
            result[0]
        )
        // A browse / search answer may omit everything but id and name
        assertEquals(ArtistCandidate("id-2", "ANRI", "", "", null, null, 0), result[1])
    }

    @Test
    fun `discography is newest first, undated albums last, ties by title`() {
        fun c(title: String, year: String?) = CoverCandidate("mbid-$title", title, "A", year, null, 0)
        val items = listOf(
            c("Unknown", null),
            c("Timely", "1983"),
            c("Bi Ki Ni", "1983"),
            c("Heaven Beach", "1982"),
            c("Cat's Eye", "2023"),
        )

        assertEquals(
            listOf("Cat's Eye", "Bi Ki Ni", "Timely", "Heaven Beach", "Unknown"),
            sortDiscography(items).map { it.title }
        )
    }

    @Test
    fun `a browsed discography is never saved automatically`() {
        // Browse answers carry no score at all, so a perfect-looking 100 must not slip through either
        val items = listOf(CoverCandidate("a", "T", "A", null, null, 100))
        assertTrue(pickAutoCandidates(items, CoverSearchStep.ARTIST).isEmpty())
    }

    @Test
    fun `a discography filter keeps one primary type, ALL keeps untyped releases too`() {
        fun c(title: String, type: String?) = CoverCandidate("mbid-$title", title, "A", null, type, 0)
        val items = listOf(c("LP", "Album"), c("45", "Single"), c("Mini", "EP"), c("Live", null))

        assertEquals(items, items.filterByType(ReleaseTypeFilter.ALL))
        assertEquals(listOf("LP"), items.filterByType(ReleaseTypeFilter.ALBUM).map { it.title })
        assertEquals(listOf("45"), items.filterByType(ReleaseTypeFilter.SINGLE).map { it.title })
        assertEquals(listOf("Mini"), items.filterByType(ReleaseTypeFilter.EP).map { it.title })
    }

    @Test
    fun `track titles of all editions are collected and deduped`() {
        val body = """
            {
              "release-count": 2,
              "releases": [
                {
                  "media": [
                    {
                      "tracks": [
                        { "number": "1", "title": "Airbag", "recording": { "title": "Airbag" } },
                        { "number": "2", "title": "Paranoid Android", "recording": { "title": "Paranoid Android" } }
                      ]
                    }
                  ]
                },
                {
                  "media": [
                    { "tracks": [ { "number": "1", "title": "Airbag" } ] },
                    { "tracks": [ { "number": "1", "title": "Lull", "recording": { "title": "Lull (remastered)" } } ] }
                  ]
                }
              ]
            }
        """.trimIndent()

        val titles = parseReleaseTrackTitles(body)

        // Both the track's own title and the recording's are kept: editions rename tracks
        assertEquals(listOf("Airbag", "Paranoid Android", "Lull", "Lull (remastered)"), titles)
    }

    @Test
    fun `a release without media parses to an empty list`() {
        assertEquals(emptyList<String>(), parseReleaseTrackTitles("""{ "releases": [ { } ] }"""))
    }

    @Test
    fun `title keys ignore case, spaces and punctuation`() {
        assertEquals(titleKey("Paranoid Android"), titleKey("paranoid-android"))
        assertEquals(titleKey("Let It Be!"), titleKey("let it be"))
        // Different songs still differ, and non-latin titles survive
        assertTrue(titleKey("Airbag") != titleKey("Lull"))
        assertEquals("\u30aa\u30ea\u30d3\u30a2\u306e\u6728", titleKey("\u30aa\u30ea\u30d3\u30a2\u306e\u6728"))
    }

    // Release info: the shape checked against the live API on 2026-12-23 (release-group?inc=genres and
    // release?release-group=..&inc=labels). The earliest dated edition wins, an undated one never does
    @Test
    fun parseReleaseInfo_takesEarliestEditionAndTopGenre() {
        val group = """
            {"primary-type":"Album","first-release-date":"1997-05-21",
             "genres":[{"name":"rock","count":5},{"name":"alternative rock","count":9},{"name":"","count":20}]}
        """.trimIndent()
        val releases = """
            {"releases":[
              {"date":"1997-06-16","country":"GB","label-info":[{"label":{"name":"Parlophone"}}]},
              {"date":"1997-05-21","country":"JP","label-info":[{"label":null},{"label":{"name":"Toshiba EMI"}}]},
              {"date":"","country":"XW"}
            ]}
        """.trimIndent()

        val info = parseReleaseInfo(group, releases)

        assertEquals("1997-05-21", info.date)
        assertEquals("JP", info.country)
        // The first label-info entry has no label; the first named one is taken
        assertEquals("Toshiba EMI", info.label)
        assertEquals("Album", info.primaryType)
        // A blank genre name is ignored even with the most votes
        assertEquals("alternative rock", info.genre)
    }

    @Test
    fun parseReleaseInfo_withoutEditionsFallsBackToTheGroup() {
        val group = """{"primary-type":"","first-release-date":"2001-01-01","genres":[]}"""
        val releases = """{"releases":[]}"""

        val info = parseReleaseInfo(group, releases)

        assertEquals("2001-01-01", info.date)
        assertNull(info.country)
        assertNull(info.label)
        // Blank type and no genres come back as null, not as ""
        assertNull(info.primaryType)
        assertNull(info.genre)
    }
}
