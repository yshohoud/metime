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

    private val apple = "https://podcasts.apple.com/us/podcast/slow-mornings/id1234567890"
    private val lookup = "https://itunes.apple.com/lookup?id=1234567890&entity=podcast"

    private fun appleAnswers(json: String) {
        t.responses[lookup] =
            { ShowsTestSupport.body(lookup, json.encodeToByteArray(), contentType = "application/json") }
    }

    /** An Apple Podcasts page announces no feed; Apple's lookup names it (research R6, F3), as when shared. */
    @Test
    fun anAppleShowLinkPastedAsksApplesLookupThenAddsTheFeed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            appleAnswers("""{"resultCount":1,"results":[{"feedUrl":"http://slow.example.com/feed.xml"}]}""")
            t.serve(feed, "cases/rss-podcast.xml")
            val id = assertIs<AddResult.Added>(t.core.shows.add(apple)).itemId
            assertEquals(listOf(lookup, feed), t.requests.map { it.url }, "Apple first, then the feed it names")
            assertNull(t.requests.first().authorization)
            // The lookup's own limits (contracts/feed-fetch.md F3), not a feed's.
            assertEquals(FetchPurpose.APPLE_LOOKUP, t.requests.first().purpose)
            assertEquals(AppleLookup.MAX_BYTES, t.requests.first().maxBytes)
            assertEquals(AppleLookup.ACCEPT, t.requests.first().accept)
            assertEquals(FetchPurpose.FEED, t.requests.last().purpose)
            assertEquals(
                feed,
                db.feedShowQueries
                    .selectById(id)
                    .executeAsOne()
                    .feed_url,
            )
            // The same show, pasted again either way, is already there.
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(feed))
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(apple))
        }

    @Test
    fun anAppleShowSharedButNotYetLookedUpIsAlreadyThere() =
        runTest {
            t.start()
            val id =
                assertIs<app.metime.core.capture.CaptureOutcome.Saved>(
                    t.core.capture.capture(
                        app.metime.core.capture
                            .SharePayload(url = apple),
                    ),
                ).itemId
            assertEquals(AddResult.AlreadyThere(id), t.core.shows.add(apple))
            assertTrue(t.requests.isEmpty(), "nothing sent")
        }

    @Test
    fun anAppleShowLinkWhoseLookupNamesNoFeedIsNotAFeed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            appleAnswers("""{"resultCount":0,"results":[]}""")
            assertEquals(AddResult.Failed(AddFailure.NOT_A_FEED), t.core.shows.add(apple))
            assertEquals(listOf(lookup), t.requests.map { it.url }, "the Apple page itself isn't fetched")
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

    private fun html(
        url: String,
        body: String,
    ) {
        t.responses[url] = { ShowsTestSupport.body(url, body.encodeToByteArray(), contentType = "text/html") }
    }

    /** A page that announces no feed but links one in its text: that link is followed. */
    @Test
    fun aPageLinkingOneFeedInItsTextIsFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val page = "https://show.example.com/about"
            html(
                page,
                """<html><body><a href="/">Home</a> <a href="/podcast/rss">RSS</a></body></html>""",
            )
            val own = "https://show.example.com/podcast/rss"
            t.serve(own, "cases/rss-podcast.xml")
            assertIs<AddResult.Added>(t.core.shows.add(page))
            assertEquals(listOf(page, own), t.requests.map { it.url })
        }

    /** A podcast directory page that names its feed in its own data (Apple's `feedUrl`). */
    @Test
    fun aPageNamingItsFeedInItsDataIsFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val page = "https://directory.example.com/show/42"
            val rss = "https://host.example.com/s/f7cac464/podcast/rss"
            html(
                page,
                """<html><script type="application/json">{"d":{"feedUrl":"${rss.replace(
                    "/",
                    "\\/",
                )}"}}</script></html>""",
            )
            t.serve(rss, "cases/rss-podcast.xml")
            assertIs<AddResult.Added>(t.core.shows.add(page))
            assertEquals(listOf(page, rss), t.requests.map { it.url })
        }

    /** A lone link to another site's feed may just be a recommendation: offered, never followed unasked. */
    @Test
    fun aPageLinkingOneFeedOnAnotherSiteOffersIt() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val page = "https://show.example.com/about"
            html(page, """<a href="https://other.example.net/feed.xml">A show I like</a>""")
            val choose = assertIs<AddResult.ChooseFeed>(t.core.shows.add(page))
            assertEquals(listOf("https://other.example.net/feed.xml"), choose.feeds.map { it.url })
            assertEquals(listOf(page), t.requests.map { it.url })
        }

    @Test
    fun announcedFeedsWinOverLinkedOnes() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val page = "https://both.example.com/"
            html(
                page,
                """<link rel="alternate" type="application/rss+xml" href="https://slow.example.com/feed.xml">""" +
                    """<a href="https://both.example.com/other.rss">other</a>""",
            )
            t.serve(feed, "cases/rss-podcast.xml")
            assertIs<AddResult.Added>(t.core.shows.add(page))
            assertEquals(listOf(page, feed), t.requests.map { it.url })
        }

    @Test
    fun aLongValueInPageDataIsScannedWithoutTrouble() =
        runTest {
            val long = "https://x.example.com/" + "a".repeat(2_000) + "/feed.xml"
            val found =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    val escaped = """"feedUrl":"https:\/\/y.example.com\/rss?a=1\u0026b=2""""
                    FeedDiscovery.linked(""""feedUrl":"$long" $escaped""", "https://p.example.com/")
                }
            assertEquals(listOf(long), found.feeds.map { it.url }, "a value with an escape it can't read is skipped")
        }

    @Test
    fun severalLinkedFeedsAreOffered() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val page = "https://many.example.com/"
            html(
                page,
                """<a href="https://a.example.com/podcast.rss">A</a> <a href="https://b.example.com/feed">B</a>""" +
                    """<a href="https://a.example.com/podcast.rss">A again</a> """ +
                    """<a href="https://c.example.com/page.html">no</a>""",
            )
            val choose = assertIs<AddResult.ChooseFeed>(t.core.shows.add(page))
            assertEquals(
                listOf("https://a.example.com/podcast.rss", "https://b.example.com/feed"),
                choose.feeds.map { it.url },
            )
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
            assertEquals(AddResult.NeedsSignIn("slow.example.com", feed), t.core.shows.add(feed))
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
