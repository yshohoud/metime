package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Feature 007 T012 (research R2, R6): numbers, dates and genres as tags write them. */
class TagValuesTest {
    @Test
    fun trackNumbersInEachFormTagsUse() {
        assertEquals(3, TagValues.trackNumber("3"))
        assertEquals(3, TagValues.trackNumber("3/12"))
        assertEquals(3, TagValues.trackNumber(" 03 "))
        assertEquals(999, TagValues.trackNumber("999"))
    }

    @Test
    fun trackNumbersOutOfRangeOrNotNumbersAreMissing() {
        for (raw in listOf(null, "", "0", "abc", "1000", "-1", "3a", "/12", "99999999999999")) {
            assertNull(TagValues.trackNumber(raw), raw)
        }
    }

    @Test
    fun discNumbers() {
        assertEquals(2, TagValues.discNumber("2/2"))
        assertEquals(99, TagValues.discNumber("99"))
        assertNull(TagValues.discNumber("100"))
        assertNull(TagValues.discNumber("0/2"))
    }

    @Test
    fun datesKeepTheirPrecision() {
        assertEquals("1987", TagValues.releaseDate("1987")?.iso)
        assertEquals("2005-01", TagValues.releaseDate("2005-01")?.iso)
        assertEquals("2005-01-25", TagValues.releaseDate("2005-01-25T00:00:00Z")?.iso)
        assertEquals("2005-01-25", TagValues.releaseDate(" 2005-01-25 ")?.iso)
        assertEquals(1987, TagValues.releaseDate("1987")?.year)
    }

    @Test
    fun aBadPartOfADateIsDroppedNotGuessed() {
        assertEquals("2005", TagValues.releaseDate("2005-13-01")?.iso)
        assertEquals("2005-02", TagValues.releaseDate("2005-02-30")?.iso)
        for (raw in listOf(null, "", "garbage", "87", "0000", "19-87")) assertNull(TagValues.releaseDate(raw), raw)
    }

    @Test
    fun genresInId3NumberFormsAreNamed() {
        assertEquals("Rock", TagValues.genre("(17)"))
        assertEquals("Rock", TagValues.genre("17"))
        assertEquals("Blues", TagValues.genre("(0)"))
        assertEquals("Hard Rock", TagValues.genre("(79)Hard Rock"))
        assertEquals("Remix", TagValues.genre("(RX)"))
        assertEquals("Cover", TagValues.genre("(CR)"))
    }

    @Test
    fun namedGenresStayAsTheyAre() {
        assertEquals("Rock", TagValues.genre("Rock"))
        assertEquals("Arabic Classical", TagValues.genre(" Arabic  Classical "))
    }

    @Test
    fun unknownGenreNumbersAreMissing() {
        for (raw in listOf(null, "", "(255)", "255", "(-1)", "()")) assertNull(TagValues.genre(raw), raw)
    }
}
