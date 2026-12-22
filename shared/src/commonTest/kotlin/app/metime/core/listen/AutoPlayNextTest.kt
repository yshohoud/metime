package app.metime.core.listen

import app.metime.core.feed.ChangeResult
import app.metime.core.settings.SettingKeys
import app.metime.core.settings.SettingsRegistry
import app.metime.core.shows.AddResult
import app.metime.core.shows.Episode
import app.metime.core.shows.MediaKind
import app.metime.core.shows.ShowsTestSupport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * "Play next automatically": an episode that ends on its own is followed by its show's next newer
 * episode not finished yet that MeTime can play. On by default; off, nothing follows.
 */
class AutoPlayNextTest {
    private val t = ShowsTestSupport()
    private lateinit var episodes: List<Episode>
    private lateinit var showId: String

    @AfterTest
    fun tearDown() = t.close()

    /** Slow Mornings, newest first: Episode 3, Episode 2, Episode 1, Bonus (a PDF, no date). */
    private suspend fun setUp(scope: kotlinx.coroutines.CoroutineScope) {
        t.start().runFetcher(scope)
        val url = "https://slow.example.com/feed.xml"
        t.serve(url, "cases/rss-podcast.xml")
        showId = assertIs<AddResult.Added>(t.core.shows.add(url)).itemId
        episodes =
            t.core.shows
                .episodes(showId)
                .episodes
    }

    private fun id(title: String) = episodes.single { it.title.startsWith(title) }.id

    /** "Mark as finished" on the show's episode list. */
    private suspend fun finish(title: String) =
        assertEquals(ChangeResult.Changed, t.core.shows.setEpisodeFinished(id(title), finished = true))

    @Test
    fun onByDefaultAndKeptWhenTurnedOff() =
        runTest {
            setUp(backgroundScope)
            assertTrue(t.core.settings.current.value.autoPlayNext, "on by default")
            assertEquals("""{"enabled":true}""", SettingsRegistry.default(SettingKeys.AUTO_PLAY_NEXT))
            t.core.settings.setAutoPlayNext(false)
            assertFalse(t.core.settings.current.value.autoPlayNext)
            t.core.shutdown()
            t.core.start()
            assertFalse(t.core.settings.current.value.autoPlayNext, "kept")
        }

    @Test
    fun theNextNewerEpisodeFollows() =
        runTest {
            setUp(backgroundScope)
            assertEquals(
                id("Episode 3"),
                t.core.listening
                    .nextAfter(id("Episode 2"))
                    ?.episodeId,
            )
            assertEquals(
                id("Episode 2"),
                t.core.listening
                    .nextAfter(id("Episode 1"))
                    ?.episodeId,
            )
        }

    @Test
    fun theNewestHasNothingAfterIt() =
        runTest {
            setUp(backgroundScope)
            assertNull(
                t.core.listening
                    .nextAfter(id("Episode 3"))
                    ?.episodeId,
            )
        }

    @Test
    fun finishedAndUnplayableEpisodesArePassedOver() =
        runTest {
            setUp(backgroundScope)
            finish("Episode 2")
            assertEquals(
                id("Episode 3"),
                t.core.listening
                    .nextAfter(id("Episode 1"))
                    ?.episodeId,
                "finished: passed over",
            )
            finish("Episode 3")
            assertNull(
                t.core.listening
                    .nextAfter(id("Episode 1"))
                    ?.episodeId,
            )
            // The undated bonus lists last, so the oldest dated episode follows it.
            assertEquals(
                id("Episode 1"),
                t.core.listening
                    .nextAfter(id("Bonus"))
                    ?.episodeId,
            )
        }

    @Test
    fun offNothingFollows() =
        runTest {
            setUp(backgroundScope)
            t.core.settings.setAutoPlayNext(false)
            assertNull(
                t.core.listening
                    .nextAfter(id("Episode 2"))
                    ?.episodeId,
            )
        }

    @Test
    fun aDeletedShowIsNotContinued() =
        runTest {
            setUp(backgroundScope)
            t.core.items.delete(showId)
            assertNull(t.core.listening.nextAfter(id("Episode 2")))
        }

    @Test
    fun theNextSaysWhetherItsAudioOrVideo() =
        runTest {
            setUp(backgroundScope)
            assertEquals(
                MediaKind.AUDIO,
                t.core.listening
                    .nextAfter(id("Episode 2"))
                    ?.kind,
            )
        }

    @Test
    fun anEpisodeNoLongerThereHasNothingAfterIt() =
        runTest {
            setUp(backgroundScope)
            assertNull(
                t.core.listening
                    .nextAfter("gone")
                    ?.episodeId,
            )
        }
}

/** The rule on its own: unplayable newer episodes are passed over too. */
class NextNewerRuleTest {
    private fun q(
        id: String,
        finished: Boolean = false,
        playable: Boolean = true,
    ) = ListeningRules.Queued(id, finished, playable)

    @Test
    fun passesOverFinishedAndUnplayable() {
        val order = listOf(q("newest"), q("pdf", playable = false), q("done", finished = true), q("ended"))
        assertEquals("newest", ListeningRules.nextNewer(order, "ended"))
        assertEquals("newest", ListeningRules.nextNewer(order, "pdf"))
        assertNull(ListeningRules.nextNewer(order, "newest"))
    }
}
