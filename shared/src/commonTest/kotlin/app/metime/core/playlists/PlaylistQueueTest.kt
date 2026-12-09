package app.metime.core.playlists

import app.metime.core.playlists.PlaylistQueue.Entry
import app.metime.core.playlists.PlaylistQueue.Start
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** T025: which entry plays (research R3). Pure rules, no library. */
class PlaylistQueueTest {
    private fun entries(vararg finished: Boolean) = finished.mapIndexed { i, f -> Entry("e$i", i.toLong(), f) }

    private val none: (Entry) -> Boolean = { false }

    @Test
    fun neverPlayedStartsAtTheFirstUnfinished() {
        val list = entries(true, false, false)
        assertEquals(Start.At(1, fromBeginning = false), PlaylistQueue.start(list, null, false, null, none))
    }

    @Test
    fun continuesAtTheResumePlace() {
        val list = entries(false, false, false)
        assertEquals(Start.At(2, fromBeginning = false), PlaylistQueue.start(list, null, false, "e2" to false, none))
    }

    @Test
    fun aResumePlaceFinishedSinceMovesOnToTheNextUnfinished() {
        val list = entries(false, true, true, false)
        assertEquals(Start.At(3, fromBeginning = false), PlaylistQueue.start(list, null, false, "e1" to false, none))
    }

    @Test
    fun aRemovedResumeEntryMeansTheFirstUnfinished() {
        val list = entries(true, false)
        assertEquals(Start.At(1, fromBeginning = false), PlaylistQueue.start(list, null, false, "gone" to false, none))
    }

    @Test
    fun anInterruptedPlayFromTheBeginningContinuesIncludingFinished() {
        val list = entries(true, true, true)
        assertEquals(Start.At(1, fromBeginning = true), PlaylistQueue.start(list, null, false, "e1" to true, none))
        assertEquals(2, PlaylistQueue.next(list, afterPosition = 1, fromBeginning = true, isUnavailable = none))
    }

    @Test
    fun fromTheBeginningIncludesFinishedEntries() {
        val list = entries(true, true, false)
        assertEquals(Start.At(0, fromBeginning = true), PlaylistQueue.start(list, null, true, "e2" to false, none))
    }

    @Test
    fun tappingAnEntryPlaysItEvenIfFinished() {
        val list = entries(false, true, false)
        assertEquals(Start.At(1, fromBeginning = false), PlaylistQueue.start(list, "e1", false, null, none))
    }

    @Test
    fun emptyAllFinishedAndNothingPlayable() {
        assertEquals(Start.Empty, PlaylistQueue.start(emptyList(), null, false, null, none))
        assertEquals(Start.AllFinished, PlaylistQueue.start(entries(true, true), null, false, null, none))
        assertEquals(Start.NothingPlayable, PlaylistQueue.start(entries(false, false), null, false, null) { true })
    }

    @Test
    fun nextSkipsFinishedAndUnavailableEntries() {
        val list = entries(false, true, false, false)
        val unavailable: (Entry) -> Boolean = { it.id == "e2" }
        assertEquals(3, PlaylistQueue.next(list, afterPosition = 0, fromBeginning = false, isUnavailable = unavailable))
        assertNull(PlaylistQueue.next(list, afterPosition = 3, fromBeginning = false, isUnavailable = none))
    }

    @Test
    fun nextAfterTheCurrentEntryWasRemovedUsesItsOldPlace() {
        // e1 (position 1) was playing and was removed: positions were closed up.
        val list = listOf(Entry("e0", 0, false), Entry("e2", 1, false), Entry("e3", 2, false))
        assertEquals(
            1,
            PlaylistQueue.nextAfterRemoved(list, removedPosition = 1, fromBeginning = false, isUnavailable = none),
        )
    }

    @Test
    fun previousWithinFiveSecondsGoesBackLaterRestarts() {
        val list = entries(false, true, false)
        assertEquals(
            PlaylistQueue.Back.To(1),
            PlaylistQueue.previous(list, currentPosition = 2, positionSeconds = 4, isUnavailable = none),
        )
        assertEquals(
            PlaylistQueue.Back.Restart,
            PlaylistQueue.previous(list, currentPosition = 2, positionSeconds = 6, isUnavailable = none),
        )
        assertEquals(
            PlaylistQueue.Back.Restart,
            PlaylistQueue.previous(list, currentPosition = 0, positionSeconds = 1, isUnavailable = none),
        )
    }

    @Test
    fun reorderingChangesWhatComesNext() {
        // The playing entry e0 is now last; next continues after its new place.
        val list = listOf(Entry("e1", 0, false), Entry("e2", 1, false), Entry("e0", 2, false))
        assertNull(PlaylistQueue.next(list, afterPosition = 2, fromBeginning = false, isUnavailable = none))
    }
}
