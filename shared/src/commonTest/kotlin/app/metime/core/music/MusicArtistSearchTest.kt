package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Finding an artist's photo by the tagged name (research R15): the right artist or none, and its credit. */
class MusicArtistSearchTest {
    private fun entities(vararg names: Pair<String, List<String>>): String =
        names.joinToString(",", """{"entities":{""", "}}") { (id, all) ->
            val aliases = all.drop(1).joinToString(",") { """{"value":"$it"}""" }
            """"$id":{"labels":{"en":{"value":"${all.first()}"}},"aliases":{"en":[$aliases]}}"""
        }

    private fun match(
        artist: String,
        vararg names: Pair<String, List<String>>,
    ) = MusicArtistSearch.matches(entities(*names), names.map { it.first }, artist).singleOrNull()

    @Test
    fun theSearchSendsOnlyTheArtistsNameAndAsksForMusicArtists() {
        val url = MusicArtistSearch.searchUrl("The \"Fixtures\"")
        assertTrue("srsearch=The+Fixtures+haswbstatement%3AP434&" in url, url)
    }

    @Test
    fun theArtistIsMatchedByNameOrAlias() {
        assertEquals("Q1", match("The Fixtures", "Q1" to listOf("Fixtures")))
        assertEquals("Q1", match("Ann Sample", "Q1" to listOf("Annabel Sample", "Ann Sample")))
        assertEquals("Q1", match("Dr Ann Marie Sample", "Q1" to listOf("Ann Marie Sample")), "an honorific in the tag")
        assertEquals("Q1", match("Ann Johnson", "Q1" to listOf("Ann Jonson")), "a name spelled one letter apart")
        assertEquals("Q2", match("Ann Johnson", "Q1" to listOf("Ann Jonson"), "Q2" to listOf("Ann Johnson")))
    }

    @Test
    fun someoneElseIsNeverTaken() {
        assertNull(match("Sample", "Q1" to listOf("Ann Sample")))
        assertNull(match("Ann Sample", "Q1" to listOf("Sample")))
        assertNull(match("Fixture", "Q1" to listOf("Fixtures")), "a one-word name must be the same")
        assertEquals(emptyList(), MusicArtistSearch.matches("not json", listOf("Q1"), "Fixtures"))
    }

    @Test
    fun artistsOfTheSameNameAreAllFound() {
        val names = arrayOf("Q1" to listOf("Fixtures"), "Q2" to listOf("The Fixtures"), "Q3" to listOf("Fixtures 2002"))
        assertEquals(
            listOf("Q1", "Q2"),
            MusicArtistSearch.matches(entities(*names), listOf("Q1", "Q2", "Q3"), "Fixtures"),
        )
    }

    @Test
    fun theMostTellingTitlesAreAskedAbout() {
        assertEquals(
            listOf("Quiet Hours", "First Light", "Second Wind", "Third Time"),
            MusicArtistSearch.titles(
                "Quiet Hours (Deluxe Edition)",
                listOf(
                    "Track 1",
                    "02",
                    "Hello",
                    "First Light",
                    "first light",
                    "Second Wind [Remastered]",
                    "Third Time",
                ),
            ),
        )
    }

    @Test
    fun thePreferredPictureIsUsed() {
        fun claim(
            file: String,
            rank: String,
        ) = """{"mainsnak":{"datavalue":{"value":"$file"}},"rank":"$rank"}"""
        val claims = listOf(claim("old.jpg", "deprecated"), claim("a.jpg", "normal"), claim("b.jpg", "preferred"))
        assertEquals("b.jpg", MusicArtistSearch.photoFile("""{"claims":{"P18":[${claims.joinToString(",")}]}}"""))
        assertNull(MusicArtistSearch.photoFile("""{"claims":{}}"""))
    }

    private fun details(
        license: String,
        author: String?,
        picture: String = "https://upload.wikimedia.org/a.jpg",
    ): String {
        val artist = author?.let { ""","Artist":{"value":"$it"}""" }.orEmpty()
        return """{"query":{"pages":{"7":{"imageinfo":[{"thumburl":"$picture",""" +
            """"descriptionurl":"https://commons.wikimedia.org/wiki/File:A.jpg",""" +
            """"extmetadata":{"LicenseShortName":{"value":"$license"}$artist}}]}}}}"""
    }

    @Test
    fun theCreditIsPlainText() {
        val hidden = "<span style='display: none;'>Unknown</span>"
        val (url, credit) = MusicArtistSearch.photo(details("CC BY-SA 4.0", "<a href='//x'>Pat &amp; Co</a>$hidden"))!!
        assertEquals("https://upload.wikimedia.org/a.jpg", url)
        assertEquals(
            PictureCredit("Pat & Co", "CC BY-SA 4.0", "https://commons.wikimedia.org/wiki/File:A.jpg"),
            credit,
        )
    }

    @Test
    fun theAuthorsOwnAttributionIsUsed() {
        val json =
            details(
                "Attribution",
                "Pat",
            ).replace(""""extmetadata":{""", """"extmetadata":{"Attribution":{"value":"Photo by Pat"},""")
        assertEquals("Photo by Pat", MusicArtistSearch.photo(json)?.second?.author)
    }

    @Test
    fun anAlbumTitleThatNamesNothingIsNotSearched() {
        assertEquals(listOf("First Light"), MusicArtistSearch.titles("÷", listOf("First Light")))
    }

    @Test
    fun aTagMayBeAnotherWayToWriteAName() {
        fun mayBe(
            tag: String,
            name: String,
        ) = ArtistNames.mayBe(ArtistNames.words(tag), ArtistNames.words(name))
        assertTrue(mayBe("Ann Sample Orchestra", "Ann Sample"))
        assertTrue(mayBe("Fixtures Band", "The Fixtures"))
        assertTrue(mayBe("Fixturs", "Fixtures"))
        assertTrue(mayBe("Ann Sample", "Ann Marie Sample"))
        listOf(
            "John Fixture" to "John Sample",
            "Ann Fixtures" to "Fixtures",
            "Royal City Orchestra Plays Fixtures" to "Fixtures",
            "City Symphony Ann Sample" to "Ann Sample",
            "Sample" to "Ann Sample",
        ).forEach { (tag, name) -> assertTrue(!mayBe(tag, name), "$tag / $name") }
    }

    @Test
    fun aPictureThatCannotBeCreditedOrIsElsewhereIsNotUsed() {
        assertNull(MusicArtistSearch.photo(details("CC BY 4.0", author = null)), "the licence needs its author")
        assertNull(MusicArtistSearch.photo(details("GFDL", "Pat")))
        assertNull(MusicArtistSearch.photo(details("CC0", "Pat", picture = "https://example.com/a.jpg")))
        assertNull(MusicArtistSearch.photo("""{"query":{"pages":{"-1":{"missing":""}}}}"""))
        assertEquals(null, MusicArtistSearch.photo(details("Public domain", author = null))?.second?.author)
    }
}
