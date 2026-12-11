package app.metime.android.playlists

import org.junit.Assert.assertEquals
import org.junit.Test

/** Review 2026-12-10: a dragged entry lands on the row under its centre, whatever the rows' heights. */
class PlaylistDropTest {
    // Rows of different heights: a 2-line title (140) and 1-line titles (100), from y = 0.
    private val rows =
        listOf(
            PlaylistDropRow(index = 0, top = 0, height = 140),
            PlaylistDropRow(index = 1, top = 140, height = 140),
            PlaylistDropRow(index = 2, top = 280, height = 140),
            PlaylistDropRow(index = 3, top = 420, height = 100),
        )

    @Test
    fun anEntryLandsOnTheRowUnderItsCentre() {
        // Row 0's centre (70) moved 280 down is 350, inside row 2.
        assertEquals(2, playlistDropIndex(rows, from = 0, dragOffset = 280f))
        assertEquals(0, playlistDropIndex(rows, from = 2, dragOffset = -280f))
        assertEquals(3, playlistDropIndex(rows, from = 1, dragOffset = 310f))
    }

    @Test
    fun aSmallMoveKeepsItsPlace() {
        assertEquals(1, playlistDropIndex(rows, from = 1, dragOffset = 60f))
    }

    @Test
    fun pastTheVisibleRowsItGoesToTheNearestEnd() {
        assertEquals(3, playlistDropIndex(rows, from = 0, dragOffset = 2000f))
        assertEquals(0, playlistDropIndex(rows, from = 3, dragOffset = -2000f))
    }

    @Test
    fun anEntryNoLongerOnScreenStaysPut() {
        assertEquals(7, playlistDropIndex(rows, from = 7, dragOffset = 300f))
    }
}
