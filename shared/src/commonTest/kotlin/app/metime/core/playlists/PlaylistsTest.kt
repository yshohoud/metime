package app.metime.core.playlists

import app.metime.core.fakes.feedItems
import app.metime.core.library.model.ItemKind
import app.metime.core.shows.CheckOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes

/** T012, T048, T054: the Playlists API (contracts/playlists-api.md). Works with no network. */
class PlaylistsTest {
    private val support = PlaylistTestSupport()
    private val playlists get() = support.core.playlists

    @AfterTest
    fun tearDown() = support.close()

    private suspend fun create(name: String): String =
        assertIs<PlaylistCreateResult.Created>(playlists.create(name)).playlistId

    /** Saves [count] articles and adds each to [list], as the user would one by one. */
    private suspend fun fill(
        list: String,
        count: Int,
    ) = (1..count).forEach {
        val item = support.item(1_000 + it, kind = ItemKind.Article, source = "web", url = "https://example.com/a/$it")
        assertIs<PlaylistAddResult.Added>(playlists.add(list, PlaylistTarget.Item(item)))
    }

    private suspend fun entryIds(playlistId: String): List<String> = playlists.entries(playlistId).entries.map { it.id }

    @Test
    fun createChecksTheName() =
        runTest {
            support.start()
            assertEquals("Commute", assertIs<PlaylistCreateResult.Created>(playlists.create("  Commute ")).name)
            assertEquals(PlaylistCreateResult.NameTaken, playlists.create("COMMUTE"))
            assertEquals(PlaylistCreateResult.NameEmpty, playlists.create(" "))
            assertEquals(PlaylistCreateResult.NameTooLong, playlists.create("x".repeat(101)))
        }

    /** data-model.md playlist.name: a deleted playlist's name is free again. */
    @Test
    fun aDeletedPlaylistsNameIsFreeAgain() =
        runTest {
            support.start()
            val id = create("Weekend")
            assertEquals(PlaylistDeleteResult.Deleted, playlists.delete(id))
            assertIs<PlaylistCreateResult.Created>(playlists.create("weekend"))
        }

    @Test
    fun addPutsItemsAtTheEndOnce() =
        runTest {
            support.start()
            val list = create("Mix")
            val a = support.item(1)
            val b = support.item(2)
            assertEquals(PlaylistAddResult.Added("Mix"), playlists.add(list, PlaylistTarget.Item(a)))
            assertEquals(PlaylistAddResult.Added("Mix"), playlists.add(list, PlaylistTarget.Item(b)))
            assertEquals(PlaylistAddResult.AlreadyThere("Mix"), playlists.add(list, PlaylistTarget.Item(a)))
            val targets = playlists.entries(list).entries.map { (it.target as EntryTarget.Item).item.id }
            assertEquals(listOf(a, b), targets)
        }

    /** FR-014: episodes and posts from a show, never the show itself. */
    @Test
    fun episodesAreAddableShowsAreNot() =
        runTest {
            support.start()
            val list = create("Shows")
            val (show, episodes) = support.show(1, episodes = 2)
            assertEquals(PlaylistAddResult.NotAddable, playlists.add(list, PlaylistTarget.Item(show)))
            assertEquals(PlaylistCreateResult.NotAddable, playlists.createAndAdd("Other", PlaylistTarget.Item(show)))
            assertEquals(PlaylistAddResult.Added("Shows"), playlists.add(list, PlaylistTarget.Episode(episodes[1])))
            val entry =
                playlists
                    .entries(list)
                    .entries
                    .single()
                    .target
            assertEquals("Show 1", assertIs<EntryTarget.Episode>(entry).showTitle)
        }

    @Test
    fun createAndAddMakesAPlaylistHoldingTheTarget() =
        runTest {
            support.start()
            val item = support.item(1)
            val created =
                assertIs<PlaylistCreateResult.Created>(playlists.createAndAdd("Saved", PlaylistTarget.Item(item)))
            assertEquals(1, playlists.entries(created.playlistId).entries.size)
            assertEquals(PlaylistCreateResult.NameTaken, playlists.createAndAdd("saved", PlaylistTarget.Item(item)))
        }

    /** FR-013. */
    @Test
    fun aPlaylistHoldsAtMostFiveThousandEntries() =
        runTest {
            support.start()
            val list = create("Big")
            fill(list, PlaylistRules.PLAYLIST_ENTRY_LIMIT)
            val (_, episodes) = support.show(1, episodes = 1)
            assertEquals(
                PlaylistAddResult.Full(PlaylistRules.PLAYLIST_ENTRY_LIMIT),
                playlists.add(list, PlaylistTarget.Episode(episodes.last())),
            )
        }

    /** FR-010: most recently changed first, marking playlists that hold the target. */
    @Test
    fun choicesMarkPlaylistsHoldingTheTarget() =
        runTest {
            support.start()
            val item = support.item(1)
            val older = create("Older")
            support.platform.clock.advance(1.minutes)
            val newer = create("Newer")
            playlists.add(older, PlaylistTarget.Item(item))
            support.platform.clock.advance(1.minutes)
            playlists.add(newer, PlaylistTarget.Item(support.item(2)))
            assertEquals(
                listOf(PlaylistChoice(newer, "Newer", false), PlaylistChoice(older, "Older", true)),
                playlists.choices(PlaylistTarget.Item(item)),
            )
        }

    @Test
    fun listEmitsChanges() =
        runTest {
            support.start()
            create("One")
            assertEquals(listOf("One"), playlists.list().first().map { it.name })
            support.platform.clock.advance(1.minutes)
            create("Two")
            assertEquals(listOf("Two", "One"), playlists.list().first().map { it.name })
        }

    /** Core review (low, T062): a move counts visible entries only; a hidden one keeps its place. */
    @Test
    fun aMoveSkipsHiddenEntries() =
        runTest {
            support.start()
            val list = create("Hidden")
            val items = (1..4).map { support.item(it) }
            items.forEach { playlists.add(list, PlaylistTarget.Item(it)) }
            val ids = entryIds(list)
            val (a, b, c) = ids
            val d = ids[3]
            support.core.items.delete(items[1])
            assertEquals(listOf(a, c, d), entryIds(list))
            assertEquals(PlaylistMoveResult.Moved, playlists.move(list, a, toIndex = 1))
            assertEquals(listOf(c, a, d), entryIds(list))
            support.core.items.undoDelete(items[1])
            assertEquals(4, entryIds(list).size, "the hidden entry comes back")
            assertEquals(listOf(c, a, d), entryIds(list).filter { it != b })
        }

    /** T048: moves and removals; removing never touches the Library item (SC-006). */
    @Test
    fun moveRemoveAndUndo() =
        runTest {
            support.start()
            val list = create("Order")
            val items = (1..3).map { support.item(it) }
            items.forEach { playlists.add(list, PlaylistTarget.Item(it)) }
            val (e1, e2, e3) = entryIds(list)
            assertEquals(PlaylistMoveResult.Moved, playlists.move(list, e1, toIndex = 2))
            assertEquals(listOf(e2, e3, e1), entryIds(list))

            val removed = assertIs<PlaylistRemoveResult.Removed>(playlists.remove(list, e3)).token
            assertEquals(listOf(e2, e1), entryIds(list))
            assertEquals(
                items.toSet(),
                support.core
                    .feedItems()
                    .map { it.id }
                    .toSet(),
                "the Library keeps all three",
            )
            assertEquals(PlaylistUndoResult.Restored, playlists.undoRemove(removed))
            assertEquals(listOf(e2, e3, e1), entryIds(list))

            assertEquals(PlaylistMoveResult.NotFound, playlists.move(list, "00000000-0000-4000-8000-00000000dead", 0))
        }

    @Test
    fun undoingARemovalAfterThePlaylistWasDeletedFindsNothing() =
        runTest {
            support.start()
            val list = create("Gone")
            playlists.add(list, PlaylistTarget.Item(support.item(1)))
            val token = assertIs<PlaylistRemoveResult.Removed>(playlists.remove(list, entryIds(list).single())).token
            playlists.delete(list)
            assertEquals(PlaylistUndoResult.NotFound, playlists.undoRemove(token))
        }

    /** FR-032: a Library delete hides the entry; undo puts it back in place. */
    @Test
    fun libraryDeleteAndUndoKeepTheEntrysPlace() =
        runTest {
            support.start()
            val list = create("Keep")
            val items = (1..3).map { support.item(it) }
            items.forEach { playlists.add(list, PlaylistTarget.Item(it)) }
            val before = entryIds(list)
            support.core.items.delete(items[1])
            assertEquals(listOf(before[0], before[2]), entryIds(list))
            support.core.items.undoDelete(items[1])
            assertEquals(before, entryIds(list))
        }

    /** T054: rename and delete, never deleting items (SC-006). */
    @Test
    fun renameDeleteAndUndoDelete() =
        runTest {
            support.start()
            val list = create("Old name")
            val other = create("Other")
            val item = support.item(1)
            playlists.add(list, PlaylistTarget.Item(item))
            assertEquals(PlaylistRenameResult.NameTaken, playlists.rename(list, "other"))
            assertEquals(PlaylistRenameResult.Renamed, playlists.rename(list, "New name"))
            assertEquals("New name", playlists.get(list).first()?.name)
            assertEquals(PlaylistDeleteResult.Deleted, playlists.delete(list))
            assertEquals(null, playlists.get(list).first())
            assertEquals(listOf(item), support.core.feedItems().map { it.id }, "the Library keeps the item")
            assertEquals(PlaylistUndoResult.Restored, playlists.undoDelete(list))
            assertEquals(1, playlists.get(list).first()?.entryCount)
            assertEquals(PlaylistRenameResult.NotFound, playlists.rename("00000000-0000-4000-8000-00000000dead", "x"))
            assertEquals(
                listOf(list, other).toSet(),
                playlists
                    .list()
                    .first()
                    .map { it.id }
                    .toSet(),
            )
        }

    /** T013 (research R5): only a live playlist keeps an episode its feed dropped. */
    @Test
    fun anEpisodeCountsAsUsedOnlyWhileInALivePlaylist() =
        runTest {
            support.start()
            val (show, episodes) = support.show(1, episodes = 2)
            val list = create("Keep")
            playlists.add(list, PlaylistTarget.Episode(episodes[0]))

            suspend fun stored() = support.episodesOf(show).associate { it.id to it.inFeed }
            // Both leave the feed: only the one in a live playlist is kept, as a used episode is (FR-061).
            assertEquals(CheckOutcome.OK, support.refreshShow(1, show, episodes = listOf(3)).outcome)
            assertEquals(false, stored()[episodes[0]], "kept, marked as no longer in the feed")
            assertEquals(null, stored()[episodes[1]], "removed with the refresh")
            playlists.delete(list)
            assertEquals(CheckOutcome.OK, support.refreshShow(1, show, episodes = listOf(4)).outcome)
            assertEquals(null, stored()[episodes[0]], "a deleted playlist keeps nothing")
        }

    /** Research R2: how each entry plays. */
    @Test
    fun entriesSayHowTheyPlay() =
        runTest {
            support.start()
            val list = create("Kinds")
            val video = support.item(1)
            val article = support.item(2, kind = ItemKind.Article, source = "web", url = "https://example.com/post")
            val gone = support.item(3, kind = ItemKind.Article, source = "web", url = "https://example.com/gone")
            // Kept direct: no code in today's app marks an item unavailable; the value comes from
            // another version of the app (the column and its reading are there for it).
            support.core.connection.driver.execute(
                null,
                "UPDATE content_item SET availability = 'unavailable' WHERE id = '$gone'",
                0,
            )
            val (_, audio) = support.show(1, episodes = 1)
            val (_, posts) = support.show(2, episodes = 1, media = null)
            listOf(
                PlaylistTarget.Item(video),
                PlaylistTarget.Item(article),
                PlaylistTarget.Item(gone),
                PlaylistTarget.Episode(audio[0]),
                PlaylistTarget.Episode(posts[0]),
            ).forEach { playlists.add(list, it) }
            assertEquals(
                listOf(
                    PlaysAs.WATCH,
                    PlaysAs.OPEN_AND_WAIT,
                    PlaysAs.UNAVAILABLE,
                    PlaysAs.LISTEN,
                    PlaysAs.OPEN_AND_WAIT,
                ),
                playlists.entries(list).entries.map { it.playsAs },
            )
        }

    @Test
    fun entriesComeInPages() =
        runTest {
            support.start()
            val list = create("Pages")
            (1..5).forEach { playlists.add(list, PlaylistTarget.Item(support.item(it))) }
            val first = playlists.entries(list, limit = 2)
            val second = playlists.entries(list, after = first.nextAfter, limit = 2)
            val third = playlists.entries(list, after = second.nextAfter, limit = 2)
            assertEquals(listOf(2, 2, 1), listOf(first, second, third).map { it.entries.size })
            assertEquals(null, third.nextAfter)
            assertEquals(5, (first.entries + second.entries + third.entries).map { it.id }.toSet().size)
        }

    /** Review (invariant 4): a NUL in a name (pasted) is dropped, never a crash. */
    @Test
    fun aNulInANameIsDropped() =
        runTest {
            support.start()
            val created = assertIs<PlaylistCreateResult.Created>(playlists.create("\u0000Mix"))
            assertEquals("Mix", created.name)
            assertEquals(PlaylistRenameResult.Renamed, playlists.rename(created.playlistId, "Mix\u0000 2"))
            assertEquals("Mix 2", playlists.get(created.playlistId).first()?.name)
            assertEquals(PlaylistCreateResult.NameEmpty, playlists.create("\u0000"))
        }

    /** Review (FR-001): Undo can't bring back a name taken meanwhile. */
    @Test
    fun undoDeleteRefusesANameTakenMeanwhile() =
        runTest {
            support.start()
            val old = create("Weekend")
            playlists.delete(old)
            create("weekend")
            assertEquals(PlaylistUndoResult.NameTaken, playlists.undoDelete(old))
            assertEquals(null, playlists.get(old).first())
        }

    /** Review (FR-013): Undo of a removal never takes a playlist past its limit. */
    @Test
    fun undoRemoveKeepsTheLimit() =
        runTest {
            support.start()
            val list = create("Full")
            fill(list, PlaylistRules.PLAYLIST_ENTRY_LIMIT - 1)
            val (_, episodes) = support.show(1, episodes = 1)
            val item = support.item(1)
            playlists.add(list, PlaylistTarget.Item(item))
            val secondToLast = (PlaylistRules.PLAYLIST_ENTRY_LIMIT - 2).toLong()
            val last = playlists.entries(list, after = secondToLast).entries.single()
            val removed = assertIs<PlaylistRemoveResult.Removed>(playlists.remove(list, last.id))
            assertIs<PlaylistAddResult.Added>(playlists.add(list, PlaylistTarget.Episode(episodes.last())))
            assertEquals(PlaylistUndoResult.Full, playlists.undoRemove(removed.token))
        }
}
