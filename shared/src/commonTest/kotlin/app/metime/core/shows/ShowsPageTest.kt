package app.metime.core.shows

import app.metime.core.library.model.ItemState
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T051 (research R10, FR-050): a post's page, and how each kind of episode opens. */
class ShowsPageTest {
    private val t = ShowsTestSupport()
    private val db get() = t.core.connection.database
    private val blog = "https://notes.example.org/atom.xml"
    private val podcast = "https://slow.example.com/feed.xml"

    @AfterTest
    fun tearDown() = t.close()

    private suspend fun added(
        address: String,
        resource: String,
    ): String {
        t.serve(address, resource)
        return assertIs<AddResult.Added>(t.core.shows.add(address)).itemId
    }

    private suspend fun episode(
        showId: String,
        title: String,
    ): Episode =
        t.core.shows
            .episodes(showId)
            .episodes
            .first { it.title == title }

    @Test
    fun aPostsPageIsSanitisedAndSaysWhetherItIsFull() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added(blog, "cases/atom-posts.xml")
            assertEquals(
                ShowType.BLOG,
                t.core.shows
                    .show(id)
                    ?.type,
            )

            val full = assertIsNotNull(t.core.shows.page(episode(id, "Second post").id))
            assertTrue(full.isFull)
            assertEquals("Second post", full.title)
            assertTrue("<em>world</em>" in full.html)
            assertTrue("Content-Security-Policy" in full.html)
            assertFalse("script" in full.html.lowercase() || "onclick" in full.html, "nothing can run")
            assertEquals("https://notes.example.org/posts/2", full.webUrl)

            val summary = assertIsNotNull(t.core.shows.page(episode(id, "First <post>").id))
            assertFalse(summary.isFull, "only a summary: the reader offers the web page")
            assertTrue("Only a summary here." in summary.html)
            assertEquals("https://notes.example.org/posts/1", summary.webUrl)

            assertNull(t.core.shows.page("no-such-episode"))
        }

    @Test
    fun aPostOpensInTheReaderAndCountsAsReading() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added(blog, "cases/atom-posts.xml")
            val post = episode(id, "Second post")
            val reader = assertIs<EpisodeOpenResult.Reader>(t.core.shows.openEpisode(post.id))
            assertTrue(reader.page.isFull)
            val session = reader.session

            session.shown(at = 1_000)
            session.hidden(at = 6_000)
            assertEquals(ItemState.Unplayed.raw, row(post.id).state, "5 s isn't reading yet")
            assertEquals(0L, row(post.id).is_new, "seen once shown")
            session.shown(at = 10_000)
            session.close(at = 16_000)
            assertEquals(ItemState.InProgress.raw, row(post.id).state, "11 s on screen in all (feature 004's rule)")

            val events = db.engagementEventQueries.listByItem(id).executeAsList()
            assertEquals(listOf("opened", "time_spent"), events.map { it.type }.sorted())
            assertTrue(events.all { it.episode_id == post.id })
            val time = events.single { it.type == "time_spent" }
            assertEquals(11L, time.duration_seconds)
            assertEquals(1L, time.is_estimated, "time on screen is an estimate")

            // Closed: nothing more is recorded.
            session.shown(at = 20_000)
            session.close(at = 60_000)
            assertEquals(
                2,
                db.engagementEventQueries
                    .listByItem(id)
                    .executeAsList()
                    .size,
            )
        }

    @Test
    fun aFinishedPostStaysFinished() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added(blog, "cases/atom-posts.xml")
            val post = episode(id, "Second post")
            t.core.shows.setEpisodeFinished(post.id, finished = true)
            val session = assertIs<EpisodeOpenResult.Reader>(t.core.shows.openEpisode(post.id)).session
            session.shown(at = 0)
            session.close(at = 30_000)
            assertEquals(ItemState.Finished.raw, row(post.id).state)
        }

    @Test
    fun episodesWithoutAFileOpenTheirPageOrTheirText() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val id = added(podcast, "cases/rss-podcast.xml")
            // A podcast episode with a file is played, not opened.
            assertEquals(
                EpisodeOpenResult.NotOpenable,
                t.core.shows.openEpisode(episode(id, "Episode 3: Coffee & quiet").id),
            )
            // No file, a web page (its guid): the in-app browser.
            assertEquals(
                EpisodeOpenResult.Browser("https://slow.example.com/bonus"),
                t.core.shows.openEpisode(episode(id, "Bonus: no date, no file").id),
            )
            // A file that can't play, no web page, but words: the reader.
            val pdf =
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first { it.title.startsWith("An item with neither") }
            assertIs<EpisodeOpenResult.Reader>(t.core.shows.openEpisode(pdf.id))
            assertEquals(EpisodeOpenResult.NotFound, t.core.shows.openEpisode("no-such-episode"))
        }

    private fun row(id: String) = db.feedEpisodeQueries.selectById(id).executeAsOne()

    private fun assertIsNotNull(page: EpisodePage?): EpisodePage {
        assertTrue(page != null)
        return page
    }
}
