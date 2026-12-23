package app.metime.core.music

/**
 * Whether an album is music or other audio (a recitation, audiobook, course or talk), for its card's
 * icon (FR-020a). The tagged genre says it: a spoken one is audio, any other is music. Without a
 * telling genre, an album found in the music catalogue (its cover was, research R14) is music.
 * With nothing to go by it's audio, which is true of both.
 */
internal object AudioGenres {
    private val SEPARATORS = Regex("[/;,|]")

    /** Genres of spoken audio, compared by their letters only ("Audio Book", "Qur'an"). */
    private val SPOKEN =
        setOf(
            "speech",
            "spoken",
            "spokenword",
            "spokenaudio",
            "audiobook",
            "audiobooks",
            "audiotheatre",
            "audiodrama",
            "radiodrama",
            "booksspoken",
            "podcast",
            "podcasts",
            "lecture",
            "lectures",
            "sermon",
            "sermons",
            "interview",
            "news",
            "talk",
            "education",
            "educational",
            "languagecourse",
            "quran",
            "koran",
            "alquran",
            "holyquran",
            "quranrecitation",
            "recitation",
            "tilawah",
            "tilawat",
            "قرآن",
            "القرآن",
            "قرآنكريم",
            "القرآنالكريم",
        )

    /** Genres that say nothing. */
    private val UNTELLING = setOf("", "other", "unknown", "misc", "miscellaneous", "none", "genre", "audio")

    private fun letters(text: String): String = text.filter { it.isLetter() }.lowercase()

    fun isMusic(
        genre: String?,
        inMusicCatalogue: Boolean,
    ): Boolean {
        val parts = genre.orEmpty().split(SEPARATORS)
        val genres = parts.map(::letters)
        return when {
            // A genre as a whole ("Audio Book"), or a word in it ("News & Talk", "Quran Kareem").
            (genres + parts.flatMap { it.split(' ') }.map(::letters)).any { it in SPOKEN } -> false
            genres.any { it !in UNTELLING } -> true
            else -> inMusicCatalogue
        }
    }
}
