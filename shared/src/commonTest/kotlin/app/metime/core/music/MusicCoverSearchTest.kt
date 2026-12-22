package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Finding an album's cover online (constitution III, "Album covers for local music"; research R14):
 * Wikidata's search finds the album by its tagged name and artist, its MusicBrainz release group
 * leads to the Cover Art Archive. Only the album and artist names are ever sent.
 */
class MusicCoverSearchTest {
    @Test
    fun discAndEditionMarksAreLeftOutOfTheSearch() {
        val cases =
            mapOf(
                "Is There Anybody out There? The Wall: Live 1980-1981 Disc 1" to
                    "Is There Anybody out There? The Wall: Live 1980-1981",
                "AC/DC Live: Collector's Edition (Disc 2)" to "AC/DC Live: Collector's Edition",
                "American Idiot (Parental Advisory)" to "American Idiot",
                "The Endless River (Deluxe Edition)" to "The Endless River",
                "Holiday (Single)" to "Holiday",
                "Alchemy- Dire Straits Live Disc 2" to "Alchemy- Dire Straits Live",
                "The Wall [CD1]" to "The Wall",
                "Rumours (2004 Remaster) [Explicit]" to "Rumours",
                "The Wall" to "The Wall",
            )
        cases.forEach { (tagged, searched) -> assertEquals(searched, MusicCoverSearch.searchTitle(tagged), tagged) }
    }

    @Test
    fun theSearchSendsOnlyTheAlbumAndArtistNames() {
        val url = MusicCoverSearch.searchUrl("The Division Bell", "Pink Floyd")
        assertTrue(url.startsWith("https://www.wikidata.org/w/api.php?"), url)
        val params = url.substringAfter('?').split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
        assertEquals(setOf("action", "list", "srsearch", "srlimit", "srprop", "format"), params.keys)
        assertEquals("The+Division+Bell+Pink+Floyd+haswbstatement%3AP436", params["srsearch"])
    }

    @Test
    fun searchSyntaxInNamesIsNeutralised() {
        val url = MusicCoverSearch.searchUrl("\"Heroes\" -live*", "AC/DC")
        val search = url.substringAfter("srsearch=").substringBefore('&')
        assertEquals("Heroes+live+AC+DC+haswbstatement%3AP436", search)
    }

    @Test
    fun searchHitsAreReadInOrder() {
        val json =
            """{"batchcomplete":"","query":{"searchinfo":{"totalhits":3},
            "search":[{"ns":0,"title":"Q151114"},{"ns":0,"title":"Q645280"},{"ns":0,"title":"Property:P1"}]}}"""
        assertEquals(listOf("Q151114", "Q645280"), MusicCoverSearch.searchHits(json))
        assertEquals(emptyList(), MusicCoverSearch.searchHits("not json"))
        assertEquals(emptyList(), MusicCoverSearch.searchHits("""{"error":{"code":"ratelimited"}}"""))
    }

    @Test
    fun entitiesAreAskedForTogether() {
        val url = MusicCoverSearch.entitiesUrl(listOf("Q1", "Q2"))
        assertTrue("ids=Q1%7CQ2" in url, url)
        assertTrue("props=claims%7Clabels%7Cdescriptions" in url, url)
    }

    private fun claim(group: String) =
        """{"mainsnak":{"snaktype":"value","property":"P436",""" +
            """"datavalue":{"value":"$group","type":"string"}},"rank":"normal"}"""

    private fun entity(
        id: String,
        label: String,
        description: String,
        vararg groups: String,
    ) = """"$id":{"id":"$id","labels":{"en":{"language":"en","value":"$label"}},""" +
        """"descriptions":{"en":{"language":"en","value":"$description"}},""" +
        """"claims":{"P436":[""" + groups.joinToString(",") { claim(it) } + "]}}"

    private fun entities(vararg e: String) = """{"entities":{""" + e.joinToString(",") + "}}"

    private val wall = "f2026101-945b-3d05-9ef4-aa718fc3feef"
    private val wallOther = "71a9bfc2-2ccb-413c-9991-b5774d155159"
    private val live = "4a577994-95db-392a-8e95-bcb817669b1d"
    private val waters = "11111111-2222-3333-4444-555555555555"

    @Test
    fun theAlbumWhoseNameAndArtistMatchIsChosen() {
        val json =
            entities(
                entity(
                    "Q645280",
                    "Is There Anybody Out There? The Wall Live 1980–81",
                    "2000 live album by Pink Floyd",
                    live,
                ),
                entity("Q1", "The Wall – Live in Berlin", "1990 live album by Roger Waters", waters),
                entity("Q151114", "The Wall", "double studio album by British band Pink Floyd", wall, wallOther),
            )
        val ids = listOf("Q645280", "Q1", "Q151114")
        assertEquals(
            listOf(wall, wallOther),
            MusicCoverSearch.releaseGroups(json, ids, "The Wall Disc 1", "Pink Floyd"),
        )
        assertEquals(
            listOf(live),
            MusicCoverSearch.releaseGroups(
                json,
                ids,
                "Is There Anybody out There? The Wall: Live 1980-1981 Disc 2",
                "Pink Floyd",
            ),
        )
    }

    @Test
    fun anotherArtistsAlbumIsNeverChosen() {
        val json = entities(entity("Q1", "The Wall", "album by Some Other Band", waters))
        assertEquals(emptyList(), MusicCoverSearch.releaseGroups(json, listOf("Q1"), "The Wall", "Pink Floyd"))
    }

    @Test
    fun aBandCreditedWithItsLeaderStillMatches() {
        val json = entities(entity("Q2", "Greatest Hits", "1994 compilation album by Bob Seger", wall))
        assertEquals(
            listOf(wall),
            MusicCoverSearch.releaseGroups(json, listOf("Q2"), "Greatest Hits", "Bob Seger & the Silver Bullet Band"),
        )
    }

    @Test
    fun aDuoIsNotMistakenForOneOfItsMembers() {
        val json = entities(entity("Q4", "Bookends", "1968 studio album by Paul Simon", wall))
        assertEquals(emptyList(), MusicCoverSearch.releaseGroups(json, listOf("Q4"), "Bookends", "Simon & Garfunkel"))
        val csny = entities(entity("Q5", "Deja Vu", "album by Stephen Stills", wall))
        assertEquals(
            emptyList(),
            MusicCoverSearch.releaseGroups(csny, listOf("Q5"), "Deja Vu", "Stills, Nash & Young"),
            "no split at commas",
        )
    }

    @Test
    fun theFullArtistIsPreferredToTheLeader() {
        val json =
            entities(
                entity("Q6", "Greatest Hits", "compilation album by Bob Seger", wall),
                entity("Q7", "Greatest Hits", "compilation album by Bob Seger & the Silver Bullet Band", live),
            )
        assertEquals(
            listOf(live),
            MusicCoverSearch.releaseGroups(
                json,
                listOf("Q6", "Q7"),
                "Greatest Hits",
                "Bob Seger & the Silver Bullet Band",
            ),
        )
    }

    @Test
    fun theArtistMustBeWhoTheAlbumIsBy() {
        val json = entities(entity("Q8", "The Wall", "tribute to Pink Floyd by The Fixtures", waters))
        assertEquals(emptyList(), MusicCoverSearch.releaseGroups(json, listOf("Q8"), "The Wall", "Pink Floyd"))
    }

    @Test
    fun numbersInTheNameMustMatch() {
        val now = entities(entity("Q9", "Now That's What I Call Music! 47", "compilation album by The Fixtures", wall))
        assertEquals(
            emptyList(),
            MusicCoverSearch.releaseGroups(now, listOf("Q9"), "Now That's What I Call Music! 45", "The Fixtures"),
        )
        val short = entities(entity("Q10", "Live 81", "live album by The Fixtures", wall))
        assertEquals(emptyList(), MusicCoverSearch.releaseGroups(short, listOf("Q10"), "Live 1981", "The Fixtures"))
        val now45 = entities(entity("Q11", "Now 45", "compilation album by The Fixtures", wall))
        assertEquals(emptyList(), MusicCoverSearch.releaseGroups(now45, listOf("Q11"), "Now 47", "The Fixtures"))
    }

    @Test
    fun variousArtistsAreNeverLookedUp() {
        val json = entities(entity("Q12", "Greatest Hits", "compilation album by various artists", wall))
        assertEquals(
            emptyList(),
            MusicCoverSearch.releaseGroups(json, listOf("Q12"), "Greatest Hits", "Various Artists"),
        )
        assertTrue(!MusicCoverSearch.isSearchable("Various Artists"))
        assertTrue(MusicCoverSearch.isSearchable("Pink Floyd"))
    }

    @Test
    fun theSearchIsNeverTooLong() {
        val url = MusicCoverSearch.searchUrl("Word ".repeat(200), "Artist ".repeat(50))
        val terms = url.substringAfter("srsearch=").substringBefore('&').substringBefore("+haswbstatement")
        assertTrue(terms.length <= MusicCoverSearch.MUSIC_COVER_SEARCH_CHARS, "${terms.length}")
        assertTrue(terms.startsWith("Word+Word"))
    }

    @Test
    fun onlyWellFormedReleaseGroupIdsAreUsed() {
        val json = entities(entity("Q3", "Foiled", "album by Blue October", "../../evil", wall))
        assertEquals(listOf(wall), MusicCoverSearch.releaseGroups(json, listOf("Q3"), "Foiled", "Blue October"))
    }

    @Test
    fun coversComeFromTheCoverArtArchive() {
        assertEquals(
            listOf(
                "https://coverartarchive.org/release-group/$wall/front-1200",
                "https://coverartarchive.org/release-group/$wall/front-500",
            ),
            MusicCoverSearch.coverUrls(wall),
        )
    }
}
