package app.metime.core.playlists

import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/** T004: storage rules for playlists and their entries (data-model.md). */
class PlaylistsRepositoryTest {
    private val support = PlaylistTestSupport()

    @AfterTest
    fun tearDown() = support.close()

    /** The stored places of the playlist's entries, as the app pages through them (keyset on the place). */
    private suspend fun positions(playlistId: String): List<Long> =
        support.core.playlists
            .entries(playlistId)
            .entries
            .map { it.position }

    private fun PlaylistsRepository.visible(playlistId: String): List<String> = queue(playlistId).map { it.id }

    /** data-model.md playlist_entry.position: dense 0..n−1 after insert, move and delete. */
    @Test
    fun positionsStayDenseThroughEveryChange() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Commute")
            val items = (1..6).map { support.item(it) }
            items.forEach { assertIs<PlaylistsRepository.Added>(repo.add(list, PlaylistTarget.Item(it))) }
            assertEquals((0L..5L).toList(), positions(list))
            val entries = repo.visible(list)

            assertTrue(repo.move(list, entries[0], toIndex = 3)) // down
            assertTrue(repo.move(list, entries[5], toIndex = 0)) // to top
            assertTrue(repo.move(list, entries[1], toIndex = 5)) // to bottom
            assertTrue(repo.move(list, entries[4], toIndex = 2)) // up
            assertEquals((0L..5L).toList(), positions(list))
            assertEquals(
                listOf(entries[5], entries[2], entries[4], entries[3], entries[0], entries[1]),
                repo.visible(list),
            )

            assertNotNull(repo.remove(list, entries[2]))
            assertEquals((0L..4L).toList(), positions(list))
            assertEquals(listOf(entries[5], entries[4], entries[3], entries[0], entries[1]), repo.visible(list))
        }

    /** data-model.md playlist_entry.item_id, playlist_entry.episode_id: one target, at most once each. */
    @Test
    fun anItemOrEpisodeIsInAPlaylistAtMostOnce() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Mixed")
            val item = support.item(1)
            val (_, episodes) = support.show(1, episodes = 1)
            assertIs<PlaylistsRepository.Added>(repo.add(list, PlaylistTarget.Item(item)))
            assertIs<PlaylistsRepository.AlreadyThere>(repo.add(list, PlaylistTarget.Item(item)))
            assertIs<PlaylistsRepository.Added>(repo.add(list, PlaylistTarget.Episode(episodes[0])))
            assertIs<PlaylistsRepository.AlreadyThere>(repo.add(list, PlaylistTarget.Episode(episodes[0])))
            assertEquals(2, repo.visible(list).size)
            // Kept direct: a schema check. The app can't make an entry with two targets; the table must
            // refuse one whatever writes it.
            val bothTargets =
                runCatching {
                    support.core.connection.driver.execute(
                        null,
                        "INSERT INTO playlist_entry VALUES ('00000000-0000-4000-8000-000000000001', '$list', " +
                            "'$item', " +
                            "'${episodes[0]}', 9, 0)",
                        0,
                    )
                }
            assertTrue(bothTargets.isFailure, "an entry can't hold both an item and an episode")
        }

    @Test
    fun showsAndGoneTargetsAreNotAddable() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Shows")
            val (show, _) = support.show(1, episodes = 1)
            assertIs<PlaylistsRepository.NotAddable>(repo.add(list, PlaylistTarget.Item(show)))
            assertIs<PlaylistsRepository.NotAddable>(
                repo.add(list, PlaylistTarget.Item("00000000-0000-4000-8000-00000000dead")),
            )
            assertIs<PlaylistsRepository.PlaylistGone>(
                repo.add("00000000-0000-4000-8000-00000000beef", PlaylistTarget.Item(support.item(2))),
            )
        }

    /** data-model.md "Visibility": deleting an item or show hides its entries; undo restores them in place. */
    @Test
    fun deletedItemsAndShowsHideTheirEntriesInPlace() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Hide")
            val a = support.item(1)
            val b = support.item(2)
            val (show, episodes) = support.show(3, episodes = 1)
            listOf(PlaylistTarget.Item(a), PlaylistTarget.Episode(episodes[0]), PlaylistTarget.Item(b)).forEach {
                repo.add(list, it)
            }
            val all = repo.visible(list)

            support.core.items.delete(a)
            support.core.items.delete(show)
            assertEquals(listOf(all[2]), repo.visible(list))
            assertEquals(1, repo.summaries(list).single().entryCount)

            support.core.items.undoDelete(a)
            support.core.items.undoDelete(show)
            assertEquals(all, repo.visible(list))
        }

    /** Counts, total and picture use visible entries; the total is unknown if any length is. */
    @Test
    fun summariesCountVisibleEntries() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Totals")
            repo.add(list, PlaylistTarget.Item(support.item(1, durationSeconds = 100)))
            repo.add(list, PlaylistTarget.Item(support.item(2, durationSeconds = 200, finished = true)))
            var summary = repo.summaries(list).single()
            assertEquals(2, summary.entryCount)
            assertEquals(300L, summary.totalSeconds)
            assertEquals(false, summary.allFinished)
            repo.add(list, PlaylistTarget.Item(support.item(3, durationSeconds = null)))
            summary = repo.summaries(list).single()
            assertNull(summary.totalSeconds)
            assertEquals(3, summary.entryCount)
        }

    /** data-model.md playlist.updated_at: lists sort by last change; rename, add, remove and move count. */
    @Test
    fun changesMoveAPlaylistToTheTop() =
        runTest {
            support.start()
            val repo = support.repository()
            val first = repo.create("First")
            support.platform.clock.advance(1.minutes)
            val second = repo.create("Second")
            assertEquals(listOf(second, first), repo.summaries(null).map { it.id })
            support.platform.clock.advance(1.minutes)
            repo.add(first, PlaylistTarget.Item(support.item(1)))
            assertEquals(listOf(first, second), repo.summaries(null).map { it.id })
            support.platform.clock.advance(1.minutes)
            assertTrue(repo.rename(second, "Second!"))
            assertEquals(listOf(second, first), repo.summaries(null).map { it.id })
        }

    /** data-model.md playlist.deleted_at: hidden while deleted, purged with its entries a day later. */
    @Test
    fun deletedPlaylistsArePurgedAfterADay() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Gone")
            repo.add(list, PlaylistTarget.Item(support.item(1)))
            assertTrue(repo.softDelete(list))
            assertEquals(emptyList(), repo.summaries(null))
            assertEquals(0, repo.purge())
            assertEquals(PlaylistsRepository.UndoOutcome.RESTORED, repo.undelete(list))
            assertEquals(1, repo.summaries(null).size)
            assertTrue(repo.softDelete(list))
            support.platform.clock.advance(25.hours)
            assertEquals(1, repo.purge())
            assertEquals(PlaylistsRepository.UndoOutcome.GONE, repo.undelete(list), "purged: nothing to bring back")
            assertEquals(emptyList(), repo.queue(list))
            assertEquals(emptyList(), positions(list))
        }

    @Test
    fun undoingARemovalRestoresTheSamePlace() =
        runTest {
            support.start()
            val repo = support.repository()
            val list = repo.create("Undo")
            (1..4).forEach { repo.add(list, PlaylistTarget.Item(support.item(it))) }
            val before = repo.visible(list)
            val token = assertNotNull(repo.remove(list, before[1]))
            assertEquals(PlaylistsRepository.UndoOutcome.RESTORED, repo.undoRemove(token))
            assertEquals(before, repo.visible(list))
            assertEquals((0L..3L).toList(), positions(list))
        }
}
