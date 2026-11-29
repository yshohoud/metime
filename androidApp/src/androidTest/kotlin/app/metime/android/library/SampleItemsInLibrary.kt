package app.metime.android.library

/**
 * Item ids and titles in the debug sample library (shared/src/commonTest/.../SampleLibrary.kt):
 * item n is the n-th newest. Mirrors its id scheme, so tests can find specific items.
 */
object SampleItemsInLibrary {
    fun id(n: Int): String {
        val hex = (n.toLong() * 7919 + 1).toString(16).padStart(12, '0').takeLast(12)
        return "00000000-0000-4000-9001-$hex"
    }

    /** Item 0: newest; video from YouTube, finished, has notes, no picture. */
    const val NEWEST = 0

    /** Item 3: a link from the web, in progress, no length. */
    const val IN_PROGRESS_LINK = 3

    /** Item 5: an unavailable video. */
    const val UNAVAILABLE = 5

    /** Item 6: a podcast episode, 70 % played. */
    const val PODCAST_IN_PROGRESS = 6

    const val NEWEST_TITLE = "How to brew pour-over coffee"
    const val UNAVAILABLE_TITLE = "The history of the humble pencil"
}
