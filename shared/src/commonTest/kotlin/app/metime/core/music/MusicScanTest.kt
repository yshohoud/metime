package app.metime.core.music

import app.metime.core.library.model.ItemKind
import app.metime.core.music.MusicTestSupport.Companion.FIXTURE
import app.metime.core.music.MusicTestSupport.Companion.tags
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Feature 007 T017, T020 (research R3, FR-001–FR-006): adding and scanning a folder. */
class MusicScanTest {
    private val support = MusicTestSupport()

    @AfterTest
    fun tearDown() = support.close()

    @Test
    fun aFolderIsAddedOnce() =
        runTest {
            support.start()
            val added = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/1", "Music"))
            val again = assertIs<AddFolderResult.AlreadyAdded>(support.music.addFolder("content://tree/1", "Music"))
            assertEquals(added.folderId, again.folderId)
        }

    @Test
    fun everyAlbumInTheFolderBecomesALibraryItemNamedByItsTags() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE, unplayable = setOf("Loose/old.wma"))
            val quiet = support.album("Quiet Hours")
            val item = support.item(quiet)
            assertEquals(ItemKind.Album.raw, item.kind)
            assertEquals("your_files", item.source)
            assertEquals("The Fixtures", quiet.artist)
            assertEquals("1987", quiet.release_date)
            assertEquals("Rock", quiet.genre)
            assertEquals(3L, quiet.track_count)
            assertEquals(600L, item.duration_seconds)
            assertEquals(
                listOf("First Light", "Second Wind", "Third Time"),
                support.tracks(quiet).filter { it.playable == 1L }.map { it.title },
            )
            // Discs in two folders are one album, in disc order.
            val sides = support.album("Two Sides")
            assertEquals("2005-01-25", sides.release_date)
            assertEquals(
                listOf("Side A Opener", "Side A Closer", "Side B Opener"),
                support.tracks(sides).map { it.title },
            )
            assertEquals(ArtistKind.Various.raw, support.album("Mixed Bag").artist_kind)
        }

    @Test
    fun filesWithoutTagsAreAnUnknownAlbumNotNamedAfterTheirFolderOrFile() =
        runTest {
            support.start()
            support.addAndScan(mapOf("Greatest Hits/Best Song.mp3" to TrackTags(durationMillis = 1_000)))
            val album = support.albums().single()
            assertEquals(1L, album.title_missing)
            assertNull(album.artist)
            assertEquals(ArtistKind.Unknown.raw, album.artist_kind)
            assertNull(support.tracks(album).single().title)
            val shown = support.item(album).title
            assertTrue("Greatest" !in shown && "Best" !in shown, "a placeholder, not a file or folder name")
        }

    @Test
    fun anUnplayableFileIsCountedOnItsAlbum() =
        runTest {
            support.start()
            support.addAndScan(FIXTURE, unplayable = setOf("Loose/old.wma"))
            val quiet = support.album("Quiet Hours")
            assertEquals(1L, quiet.skipped_unplayable)
            assertEquals(3L, quiet.track_count, "only playable tracks count")
        }

    @Test
    fun aFolderOfOnlyUnplayableFilesAddsNoAlbum() =
        runTest {
            support.start()
            val folder = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/2", null)).folderId
            val summary = support.scan(folder, mapOf("a.wma" to tags("A")), unplayable = setOf("a.wma"))
            assertTrue(support.albums().isEmpty())
            assertEquals(1, summary.skipped)
            assertEquals(0, summary.albumsAdded)
        }

    @Test
    fun onlyOneScanOfAFolderRunsAtATime() =
        runTest {
            support.start()
            val folder = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/3", null)).folderId
            val first = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            assertNull(support.music.beginScan(folder, ScanReason.OPENED))
            support.music.finishScan(first, complete = true)
            assertNotNull(support.music.beginScan(folder, ScanReason.OPENED))
        }

    @Test
    fun aRescanReadsOnlyNewAndChangedFiles() =
        runTest {
            support.start()
            val folder = support.addAndScan(FIXTURE)
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.OPENED))
            val listed =
                FIXTURE.keys.sorted().map {
                    ListedFile("ref:$it", it, size = if (it == "Mix/one.mp3") 999L else 100L, modifiedAt = 1L)
                } + ListedFile("ref:New/new.mp3", "New/new.mp3", 100L, 1L)
            assertEquals(setOf("ref:Mix/one.mp3", "ref:New/new.mp3"), support.music.listing(ticket, listed).toSet())
            support.music.finishScan(ticket, complete = false)
        }

    @Test
    fun albumsAppearBatchByBatch() =
        runTest {
            support.start()
            val folder = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/4", null)).folderId
            val ticket = assertNotNull(support.music.beginScan(folder, ScanReason.ADDED))
            val files = FIXTURE.keys.sorted().map { ListedFile("ref:$it", it, 100L, 1L) }
            support.music.listing(ticket, files)
            support.music.tags(ticket, listOf(ReadFile("ref:Disc 1/01.m4a", FIXTURE.getValue("Disc 1/01.m4a"))))
            assertEquals(1, support.albums().size, "an album shows before the scan ends")
            support.music.finishScan(ticket, complete = false)
        }

    @Test
    fun tracksInASubfolderReadInTwoBatchesEndUpInOneAlbum() =
        runTest {
            support.start()
            val folder = assertIs<AddFolderResult.Added>(support.music.addFolder("content://tree/5", null)).folderId
            support.scan(folder, FIXTURE.filterKeys { it.startsWith("Mix/") }, batch = 1)
            assertEquals(1, support.albums().size)
            assertEquals(ArtistKind.Various.raw, support.albums().single().artist_kind)
        }

    @Test
    fun aChangedFileIsReadAgainAndItsAlbumUpdatedInPlace() =
        runTest {
            support.start()
            val folder = support.addAndScan(FIXTURE)
            val before = support.album("Quiet Hours")
            val renamed =
                FIXTURE + ("Wrong Folder Name/a.mp3" to tags("Second Wind (Live)", track = "2/3", date = "1987"))
            support.scan(folder, renamed, sizes = mapOf("Wrong Folder Name/a.mp3" to 555L))
            val after = support.album("Quiet Hours")
            assertEquals(before.item_id, after.item_id)
            assertEquals(4, support.tracks(after).size, "three to play and the WMA counted as skipped")
            assertTrue("Second Wind (Live)" in support.tracks(after).map { it.title })
            assertEquals(4, support.albums().size)
        }

    @Test
    fun aRescanOfAnUnchangedFolderChangesNothing() =
        runTest {
            support.start()
            val folder = support.addAndScan(FIXTURE)
            val items = support.albums().map { support.item(it) }
            val summary = support.scan(folder, FIXTURE)
            assertEquals(0, summary.albumsAdded)
            assertEquals(0, summary.albumsChanged)
            assertEquals(items, support.albums().map { support.item(it) })
        }

    @Test
    fun aFileGoneFromACompleteListingLeavesItsAlbumAndAnEmptiedAlbumGoes() =
        runTest {
            support.start()
            val folder = support.addAndScan(FIXTURE)
            val summary = support.scan(folder, FIXTURE.filterKeys { !it.startsWith("Mix/") && it != "Disc 2/01.m4a" })
            assertEquals(3, summary.tracksRemoved)
            assertTrue(support.albums().none { support.item(it).title == "Mixed Bag" })
            assertEquals(2, support.tracks(support.album("Two Sides")).size)
        }
}
