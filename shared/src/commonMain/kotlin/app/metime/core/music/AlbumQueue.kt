package app.metime.core.music

/** Which of an album's playable tracks Next and Previous play (feature 007, FR-030). */
object AlbumQueue {
    /** Previous within this many seconds of a track's start goes back a track, as in playlists (006 FR-043). */
    const val ALBUM_RESTART_WITHIN_SECONDS = 5L

    /** The track after the one at [index]; null after the last. */
    fun next(
        index: Int,
        tracks: Int,
    ): Int? = (index + 1).takeIf { it < tracks }

    /** The track before the one at [index]; null when the same track starts again instead. */
    fun previous(
        index: Int,
        positionSeconds: Long,
    ): Int? = (index - 1).takeIf { it >= 0 && positionSeconds <= ALBUM_RESTART_WITHIN_SECONDS }
}
