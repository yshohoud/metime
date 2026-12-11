package app.metime.android.playlists

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A held entry takes the place of the row under its centre, whatever the rows' heights. */
class PlaylistDropTest {
    private val same =
        listOf(
            PlaylistDropRow(index = 0, top = 0, height = 140),
            PlaylistDropRow(index = 1, top = 140, height = 140),
            PlaylistDropRow(index = 2, top = 280, height = 140),
        )

    // A 1-line row (100) above a 2-line row (140).
    private val mixed =
        listOf(
            PlaylistDropRow(index = 0, top = 0, height = 100),
            PlaylistDropRow(index = 1, top = 100, height = 140),
            PlaylistDropRow(index = 2, top = 240, height = 100),
        )

    @Test
    fun theEntryTakesThePlaceOfTheRowUnderItsCentre() {
        assertEquals(1, playlistHoverIndex(same, from = 0, centre = 150f))
        assertEquals(0, playlistHoverIndex(same, from = 1, centre = 130f))
    }

    @Test
    fun overItsOwnPlaceOrNoRowNothingMoves() {
        assertNull(playlistHoverIndex(same, from = 1, centre = 200f))
    }

    @Test
    fun pastTheRowsOnScreenTheEntryTakesTheNearestEnd() {
        assertEquals(2, playlistHoverIndex(same, from = 1, centre = 900f))
        assertEquals(0, playlistHoverIndex(same, from = 1, centre = -20f))
        assertNull(playlistHoverIndex(same, from = 2, centre = 900f))
    }

    @Test
    fun rowsOfDifferentHeightsDontSwapBackAndForth() {
        // Moving the short row down: once moved it would cover 140–240, so it waits until then.
        assertNull(playlistHoverIndex(mixed, from = 0, centre = 101f))
        assertEquals(1, playlistHoverIndex(mixed, from = 0, centre = 140f))
        // Moving the short row up over the tall one: once moved it would cover 100–200.
        assertNull(playlistHoverIndex(mixed, from = 2, centre = 230f))
        assertEquals(1, playlistHoverIndex(mixed, from = 2, centre = 199f))
    }
}
