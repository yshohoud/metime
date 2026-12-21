package app.metime.core.music

/**
 * Numbers, dates and genres as tags write them (research R2, R6), parsed defensively: anything out
 * of range or malformed is missing, never guessed (data-model.md music_track.track_number,
 * music_track.disc_number, music_album.release_date).
 */
object TagValues {
    const val MUSIC_TRACK_NUMBER_MAX = 999
    const val MUSIC_DISC_NUMBER_MAX = 99

    /** "3", "3/12" or " 03 " → 3. */
    fun trackNumber(raw: String?): Int? = number(raw, MUSIC_TRACK_NUMBER_MAX)

    fun discNumber(raw: String?): Int? = number(raw, MUSIC_DISC_NUMBER_MAX)

    private fun number(
        raw: String?,
        max: Int,
    ): Int? {
        val part = raw?.substringBefore('/')?.trim() ?: return null
        if (part.isEmpty() || part.length > MAX_DIGITS || !part.all { it in '0'..'9' }) return null
        return part.toInt().takeIf { it in 1..max }
    }

    /** "1987", "2005-01" or "2005-01-25T00:00:00Z", keeping what precision is there. */
    fun releaseDate(raw: String?): ReleaseDate? {
        val match = DATE.matchEntire(raw?.trim() ?: return null) ?: return null
        val year = match.groupValues[1].toInt().takeIf { it >= MIN_YEAR } ?: return null
        val month = match.groupValues[2].toIntOrNull()?.takeIf { it in 1..MONTHS } ?: return ReleaseDate(year)
        val day =
            match.groupValues[DAY_GROUP].toIntOrNull()?.takeIf { it in 1..daysIn(year, month) }
                ?: return ReleaseDate(year, month)
        return ReleaseDate(year, month, day)
    }

    /** "Rock", "(17)", "17" or "(79)Hard Rock" → a genre name; unknown numbers are missing. */
    fun genre(raw: String?): String? {
        val text = TagText.clean(raw) ?: return null
        val parenthesised = PARENTHESISED.matchEntire(text)
        val code =
            when {
                parenthesised != null -> parenthesised.groupValues[1]
                text.length <= MAX_GENRE_DIGITS && text.all { it in '0'..'9' } -> text
                else -> return text
            }
        // ID3v2.3's "(17)Hard Rock": the name after the number is the refinement to show.
        parenthesised?.let { TagText.clean(it.groupValues[2]) }?.let { return it }
        return when (code) {
            "RX" -> "Remix"
            "CR" -> "Cover"
            else ->
                code
                    .takeIf { it.length in 1..MAX_GENRE_DIGITS && it.all { c -> c in '0'..'9' } }
                    ?.let { ID3_GENRES.getOrNull(it.toInt()) }
        }
    }

    private fun daysIn(
        year: Int,
        month: Int,
    ): Int = if (month == FEBRUARY && isLeap(year)) LEAP_FEBRUARY_DAYS else DAYS_IN_MONTH[month - 1]

    private fun isLeap(year: Int): Boolean =
        year % LEAP_EVERY == 0 && (year % NO_LEAP_CENTURY != 0 || year % LEAP_CENTURY == 0)

    private const val FEBRUARY = 2
    private const val LEAP_FEBRUARY_DAYS = 29
    private const val LEAP_EVERY = 4
    private const val NO_LEAP_CENTURY = 100
    private const val LEAP_CENTURY = 400
    private const val DAY_GROUP = 3

    @Suppress("MagicNumber") // The calendar's month lengths, January to December.
    private val DAYS_IN_MONTH = listOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)

    private const val MAX_DIGITS = 4
    private const val MIN_YEAR = 1000
    private const val MONTHS = 12
    private val DATE = Regex("""(\d{4})(?:-(\d{2})(?:-(\d{2}))?)?(?:[T ].*)?""")

    private const val MAX_GENRE_DIGITS = 3

    /** "(17)", "(17)Rock", "(RX)": an ID3 genre number or code in brackets, optionally with a name after. */
    private val PARENTHESISED = Regex("""\(([^)]*)\)(.*)""")

    /** The ID3v1 genres, by number (Winamp's names, spelling corrected). */
    private val ID3_GENRES: List<String?> =
        listOf(
            "Blues",
            "Classic Rock",
            "Country",
            "Dance",
            "Disco",
            "Funk",
            "Grunge",
            "Hip-Hop",
            "Jazz",
            "Metal",
            "New Age",
            "Oldies",
            "Other",
            "Pop",
            "R&B",
            "Rap",
            "Reggae",
            "Rock",
            "Techno",
            "Industrial",
            "Alternative",
            "Ska",
            "Death Metal",
            "Pranks",
            "Soundtrack",
            "Euro-Techno",
            "Ambient",
            "Trip-Hop",
            "Vocal",
            "Jazz+Funk",
            "Fusion",
            "Trance",
            "Classical",
            "Instrumental",
            "Acid",
            "House",
            "Game",
            "Sound Clip",
            "Gospel",
            "Noise",
            "Alternative Rock",
            "Bass",
            "Soul",
            "Punk",
            "Space",
            "Meditative",
            "Instrumental Pop",
            "Instrumental Rock",
            "Ethnic",
            "Gothic",
            "Darkwave",
            "Techno-Industrial",
            "Electronic",
            "Pop-Folk",
            "Eurodance",
            "Dream",
            "Southern Rock",
            "Comedy",
            "Cult",
            "Gangsta",
            "Top 40",
            "Christian Rap",
            "Pop/Funk",
            "Jungle",
            "Native American",
            "Cabaret",
            "New Wave",
            "Psychedelic",
            "Rave",
            "Showtunes",
            "Trailer",
            "Lo-Fi",
            "Tribal",
            "Acid Punk",
            "Acid Jazz",
            "Polka",
            "Retro",
            "Musical",
            "Rock & Roll",
            "Hard Rock",
            "Folk",
            "Folk-Rock",
            "National Folk",
            "Swing",
            "Fast Fusion",
            "Bebop",
            "Latin",
            "Revival",
            "Celtic",
            "Bluegrass",
            "Avantgarde",
            "Gothic Rock",
            "Progressive Rock",
            "Psychedelic Rock",
            "Symphonic Rock",
            "Slow Rock",
            "Big Band",
            "Chorus",
            "Easy Listening",
            "Acoustic",
            "Humour",
            "Speech",
            "Chanson",
            "Opera",
            "Chamber Music",
            "Sonata",
            "Symphony",
            "Booty Bass",
            "Primus",
            "Porn Groove",
            "Satire",
            "Slow Jam",
            "Club",
            "Tango",
            "Samba",
            "Folklore",
            "Ballad",
            "Power Ballad",
            "Rhythmic Soul",
            "Freestyle",
            "Duet",
            "Punk Rock",
            "Drum Solo",
            "A Cappella",
            "Euro-House",
            "Dance Hall",
            "Goa",
            "Drum & Bass",
            "Club-House",
            "Hardcore",
            "Terror",
            "Indie",
            "Britpop",
            null, // 133: left out (an offensive name in the original list)
            "Polsk Punk",
            "Beat",
            "Christian Gangsta Rap",
            "Heavy Metal",
            "Black Metal",
            "Crossover",
            "Contemporary Christian",
            "Christian Rock",
            "Merengue",
            "Salsa",
            "Thrash Metal",
            "Anime",
            "J-Pop",
            "Synthpop",
        )
}

/** A release date at the precision the tags gave (data-model.md music_album.release_date). */
data class ReleaseDate(
    val year: Int,
    val month: Int? = null,
    val day: Int? = null,
) {
    /** "1987", "2005-01" or "2005-01-25". */
    val iso: String
        get() =
            buildString {
                append(year.toString().padStart(YEAR_DIGITS, '0'))
                month?.let { append('-').append(it.toString().padStart(2, '0')) }
                day?.let { append('-').append(it.toString().padStart(2, '0')) }
            }

    /** Year, month, then day; a missing part counts as unknown, not as the first. */
    val precision: Int get() = listOfNotNull(year, month, day).size

    companion object {
        private const val YEAR_DIGITS = 4

        fun parse(iso: String?): ReleaseDate? = TagValues.releaseDate(iso)
    }
}
