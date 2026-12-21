package app.metime.core.music

import app.metime.core.music.MusicTestSupport.Companion.tags
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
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
            support.music.played(support.tracks(album).first().id, 30, ended = false)
            support.scan(folder, emptyMap())
            val item =
                support.core.connection.database.contentItemQueries
                    .selectById(
                        album.item_id,
                    ).executeAsOneOrNull()
            assertNotNull(item, "an album with listening history is never removed outright")
            assertNotNull(item.deleted_at)
        }

    @Test
    fun aTrackPlayedToItsEndStaysInProgressNeverFinished() =
        runTest {
            support.start()
            support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.tracks(album).forEach { support.music.played(it.id, 0, ended = true) }
            assertTrue(support.tracks(album).all { it.state == "in_progress" && it.progress_seconds == 0L })
        }

    @Test
    fun afterTheLastTrackEndsTheAlbumStartsAgainFromItsFirst() =
        runTest {
            support.start()
            support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            val (first, last) = support.tracks(album)
            support.music.played(first.id, 0, ended = true)
            assertEquals(first.id, assertNotNull(support.music.album(album.item_id)).resumeTrackId)
            support.music.played(last.id, 0, ended = true)
            assertNull(assertNotNull(support.music.album(album.item_id)).resumeTrackId)
        }

    @Test
    fun theSameFileReachedThroughTwoFoldersIsAddedOnce() =
        runTest {
            support.start()
            support.addAndScan(quietHours, ref = "content://tree/music")
            val inner = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/music-q", "Q")).folderId
            support.scan(inner, quietHours)
            val album = support.album("Quiet Hours")
            assertEquals(2, support.tracks(album).size)
            assertEquals(2L, album.track_count)
        }

    @Test
    fun aFailedReadKeepsWhatWasReadBeforeAndIsTriedAgain() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val changed = quietHours + ("Q/1.mp3" to null)
            support.scan(folder, changed, sizes = mapOf("Q/1.mp3" to 200L))
            val album = support.album("Quiet Hours")
            assertEquals(listOf("First Light", "Second Wind"), support.tracks(album).map { it.title })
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
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            val moved = ListedFile("ref:Q/1.mp3", "Elsewhere/1.mp3", 100L, 2L)
            val kept = ListedFile("ref:Q/2.mp3", "Q/2.mp3", 100L, 1L)
            val wanted = support.music.listing(ticket, listOf(moved, kept))
            assertEquals(listOf("ref:Q/1.mp3"), wanted)
            support.music.tags(ticket, listOf(ReadFile("ref:Q/1.mp3", quietHours.getValue("Q/1.mp3"))))
            support.music.finishScan(ticket, complete = true)
            val tracks = support.tracks(support.album("Quiet Hours"))
            assertEquals(2, tracks.size)
            assertEquals("Elsewhere", tracks.single { it.file_ref == "ref:Q/1.mp3" }.dir_ref)
        }

    @Test
    fun anUnplayableFileWithoutTagsIsCountedOnTheAlbumInItsFolder() =
        runTest {
            support.start()
            support.addAndScan(quietHours + ("Q/old.wma" to null), unplayable = setOf("Q/old.wma"))
            val album = support.album("Quiet Hours")
            assertEquals(1L, album.skipped_unplayable)
            assertEquals(2L, album.track_count)
        }

    @Test
    fun anAlbumEmptiedByARetagComesBackWhenItsTagsDo() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.music.played(support.tracks(album).first().id, 30, ended = false)
            val retagged = quietHours.mapValues { (_, t) -> t?.copy(album = "Renamed") }
            support.scan(folder, retagged, sizes = quietHours.keys.associateWith { 200L })
            assertNotNull(support.item(album).deleted_at)
            support.scan(folder, quietHours, sizes = quietHours.keys.associateWith { 300L })
            assertNull(support.item(album).deleted_at, "MeTime put it away itself, so it comes back")
            assertEquals(2, support.tracks(album).size)
        }

    @Test
    fun anAlbumTheUserRemovedIsNotAddedAgainByARescan() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            val album = support.album("Quiet Hours")
            support.core.connection.database.contentItemQueries
                .deleteById(album.item_id)
            support.scan(folder, quietHours, sizes = quietHours.keys.associateWith { 200L })
            assertTrue(support.albums().isEmpty(), "removed stays removed")
            assertIs<AddFolderResult.AlreadyAdded>(support.music.addFolder("content://tree/music", "Music"))
            support.scan(folder, quietHours, sizes = quietHours.keys.associateWith { 300L })
            assertEquals(1, support.albums().size, "picking the folder again brings it back")
        }

    @Test
    fun anAlbumMeTimeRemovesItselfCanComeBack() =
        runTest {
            support.start()
            val folder = support.addAndScan(quietHours)
            support.scan(folder, emptyMap())
            assertTrue(support.albums().isEmpty())
            support.scan(folder, quietHours)
            assertEquals(1, support.albums().size)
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
