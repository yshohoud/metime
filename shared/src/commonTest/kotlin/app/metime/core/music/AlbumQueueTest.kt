package app.metime.core.music

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Next and Previous while an album plays (feature 007, FR-030). */
class AlbumQueueTest {
    @Test
    fun nextIsTheTrackAfterUntilTheLast() {
        assertEquals(1, AlbumQueue.next(index = 0, tracks = 3))
        assertEquals(2, AlbumQueue.next(index = 1, tracks = 3))
        assertNull(AlbumQueue.next(index = 2, tracks = 3))
        assertNull(AlbumQueue.next(index = 0, tracks = 1))
    }

    @Test
    fun previousGoesBackOnlyInATracksFirstSeconds() {
        assertEquals(1, AlbumQueue.previous(index = 2, positionSeconds = 0))
        assertEquals(1, AlbumQueue.previous(index = 2, positionSeconds = 5))
        assertNull(AlbumQueue.previous(index = 2, positionSeconds = 6), "the track starts again")
    }

    @Test
    fun previousOnTheFirstTrackStartsItAgain() {
        assertNull(AlbumQueue.previous(index = 0, positionSeconds = 0))
    }
}
