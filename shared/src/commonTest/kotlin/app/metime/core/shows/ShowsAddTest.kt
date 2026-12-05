package app.metime.core.shows

import app.metime.core.fakes.testResource
import app.metime.core.feed.ChangeResult
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T024 (FR-010–FR-014, research R4–R6): adding a show from an address typed or pasted in the app. */
class ShowsAddTest {
    private val t = ShowsTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    private val feed = "https://slow.example.com/feed.xml"
    private val db get() = t.core.connection.database

    private fun page(
        url: String,
        resource: String,
    ) {
        t.responses[url] = {
            ShowsTestSupport.body(url, testResource("feeds/$resource"), contentType = "text/html")
        }
    }

    @Test
    fun aFeedBecomesOneShowWithItsEpisodes() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId
            val item = db.contentItemQueries.selectById(id).executeAsOne()
            assertEquals("show", item.kind)
            assertEquals("Slow Mornings", item.title)
            assertEquals("show:$feed", item.identity_key, "set explicitly, not the address")
            val show = t.core.shows.show(id)!!
            assertEquals(ShowType.PODCAST, show.type)
            assertEquals(
                feed,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            assertTrue(show.episodeCount >= 4)
            assertEquals(1, show.newCount, "only the newest is new on the first fill (R7)")
        }

    @Test
    fun theSameFeedAgainIsAlreadyThere() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add("slow.example.com/feed.xml"))
        }

    @Test
    fun aFeedReachedThroughARedirectIsSavedAtItsFinalAddressAndFoundAgainFromEither() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val old = "https://old.example.com/rss"
            t.responses[old] =
                { ShowsTestSupport.body(old, testResource("feeds/cases/rss-podcast.xml"), finalUrl = feed) }
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(old)).itemId
            assertEquals(
                feed,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(feed))
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(old), "FR-014: after the redirect")
        }

    @Test
    fun aPageOffersTheFeedsItAnnounces() =
        runTest {
            t.start().runFetcher(backgroundScope)
            page("https://blog.example.com/", "cases/page-with-feeds.html")
            val choose = assertIs<AddResult.ChooseFeed>(t.core.shows.add("blog.example.com/"))
            assertEquals(
                listOf("https://blog.example.com/feed.xml", "https://blog.example.com/atom.xml"),
                choose.feeds.map { it.url },
            )
            assertEquals("Posts & more", choose.feeds.first().title)
        }

    @Test
    fun aPageAnnouncingOneFeedIsFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val home = "https://slow.example.com/"
            t.responses[home] = {
                val html =
                    "<html><head><link rel=\"alternate\" type=\"application/rss+xml\" href=\"/feed.xml\">" +
                        "</head></html>"
                ShowsTestSupport.body(home, html.encodeToByteArray(), contentType = "text/html")
            }
            t.serve(feed, "cases/rss-podcast.xml")
            assertIs<AddResult.Added>(t.core.shows.add(home))
        }

    @Test
    fun aPageAnnouncingNoFeedOrAnythingElseIsNotAFeed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val home = "https://plain.example.com/"
            t.responses[home] =
                { ShowsTestSupport.body(home, "<html><p>Hi</p></html>".encodeToByteArray(), contentType = "text/html") }
            assertEquals(AddResult.Failed(AddFailure.NOT_A_FEED), t.core.shows.add(home))
            val json = "https://plain.example.com/data"
            page(json, "cases/not-a-feed.json")
            assertEquals(AddResult.Failed(AddFailure.NOT_A_FEED), t.core.shows.add(json))
            assertEquals(0L, db.feedShowQueries.count().executeAsOne(), "nothing saved")
        }

    @Test
    fun httpIsUpgradedAndOtherSchemesAreRefused() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            assertIs<AddResult.Added>(t.core.shows.add("http://slow.example.com/feed.xml"))
            assertEquals(feed, t.requests.single().url)
            assertEquals(AddResult.Failed(AddFailure.INSECURE), t.core.shows.add("ftp://slow.example.com/feed.xml"))
            assertEquals(AddResult.Failed(AddFailure.NOT_WEB_ADDRESS), t.core.shows.add("not an address"))
            // A server that sends the feed back over http (R4).
            val down = "https://down.example.com/feed.xml"
            t.responses[down] = {
                ShowsTestSupport.body(
                    down,
                    testResource("feeds/cases/rss-podcast.xml"),
                    finalUrl = "http://down.example.com/feed.xml",
                )
            }
            assertEquals(AddResult.Failed(AddFailure.INSECURE), t.core.shows.add(down))
        }

    @Test
    fun aUserAndPasswordInTheAddressBecomeTheShowsCredentials() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add("https://me:p%40ss@slow.example.com/feed.xml")).itemId
            assertEquals(feed, t.requests.single().url, "never sent in the address")
            assertNull(t.requests.single().authorization, "never sent before the server asks (R5)")
            val stored =
                t.platform.credentials.entries
                    .getValue(id)
            assertEquals("slow.example.com", stored.host)
            assertEquals("me", stored.credentials.username)
            assertEquals("p@ss", stored.credentials.password)
            assertEquals(
                feed,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            assertEquals(
                1L,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .has_credentials,
            )
        }

    /** Stage 1 review: credentials never follow a redirect to another host (research R5). */
    @Test
    fun credentialsDontFollowARedirectToAnotherHost() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val given = "https://a.example.com/feed"
            val moved = "https://cdn.other.example/feed.xml"
            t.responses[given] = {
                ShowsTestSupport.body(given, testResource("feeds/cases/rss-podcast.xml"), finalUrl = moved)
            }
            val id = assertIs<AddResult.Added>(t.core.shows.add("https://me:pw@a.example.com/feed")).itemId
            assertTrue(
                t.platform.credentials.entries
                    .isEmpty(),
            )
            assertEquals(
                0L,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .has_credentials,
            )
        }

    @Test
    fun aLockedCredentialStoreLeavesTheShowAskingForASignIn() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            t.platform.credentials.locked = true
            val id = assertIs<AddResult.Added>(t.core.shows.add("https://me:pw@slow.example.com/feed.xml")).itemId
            assertTrue(
                t.core.shows
                    .show(id)!!
                    .needsSignIn,
            )
        }

    @Test
    fun offlineAndServerErrorsSaySo() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.responses[feed] = { FeedResponse.Offline }
            assertEquals(AddResult.Failed(AddFailure.OFFLINE), t.core.shows.add(feed))
            t.responses[feed] = { ShowsTestSupport.body(feed, ByteArray(0), status = 503) }
            assertEquals(AddResult.Failed(AddFailure.SERVER_ERROR), t.core.shows.add(feed))
            t.responses[feed] = { ShowsTestSupport.body(feed, ByteArray(0), status = 404) }
            assertEquals(AddResult.Failed(AddFailure.GONE), t.core.shows.add(feed))
            t.responses[feed] =
                { ShowsTestSupport.body(feed, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"x\"")) }
            assertEquals(AddResult.NeedsSignIn("slow.example.com"), t.core.shows.add(feed))
        }

    @Test
    fun aFullDiskIsAStorageFailureAndSavesNothing() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            t.core.connection.driver.execute(
                null,
                "CREATE TRIGGER full BEFORE INSERT ON feed_show " +
                    "BEGIN SELECT RAISE(ABORT, 'database or disk is full'); END",
                0,
            )
            assertEquals(AddResult.Failed(AddFailure.STORAGE), t.core.shows.add(feed))
            assertEquals(
                0L,
                db.contentItemQueries.count().executeAsOne(),
                "the item went with the show (one transaction)",
            )
        }

    @Test
    fun markingAllSeenAndEpisodesFinished() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(feed)).itemId
            assertEquals(ChangeResult.Changed, t.core.shows.markAllSeen(id))
            assertEquals(
                0,
                t.core.shows
                    .show(id)!!
                    .newCount,
            )
            assertEquals(ChangeResult.Unchanged, t.core.shows.markAllSeen(id))

            val episode =
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first()
            assertEquals(ChangeResult.Changed, t.core.shows.setEpisodeFinished(episode.id, finished = true))
            val finished =
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first()
            assertEquals(app.metime.core.library.model.ItemState.Finished, finished.state)
            assertEquals(0L, finished.progressSeconds)
            val events = db.engagementEventQueries.listByItem(id).executeAsList()
            assertEquals(listOf("finished"), events.map { it.type })
            assertEquals(episode.id, events.single().episode_id)
            assertEquals(ChangeResult.Unchanged, t.core.shows.setEpisodeFinished(episode.id, finished = true))

            assertEquals(ChangeResult.Changed, t.core.shows.setEpisodeFinished(episode.id, finished = false))
            assertEquals(
                app.metime.core.library.model.ItemState.Unplayed,
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first()
                    .state,
            )
            assertEquals(ChangeResult.NotFound, t.core.shows.setEpisodeFinished("missing", finished = true))
            assertFalse(
                t.core.shows
                    .episodes(id)
                    .episodes
                    .first()
                    .isNew,
            )
        }

    /** UI tests' local feed server: kept over http only when the test hook allows it. */
    @Test
    fun aTestFeedAddressIsKeptAsGivenOnlyWhenAllowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val local = "http://127.0.0.1:8123/feed.xml"
            t.serve(local, "cases/rss-podcast.xml")
            try {
                t.core.testFeedAddresses = TestFeedAddresses { it.startsWith("http://127.0.0.1:") }
                val id = assertIs<AddResult.Added>(t.core.shows.add(local)).itemId
                assertEquals(
                    local,
                    db.feedShowQueries
                        .selectById(id)
                        .executeAsOne()
                        .feed_url,
                )
            } finally {
                t.core.testFeedAddresses = null
            }
            // Without the hook, http is upgraded as for any address (research R4).
            t.core.shows.add("http://127.0.0.1:8123/other.xml")
            assertEquals("https://127.0.0.1:8123/other.xml", t.requests.last().url)
        }
}
