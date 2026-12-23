package app.metime.core.music

/** Comparing artists' names as tags and Wikidata write them (research R15), by their words. */
internal object ArtistNames {
    /** What a word spelled one letter differently counts for ("Johnson", "Jonson"). */
    private const val ARTIST_NAME_NEAR_WORD = 0.9

    /** Words shorter than this must be spelled the same. */
    private const val ARTIST_NAME_NEAR_LENGTH = 5

    /** Words a tag adds to an artist's name without making it someone else's. */
    private val ADDED_WORDS =
        setOf("the", "band", "group", "orchestra", "ensemble", "trio", "quartet", "quintet", "choir") +
            setOf("dr", "mr", "mrs", "ms", "sir", "lady", "dame", "sheikh", "shaykh", "ustad", "ustadh", "official")

    /** "The Fixtures" and "Fixtures" are the same name. */
    fun words(name: String): Set<String> {
        val words = MusicCoverSearch.words(name).map { it.lowercase() }
        return (if (words.size > 1 && words.first() == "the") words.drop(1) else words).toSet()
    }

    /**
     * Shared words over all words. A word one letter off counts nearly as much (names written in
     * Latin letters vary), but only beside a word that is the same.
     */
    fun similarity(
        a: Set<String>,
        b: Set<String>,
    ): Double {
        val same = (a intersect b).size
        if (same == 0) return 0.0
        val near = near(a - b, b - a, letters = 1)
        return (same + near * ARTIST_NAME_NEAR_WORD) / (a.size + b.size - same - near)
    }

    /**
     * Whether the tagged name [tag] may be another way to write [name], more loosely than
     * [similarity]: every word of the shorter one is in the other (long words up to two letters
     * apart), and a longer tag adds only words like "Orchestra" or "Dr". One word alone ("John",
     * or "Fixtures" in "Ann Fixtures") says too little to be found inside a longer name.
     */
    fun mayBe(
        tag: Set<String>,
        name: Set<String>,
    ): Boolean {
        if (tag.isEmpty() || name.isEmpty()) return false
        val ownWords = (tag - ADDED_WORDS).ifEmpty { tag }
        val shorter = minOf(ownWords.size, name.size)
        val letters = if (shorter == 1) 1 else 2
        val shared = (ownWords intersect name).size + near(ownWords - name, name - ownWords, letters)
        return when {
            shared < shorter || ownWords.size > name.size -> false
            shorter == 1 -> name.size == 1
            else -> true
        }
    }

    /** How many words of [a] have their own word in [b] at most [letters] letters apart. */
    private fun near(
        a: Set<String>,
        b: Set<String>,
        letters: Int,
    ): Int {
        val left = b.filter { it.length >= ARTIST_NAME_NEAR_LENGTH }.toMutableList()
        return a.filter { it.length >= ARTIST_NAME_NEAR_LENGTH }.count { word ->
            val other = left.firstOrNull { lettersApart(word, it) <= letters }
            other != null && left.remove(other)
        }
    }

    /** Letters changed, added or left out between two words (Levenshtein distance). */
    private fun lettersApart(
        a: String,
        b: String,
    ): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in a.indices) {
            val next = IntArray(b.length + 1)
            next[0] = i + 1
            for (j in b.indices) {
                val changed = row[j] + (if (a[i] == b[j]) 0 else 1)
                next[j + 1] = minOf(changed, row[j + 1] + 1, next[j] + 1)
            }
            row = next
        }
        return row.last()
    }
}
