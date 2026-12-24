package app.metime.core.playlists

import app.metime.core.library.model.ItemKind
import app.metime.core.music.MusicTestSupport
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

/** T026: the play-through (research R6, contracts/playlists-api.md `PlaylistPlayback`). */
class PlaylistPlaybackTest {
    private val support = PlaylistTestSupport()
    private val playlists get() = support.core.playlists
    private val playback get() = support.core.playlistPlayback

    @AfterTest
    fun tearDown() = support.close()

    private lateinit var episode: String
    private lateinit var video: String
    private lateinit var article: String

    /** An audio episode, a YouTube video and an article, in that order. */
    private suspend fun mixed(): String {
        support.start()
        val list = assertIs<PlaylistCreateResult.Created>(playlists.create("Drive")).playlistId
        episode = support.show(1, episodes = 2).second[0]
        video = support.item(1)
        article = support.item(2, kind = ItemKind.Article, source = "web", url = "https://example.com/post")
        listOf(PlaylistTarget.Episode(episode), PlaylistTarget.Item(video), PlaylistTarget.Item(article)).forEach {
            playlists.add(list, it)
        }
        return list
    }

    private fun step() = playback.state.value?.step

    private fun events(): Long =
        support.core.connection.database.engagementEventQueries
            .count()
            .executeAsOne()

    @Test
    fun playsThroughListenWatchAndOpenThenEnds() =
        runTest {
            val list = mixed()
            assertEquals(PlaylistPlayResult.Started, playback.play(list))
            assertEquals(PlayStep.Listen(episode), step())
            assertEquals(0 to 3, playback.state.value!!.index to playback.state.value!!.count)
            playback.itemEnded(PlaylistTarget.Episode(episode))
            assertEquals(PlayStep.Watch(video), step())
            playback.itemEnded(PlaylistTarget.Item(video))
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Item(article)), step())
            // A page never ends by itself: it waits for Next.
            playback.itemEnded(PlaylistTarget.Item(article))
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Item(article)), step())
            playback.next()
            assertEquals(PlayStep.Ended, step())
        }

    /** "Play next automatically" off: an item that ends stops the playlist, which continues with the next. */
    @Test
    fun withAutoPlayOffAnEndStopsAtTheNext() =
        runTest {
            val list = mixed()
            support.core.settings.setAutoPlayNext(false)
            playback.play(list)
            playback.itemEnded(PlaylistTarget.Episode(episode))
            assertNull(playback.state.value, "stopped")
            playback.play(list)
            assertEquals(PlayStep.Watch(video), step(), "continues with the next")
        }

    @Test
    fun withAutoPlayOffAVideosEndStopsBeforeTheArticle() =
        runTest {
            val list = mixed()
            support.core.settings.setAutoPlayNext(false)
            playback.play(list)
            playback.next()
            playback.itemEnded(PlaylistTarget.Item(video))
            assertNull(playback.state.value, "stopped")
            playback.play(list)
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Item(article)), step())
        }

    /** Off, the last item's end stops without an end of its own; Play starts again from the first unfinished. */
    @Test
    fun withAutoPlayOffTheLastItemsEndStopsAndPlayStartsAgain() =
        runTest {
            support.start()
            val list = assertIs<PlaylistCreateResult.Created>(playlists.create("Two")).playlistId
            val (_, eps) = support.show(1, episodes = 2)
            eps.forEach { playlists.add(list, PlaylistTarget.Episode(it)) }
            support.core.settings.setAutoPlayNext(false)
            playback.play(
                list,
                fromEntryId =
                    playlists
                        .entries(list)
                        .entries
                        .last()
                        .id,
            )
            playback.itemEnded(PlaylistTarget.Episode(eps[1]))
            assertNull(playback.state.value, "stopped, no Ended step")
            playback.play(list)
            assertEquals(PlayStep.Listen(eps[0]), step())
        }

    @Test
    fun aLateEndReportForAnEarlierItemChangesNothing() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.next()
            playback.itemEnded(PlaylistTarget.Episode(episode))
            assertEquals(PlayStep.Watch(video), step())
        }

    /** FR-041: a hand-off to the source's app waits for Next. */
    @Test
    fun aHandOffWaitsForNext() =
        runTest {
            val list = mixed()
            playback.play(list, fromEntryId = playlists.entries(list).entries[1].id)
            playback.handedOff()
            assertEquals(true, playback.state.value?.handedOff)
            playback.next()
            assertEquals(false, playback.state.value?.handedOff)
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Item(article)), step())
        }

    /** R7: in the background, a video or page waits until MeTime is in front again. */
    @Test
    fun inTheBackgroundAVideoWaits() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.foreground(false)
            playback.itemEnded(PlaylistTarget.Episode(episode))
            val waiting = assertIs<PlayStep.WaitingInBackground>(step())
            assertEquals(PlaylistTarget.Item(video), waiting.target)
            playback.foreground(true)
            assertEquals(PlayStep.Watch(video), step())
        }

    @Test
    fun aFailedItemIsPassedOver() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.itemFailed(PlaylistTarget.Episode(episode))
            assertEquals(PlayStep.Watch(video), step())
        }

    /** FR-040, FR-048: stopping keeps the place; Play continues there. */
    @Test
    fun stopKeepsThePlace() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.next()
            playback.stop()
            assertNull(playback.state.value)
            assertEquals(true, playlists.get(list).first()?.hasResumePlace)
            playback.play(list)
            assertEquals(PlayStep.Watch(video), step())
        }

    /** FR-043. */
    @Test
    fun previousGoesBackEarlyAndRestartsLater() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.next()
            assertEquals(PlaylistBack.RESTART, playback.previous(positionSeconds = 30))
            assertEquals(PlayStep.Watch(video), step())
            assertEquals(PlaylistBack.WENT_BACK, playback.previous(positionSeconds = 2))
            assertEquals(PlayStep.Listen(episode), step())
        }

    /** FR-048: starting something else stops the playlist; its own starts don't. */
    @Test
    fun somethingElsePlayingStopsThePlaylist() =
        runTest {
            val list = mixed()
            val other = support.show(2, episodes = 1).second[0]
            playback.play(list)
            support.core.listening.play(episode) // the playlist's own
            assertEquals(PlayStep.Listen(episode), step())
            support.core.listening.play(other)
            assertNull(playback.state.value)
        }

    @Test
    fun openingAnotherItemStopsThePlaylist() =
        runTest {
            val list = mixed()
            val other = support.item(3)
            playback.play(list, fromEntryId = playlists.entries(list).entries[1].id)
            support.core.opener.open(video) // the playlist's own
            assertEquals(PlayStep.Watch(video), step())
            support.core.opener.open(other)
            assertNull(playback.state.value)
        }

    /** Story 5: deleting the playing playlist stops it. */
    @Test
    fun deletingThePlayingPlaylistStopsIt() =
        runTest {
            val list = mixed()
            playback.play(list)
            playlists.delete(list)
            assertNull(playback.state.value)
        }

    /** FR-044: the play-through itself records nothing; items record as when opened from the Library. */
    @Test
    fun thePlayThroughWritesNoHistoryOfItsOwn() =
        runTest {
            val list = mixed()
            val before = events()
            playback.play(list)
            playback.next()
            playback.next()
            playback.next()
            assertEquals(before, events())
        }

    @Test
    fun emptyAndAllFinishedPlaylists() =
        runTest {
            support.start()
            val empty = assertIs<PlaylistCreateResult.Created>(playlists.create("Empty")).playlistId
            assertEquals(PlaylistPlayResult.Empty, playback.play(empty))
            val done = assertIs<PlaylistCreateResult.Created>(playlists.create("Done")).playlistId
            playlists.add(done, PlaylistTarget.Item(support.item(1, state = "finished")))
            assertEquals(PlaylistPlayResult.AllFinished, playback.play(done))
            assertEquals(PlaylistPlayResult.Started, playback.play(done, fromBeginning = true))
            assertEquals(true, playback.state.value?.fromBeginning)
        }

    /** Removing the playing entry: Next goes on to the one after it (FR-049). */
    @Test
    fun removingThePlayingEntryMovesOnToTheNext() =
        runTest {
            val list = mixed()
            playback.play(list)
            playlists.remove(list, playlists.entries(list).entries[0].id)
            playback.next()
            assertEquals(PlayStep.Watch(video), step())
        }

    /** Review: a second end report (Next pressed as the episode ended) never skips the next entry. */
    @Test
    fun anEndReportAfterNextDoesNotSkip() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.next()
            playback.itemEnded(PlaylistTarget.Episode(episode))
            playback.itemFailed(PlaylistTarget.Episode(episode))
            assertEquals(PlayStep.Watch(video), step())
        }

    /** Review (FR-043, FR-049): Previous goes by the order as it is now, after a reorder. */
    @Test
    fun previousFollowsAReorderWhilePlaying() =
        runTest {
            val list = mixed()
            val entries = playlists.entries(list).entries
            playback.play(list, fromEntryId = entries[2].id)
            // The playing article moves to the top: nothing comes before it now.
            playlists.move(list, entries[2].id, 0)
            assertEquals(PlaylistBack.RESTART, playback.previous(2))
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Item(article)), step())
        }

    /** Review (FR-048): opening a show's post outside the playlist stops it, as a Library item does. */
    @Test
    fun openingAShowPostOutsideStopsThePlaylist() =
        runTest {
            val list = mixed()
            val post = support.show(2, episodes = 1, media = null).second[0]
            playback.play(list, fromEntryId = playlists.entries(list).entries[2].id)
            support.core.shows.openEpisode(post)
            assertNull(playback.state.value)
        }

    /** Review (FR-048): an album is outside every playlist; Play carries on from the same entry after it. */
    @Test
    fun startingAnAlbumStopsThePlaylistAtItsPlace() =
        runTest {
            val list = mixed()
            val music = MusicTestSupport(support.platform, support.core)
            music.addAndScan(MusicTestSupport.FIXTURE)
            playback.play(list)
            playback.next()
            support.core.music.starting(music.album("Quiet Hours").id)
            assertNull(playback.state.value)
            playback.play(list)
            assertEquals(PlayStep.Watch(video), step())
        }

    /** Android review (FR-040): starting the entry already current starts it again. */
    @Test
    fun startingTheCurrentEntryAgainIsANewStart() =
        runTest {
            val list = mixed()
            val article = playlists.entries(list).entries[2].id
            playback.play(list, fromEntryId = article)
            val first = playback.state.value!!.startId
            playback.play(list, fromEntryId = article)
            val again = playback.state.value!!
            kotlin.test.assertNotEquals(first, again.startId)
        }

    /** Core review (low): a blog's post with an audio file opens as a post, as from the show (Shows.openEpisode). */
    @Test
    fun aBlogPostWithAudioOpensAsAPost() =
        runTest {
            support.start()
            val list = assertIs<PlaylistCreateResult.Created>(playlists.create("Reading")).playlistId
            val (showId, posts) = support.show(5, episodes = 1)
            support.core.connection.driver
                .execute(null, "UPDATE feed_show SET show_type = 'blog' WHERE item_id = '$showId'", 0)
            playlists.add(list, PlaylistTarget.Episode(posts[0]))
            playback.play(list)
            assertEquals(PlayStep.OpenAndWait(PlaylistTarget.Episode(posts[0])), step())
        }

    /** Core review (low): a place on an entry since hidden isn't a place to continue from. */
    @Test
    fun aHiddenPlaceIsNoPlaceToContinue() =
        runTest {
            val list = mixed()
            playback.play(list)
            playback.next()
            playback.stop()
            support.core.items.delete(video)
            assertEquals(false, playlists.get(list).first()?.hasResumePlace)
        }

    /** Core review (low, Constitution X): names and titles stay out of what a log line could print. */
    @Test
    fun entriesAndPlaylistsPrintNoTitles() =
        runTest {
            val list = mixed()
            val printed =
                playlists.entries(list, null, 10).entries.joinToString() +
                    support.core.connection.database.playlistQueries
                        .selectPlaylist(list)
                        .executeAsOne()
                        .let {
                            app.metime.core.library.model.Playlist(
                                it.id,
                                it.name,
                                it.sort_index,
                                it.created_at,
                                it.updated_at,
                            )
                        }
            kotlin.test.assertFalse("Drive" in printed || "Episode 1" in printed || "Show 1" in printed, printed)
        }
}
