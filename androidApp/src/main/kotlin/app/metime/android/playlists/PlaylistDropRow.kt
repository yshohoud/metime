package app.metime.android.playlists

/** An entry row on screen: its place in the playlist, and where it is drawn (pixels down the list). */
internal data class PlaylistDropRow(
    val index: Int,
    val top: Int,
    val height: Int,
)

/**
 * Where an entry dragged [dragOffset] pixels lands: the row under its centre, so rows of any height
 * (a 2-line title, the largest text size) count as they are drawn. Past the rows on screen, the
 * nearest one; an entry that's no longer on screen stays at [from].
 */
internal fun playlistDropIndex(
    rows: List<PlaylistDropRow>,
    from: Int,
    dragOffset: Float,
): Int {
    val dragged = rows.firstOrNull { it.index == from } ?: return from
    val centre = dragged.top + dragged.height / 2f + dragOffset
    val onScreen = rows.sortedBy { it.top }
    return onScreen.firstOrNull { centre >= it.top && centre < it.top + it.height }?.index
        ?: if (centre < onScreen.first().top) onScreen.first().index else onScreen.last().index
}
