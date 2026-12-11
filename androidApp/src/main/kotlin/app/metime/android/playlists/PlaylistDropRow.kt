package app.metime.android.playlists

/** An entry row on screen: its place in the order shown, and where it is drawn (pixels down the list). */
internal data class PlaylistDropRow(
    val index: Int,
    val top: Int,
    val height: Int,
) {
    val bottom get() = top + height
}

/**
 * The place a held entry (now at [from]) moves to: that of the row under its [centre], as rows are
 * drawn (a 2-line title, the largest text size). Only when the centre would still be inside the
 * entry's new place, so rows of different heights don't swap back and forth. Null when it stays.
 */
internal fun playlistHoverIndex(
    rows: List<PlaylistDropRow>,
    from: Int,
    centre: Float,
): Int? {
    val held = rows.firstOrNull { it.index == from } ?: return null
    // Past the first or last row on screen (a quick move in one event), that row.
    val over =
        rows.firstOrNull { centre >= it.top && centre < it.bottom }
            ?: rows.maxByOrNull { it.bottom }?.takeIf { centre >= it.bottom }
            ?: rows.minByOrNull { it.top }?.takeIf { centre < it.top }
            ?: return null
    val settles =
        when {
            over.index > from -> centre >= over.bottom - held.height
            over.index < from -> centre < over.top + held.height
            else -> false
        }
    return over.index.takeIf { settles }
}
