package app.metime.core.music

import app.metime.core.feed.Progress
import app.metime.core.library.model.ItemState
import app.metime.core.music.MusicTestSupport.Companion.tags
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Feature 007 review fixes (FR-005, FR-030–FR-033, FR-040–FR-044, US3): what a scan or listening must never lose. */
class MusicSafetyTest {
    private val support = MusicTestSupport()

    @AfterTest
    fun tearDown() = support.close()

    private val quietHours =
        mapOf(
            "Q/1.mp3" to tags("First Light", track = "1/2"),
            "Q/2.mp3" to tags("Second Wind", track = "2/2"),
        )

    @Test
    fun anAlbumListenedToIsKeptAsDeletedNotRemovedWhenItsFilesGo() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.music.played(
                support
                    .detail(album)
                    .tracks
                    .first()
                    .id,
                30,
                ended = false,
            )
            support.scan(folder, emptyMap())
            assertFalse(support.inLibrary(album.id), "gone from the Library while its files are")
            assertNull(support.music.album(album.id))
            support.scan(folder, quietHours)
            val back = support.album("Quiet Hours")
            assertEquals(album.id, back.id, "an album with listening history is never removed outright")
            assertEquals(ItemState.InProgress, back.state, "it comes back with its history")
        }

    @Test
    fun aTrackPlayedToItsEndStaysInProgressNeverFinished() =
        runTest {
            support.start()
            support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.detail(album).tracks.forEach { support.music.played(it.id, 200, ended = true) }
            val card = support.album("Quiet Hours")
            assertEquals(ItemState.InProgress, card.state)
            assertNotEquals<Progress>(Progress.Finished, card.progress)
            val tracks = support.detail(album).tracks
            assertTrue(tracks.all { it.progressSeconds == 0L }, "each starts again from its start")
        }

    @Test
    fun afterTheLastTrackEndsTheAlbumStartsAgainFromItsFirst() =
        runTest {
            support.start()
            support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            val (first, last) = support.detail(album).tracks
            support.music.played(first.id, 0, ended = true)
            assertEquals(first.id, support.detail(album).resumeTrackId)
            support.music.played(last.id, 0, ended = true)
            assertNull(support.detail(album).resumeTrackId)
        }

    @Test
    fun theSameFileReachedThroughTwoFoldersIsAddedOnce() =
        runTest {
            support.start()
            support.addAndScan(quietHours, ref = "content://tree/music")
            val inner = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/music-q", "Q")).folderId
            support.scan(inner, quietHours)
            val album = support.album("Quiet Hours")
            assertEquals(2, support.detail(album).tracks.size)
            assertEquals(2, assertNotNull(album.album).trackCount)
        }

    @Test
    fun aFailedReadKeepsWhatWasReadBeforeAndIsTriedAgain() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val changed = quietHours + ("Q/1.mp3" to null)
            support.scan(folder, changed, sizes = mapOf("Q/1.mp3" to 200L))
            assertEquals(listOf("First Light", "Second Wind"), support.detail("Quiet Hours").tracks.map { it.title })
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            val listed = ListedFile("ref:Q/1.mp3", "Q/1.mp3", 200L, 1L)
            assertEquals(listOf("ref:Q/1.mp3"), support.music.listing(ticket, listOf(listed)))
            support.music.finishScan(ticket, complete = false)
        }

    @Test
    fun aNewFileThatCantBeReadIsTriedAgainOnTheNextScan() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours + ("Q/3.mp3" to null))
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            val listed = ListedFile("ref:Q/3.mp3", "Q/3.mp3", 100L, 1L)
            assertEquals(listOf("ref:Q/3.mp3"), support.music.listing(ticket, listOf(listed)))
            support.music.finishScan(ticket, complete = false)
        }

    @Test
    fun aFileMovedToAnotherSubfolderIsUpdatedNotAddedTwice() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            val first = support.detail(album).tracks.single { it.fileRef == "ref:Q/1.mp3" }
            support.music.played(first.id, 30, ended = false)
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            val moved = ListedFile("ref:Q/1.mp3", "Elsewhere/1.mp3", 100L, 2L)
            val kept = ListedFile("ref:Q/2.mp3", "Q/2.mp3", 100L, 1L)
            val wanted = support.music.listing(ticket, listOf(moved, kept))
            assertEquals(listOf("ref:Q/1.mp3"), wanted)
            support.music.tags(ticket, listOf(ReadFile("ref:Q/1.mp3", quietHours.getValue("Q/1.mp3"))))
            support.music.finishScan(ticket, complete = true)
            val tracks = support.detail(album).tracks
            assertEquals(2, tracks.size)
            val after = tracks.single { it.fileRef == "ref:Q/1.mp3" }
            assertEquals(first.id, after.id, "the same track, updated")
            assertEquals(30L, after.progressSeconds, "with its place kept")
        }

    @Test
    fun anUnplayableFileWithoutTagsIsCountedOnTheAlbumInItsFolder() =
        runTest {
            support.start()
            support.addAndScan(quietHours + ("Q/old.wma" to null), unplayable = setOf("Q/old.wma"))
            val album = support.album("Quiet Hours")
            assertEquals(1, support.detail(album).skippedUnplayable)
            assertEquals(2, assertNotNull(album.album).trackCount)
        }

    @Test
    fun anAlbumEmptiedByARetagComesBackWhenItsTagsDo() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.music.played(
                support
                    .detail(album)
                    .tracks
                    .first()
                    .id,
                30,
                ended = false,
            )
            val retagged = quietHours.mapValues { (_, t) -> t.copy(album = "Renamed") }
            support.scan(folder, retagged, sizes = quietHours.keys.associateWith { 200L })
            assertFalse(support.inLibrary(album.id))
            assertNull(support.music.album(album.id))
            support.scan(folder, quietHours, sizes = quietHours.keys.associateWith { 300L })
            assertTrue(support.inLibrary(album.id), "MeTime put it away itself, so it comes back")
            assertEquals(2, support.detail(album).tracks.size)
        }

    @Test
    fun anAlbumTheUserDeletedIsNotAddedAgainByARescan() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.delete(album)
            support.scan(folder, quietHours, sizes = quietHours.keys.associateWith { 200L })
            assertTrue(support.libraryAlbums().isEmpty(), "deleted stays deleted, even when its files change")
            assertNull(support.music.album(album.id))
            support.scan(folder, quietHours)
            assertTrue(support.libraryAlbums().isEmpty())
        }

    @Test
    fun anAlbumDeletedFromTheLibraryComesBackWhenItsFolderIsPickedAgain() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            val second = support.detail(album).tracks[1]
            support.music.played(second.id, 42, ended = false)
            support.delete(album)
            support.scan(folder, quietHours)
            assertFalse(support.inLibrary(album.id), "a rescan doesn't bring it back")
            val again = assertIs<AddFolderResult.AlreadyAdded>(support.music.addFolder("content://tree/music", "Music"))
            assertEquals(folder, again.folderId)
            support.scan(folder, quietHours)
            val back = support.album("Quiet Hours")
            assertEquals(album.id, back.id, "picking the folder again brings it back")
            assertEquals(1, support.libraryAlbums().size)
            val detail = support.detail(back)
            assertEquals(second.id, detail.resumeTrackId, "with its progress")
            assertEquals(42L, detail.tracks[1].progressSeconds)
        }

    @Test
    fun anAlbumMeTimeRemovesItselfCanComeBack() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            support.scan(folder, emptyMap())
            assertTrue(support.libraryAlbums().isEmpty())
            support.scan(folder, quietHours)
            assertEquals(1, support.libraryAlbums().size)
        }

    @Test
    fun playNextFollowsTheSetting() =
        runTest {
            support.start()
            assertTrue(support.music.playsNext())
            support.core.settings.setAutoPlayNext(false)
            assertFalse(support.music.playsNext())
        }
}
