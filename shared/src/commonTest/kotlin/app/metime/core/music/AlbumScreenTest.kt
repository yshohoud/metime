package app.metime.core.music

import app.metime.core.library.model.ItemState
import app.metime.core.music.MusicTestSupport.Companion.FIXTURE
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Feature 007 T021, T022 (FR-020–FR-022, FR-030): what an album's screen and card show. */
class AlbumScreenTest {
    private val support = MusicTestSupport()

    @AfterTest
    fun tearDown() = support.close()

    @Test
    fun anAlbumShowsItsTagsAndTracksInOrderWithWhereEachFileIs() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE, unplayable = setOf("Loose/old.wma"))
            val sides = assertNotNull(support.music.album(support.album("Two Sides").item_id))
            assertEquals("Two Sides", sides.title)
            assertEquals("Split Band", sides.artist)
            assertEquals(ReleaseDate(2005, 1, 25), sides.releaseDate)
            assertEquals(listOf("Side A Opener", "Side A Closer", "Side B Opener"), sides.tracks.map { it.title })
            assertEquals(listOf(1, 2, 1), sides.tracks.map { it.trackNumber })
            assertEquals(listOf(1, 1, 2), sides.tracks.map { it.discNumber })
            assertTrue(sides.tracks.all { it.folderRef == "content://tree/music" && it.fileRef.startsWith("ref:Disc") })
            assertEquals(FolderAccess.Ok, sides.folderAccess)
            val quiet = assertNotNull(support.music.album(support.album("Quiet Hours").item_id))
            assertEquals(1, quiet.skippedUnplayable)
            assertEquals("Rock", quiet.genre)
            assertTrue(quiet.tracks.single { it.title == "Not Playable" }.let { !it.playable })
        }

    @Test
    fun anUntaggedAlbumHasNoTitleForTheAppToWordAsUnknown() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE)
            val unknown = support.albums().single { it.title_missing == 1L }
            val album = assertNotNull(support.music.album(unknown.item_id))
            assertNull(album.title)
            assertNull(album.tracks.single().title)
        }

    @Test
    fun theLibraryCardSaysTrackCountArtistAndYear() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE, unplayable = setOf("Loose/old.wma"))
            val page = support.core.libraryFeed.firstPage()
            val card = page.items.single { it.title == "Quiet Hours" }
            val summary = assertNotNull(card.album)
            assertEquals(3, summary.trackCount)
            assertEquals("The Fixtures", summary.artist)
            assertEquals(1987, summary.year)
            assertTrue(page.items.none { it.title == "First Light" }, "tracks are never Library items")
            assertNull(
                page.items
                    .single { it.title == "Mixed Bag" }
                    .album
                    ?.artist,
            )
            assertEquals(
                ArtistKind.Various,
                page.items
                    .single { it.title == "Mixed Bag" }
                    .album
                    ?.artistKind,
            )
        }

    @Test
    fun listeningToEveryTrackNeverMarksTheAlbumFinished() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE)
            val itemId = support.album("Quiet Hours").item_id
            val tracks = assertNotNull(support.music.album(itemId)).tracks.filter { it.playable }
            tracks.forEach { support.music.played(it.id, atSeconds = 200, ended = true) }
            assertEquals(ItemState.InProgress.raw, support.item(support.album("Quiet Hours")).state)
            val after = assertNotNull(support.music.album(itemId))
            assertNull(after.resumeTrackId, "after the last track it starts again from the first")
            assertTrue(support.tracks(support.album("Quiet Hours")).none { it.state == "finished" })
        }

    @Test
    fun aTrackStoppedPartWayResumesThere() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE)
            val itemId = support.album("Quiet Hours").item_id
            val second = assertNotNull(support.music.album(itemId)).tracks[1]
            support.music.played(second.id, atSeconds = 42, ended = false)
            val after = assertNotNull(support.music.album(itemId))
            assertEquals(second.id, after.resumeTrackId)
            assertEquals(42L, after.tracks[1].progressSeconds)
        }
}
