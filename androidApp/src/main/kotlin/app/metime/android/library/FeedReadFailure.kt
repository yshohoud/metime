package app.metime.android.library

/**
 * Debug builds only: makes one Library read fail, so the error banner and screen can be tested
 * (feature 002 T037). Release builds never supply one.
 */
fun interface FeedReadFailure {
    /** Throws an IOException when this read should fail; [firstPage] says whether it's the first page. */
    fun check(firstPage: Boolean)
}
