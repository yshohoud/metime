package app.metime.core.capture

import app.metime.core.fakes.testResource
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.toDomain
import app.metime.core.shows.AddFailure
import app.metime.core.shows.AddResult
import app.metime.core.shows.Credentials
import app.metime.core.shows.FeedResponse
import app.metime.core.shows.FoundFeed
import app.metime.core.shows.ShowsTestSupport
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** "Add item" takes any link (feature 005 FR-010, FR-012): shows are followed, everything else is saved. */
class AddLinkTest {
    private val t = ShowsTestSupport()

    @AfterTest
    fun tearDown() = t.close()

    private val feed = "https://slow.example.com/feed.xml"
    private val saved = AddResult.LinkSaved(alreadySaved = false)

    private suspend fun add(
        text: String,
        credentials: Credentials? = null,
    ) = t.core.addLink.add(text, credentials)

    private fun items() =
        t.core.connection.database.contentItemQueries
            .listBySavedAt(100, 0)
            .executeAsList()
            .map { it.toDomain() }

    private fun page(
        url: String,
        head: String = "",
        finalUrl: String = url,
        status: Int = 200,
    ) {
        val html = "<html><head>$head</head><body><p>Hi</p></body></html>"
        t.responses[url] = {
            ShowsTestSupport.body(
                url,
                html.encodeToByteArray(),
                status = status,
                contentType = "text/html",
                finalUrl = finalUrl,
            )
        }
    }

    private val announcesFeed = """<link rel="alternate" type="application/rss+xml" href="$feed">"""

    @Test
    fun postsAndVideosAreSavedAtOnceWithNothingSent() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val links =
                mapOf(
                    "https://www.youtube.com/watch?v=dQw4w9WgXcQ" to "youtube",
                    "https://youtube.com/shorts/abcdef12345?si=x" to "youtube",
                    "https://www.facebook.com/share/p/1AbCdEf/" to "facebook",
                    "https://www.facebook.com/share/r/1AbCdEf/?mibextid=wwXIfr" to "facebook",
                    "https://www.instagram.com/p/DAbc_123/?igsh=abc" to "instagram",
                    "https://www.instagram.com/reel/DAbc_456/" to "instagram",
                    "https://vm.tiktok.com/ZMabc/" to "tiktok",
                    "https://x.com/someone/status/1234567890" to "x",
                    "https://www.threads.com/@someone/post/Cabc123" to "threads",
                    "https://open.spotify.com/episode/4rOoJ6Egrf8K2IrywzwOMk" to "spotify",
                    "https://podcasts.apple.com/us/podcast/slow/id1234567890?i=1000123" to "podcast",
                )
            for ((link, source) in links) {
                assertEquals(saved, add(link), link)
                assertEquals(1, items().count { it.source == source && it.url == LinkNormalizer.normalize(link) }, link)
            }
            assertEquals(links.size, items().size)
            assertTrue(t.requests.isEmpty(), "saved before anything is asked of the network")
        }

    @Test
    fun aLinkAlreadySavedSaysSo() =
        runTest {
            t.start()
            val link = "https://youtu.be/dQw4w9WgXcQ"
            assertEquals(saved, add(link))
            assertEquals(AddResult.LinkSaved(alreadySaved = true), add("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
            assertEquals(1, items().size)
        }

    @Test
    fun textAroundTheLinkIsKeptWithIt() =
        runTest {
            t.start()
            assertEquals(saved, add("Look at this!\nhttps://www.instagram.com/p/DAbc_123/"))
            assertEquals("https://www.instagram.com/p/DAbc_123/", items().single().url)
            assertEquals("Look at this!", items().single().sharedText)
        }

    @Test
    fun aFeedOrASitesHomePageIsStillFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            page("https://blog.example.com", announcesFeed)
            val id = assertIs<AddResult.Added>(add("blog.example.com")).itemId
            assertEquals(AddResult.AlreadyThere(id), add(feed))
            assertEquals(ItemKind.Show, items().single().kind)
        }

    /** YouTube's channels announce a feed: following one still works. */
    @Test
    fun aYouTubeChannelIsFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            page("https://www.youtube.com/@slow", announcesFeed)
            assertIs<AddResult.Added>(add("https://www.youtube.com/@slow"))
        }

    /** The article is what was pasted, not the blog it's on; its card offers to follow the blog. */
    @Test
    fun anArticleIsSavedNotItsBlog() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val deep = "https://slow.example.com/blog/why-mornings"
            page(deep, announcesFeed)
            assertEquals(saved, add(deep))
            val short = "https://slow.example.com/why-evenings"
            page(short, """<meta property="og:type" content="article">$announcesFeed""")
            assertEquals(saved, add(short))
            assertEquals(setOf(deep, short), items().map { it.url }.toSet())
            assertEquals(listOf(deep, short), t.requests.map { it.url }, "the feed isn't asked for")
        }

    /** Review M1, M2: what was pasted counts, not only where it led, nor the path alone. */
    @Test
    fun aRemovedArticleAndOneAddressedByQueryAreNotTheHomePage() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            val removed = "https://blog.example.com/2019/05/old-post"
            page(removed, announcesFeed, finalUrl = "https://blog.example.com/")
            assertEquals(saved, add(removed))
            val plain = "https://blog.example.com?p=123"
            page(plain, """<meta property="og:type" content="article">$announcesFeed""")
            assertEquals(saved, add(plain))
            assertEquals(2, items().count { it.kind != ItemKind.Show })
        }

    /** Review M3: a 401 that offers no way to sign in isn't a private feed. */
    @Test
    fun aRefusalWithNoWayToSignInIsSaved() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val url = "https://news.example.com/story"
            page(url, status = 401)
            assertEquals(saved, add(url))
        }

    /** Review M4: an episode in another podcast app is the episode; its show's page is the show. */
    @Test
    fun anotherPodcastAppsEpisodeIsSavedAndItsShowFollowed() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.serve(feed, "cases/rss-podcast.xml")
            for (url in listOf(
                "https://overcast.fm/+AbCdEf",
                "https://pca.st/episode/1234-abcd",
                "https://castbox.fm/episode/Slow-id1-id2",
            )) {
                page(url, announcesFeed)
                assertEquals(saved, add(url), url)
            }
            assertTrue(t.requests.isEmpty())
            val show = "https://castbox.fm/channel/Slow-id1"
            page(show, announcesFeed)
            assertIs<AddResult.Added>(add(show))
        }

    /** Review M7, invariant 23: the click identifier an app adds never reaches the site. */
    @Test
    fun clickIdentifiersArentSentButAFeedsAddressIsReadAsGiven() =
        runTest {
            t.start().runFetcher(backgroundScope)
            add("https://blog.example.com/post?fbclid=IwAR1&id=2")
            assertEquals("https://blog.example.com/post?id=2", t.requests.single().url)
            add("$feed?si=private")
            assertEquals("$feed?si=private", t.requests.last().url)
        }

    /** Review M6, invariant 23: a password typed for one site never goes to another's feed. */
    @Test
    fun aPickedFeedOnAnotherHostDoesntGetThePassword() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val other = "https://other.example.net/feed.xml"
            t.responses[other] = {
                ShowsTestSupport.body(other, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"x\""))
            }
            val ana = Credentials("ana", "secret")
            val picked = FoundFeed(null, other)
            val asked = t.core.shows.follow(picked, ana, "https://members.example.com/page")
            assertEquals(AddResult.NeedsSignIn("other.example.net", other), asked)
            assertTrue(t.requests.all { it.authorization == null })
            t.core.shows.follow(picked, ana, "other.example.net")
            assertTrue(t.requests.last().authorization != null, "typed for this host: sent")
        }

    /** Re-review: the sheet goes on with the address that asked, so the page never sees the password. */
    @Test
    fun aPrivateFeedOnAnotherHostIsAddedFromItsPage() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val home = "https://blog.example.com"
            val private = "https://feeds.example.net/private.xml"
            page(home, announcesFeed.replace(feed, private))
            t.responses[private] = { fetch ->
                if (fetch.authorization == null) {
                    val basic = listOf("Basic realm=\"x\"")
                    ShowsTestSupport.body(private, ByteArray(0), status = 401, challenge = basic)
                } else {
                    ShowsTestSupport.body(private, testResource("feeds/cases/rss-podcast.xml"))
                }
            }
            val asked = assertIs<AddResult.NeedsSignIn>(add(home))
            assertEquals(private, asked.address)
            val feedThatAsked = FoundFeed(null, asked.address)
            assertIs<AddResult.Added>(t.core.shows.follow(feedThatAsked, Credentials("ana", "pw"), asked.host))
            assertTrue(t.requests.filter { it.url.startsWith(home) }.all { it.authorization == null })
        }

    @Test
    fun aShortLinkToAVideoIsSavedWhateverItsPageAnnounces() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val short = "https://bit.example.com/abc"
            page(short, announcesFeed, finalUrl = "https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            assertEquals(saved, add(short))
        }

    @Test
    fun aPageThatCantBeReadIsSavedAnyway() =
        runTest {
            t.start().runFetcher(backgroundScope)
            for ((index, status) in listOf(200, 403, 404, 500).withIndex()) {
                val url = "https://plain.example.com/$status"
                page(url, status = status)
                assertEquals(saved, add(url), url)
                assertEquals(index + 1, items().size)
            }
            val offline = "https://plain.example.com/offline"
            t.responses[offline] = { FeedResponse.Offline }
            assertEquals(saved, add(offline))
        }

    @Test
    fun aFeedAddressThatCantBeReachedIsAShowWaitingForItsFirstCheck() =
        runTest {
            t.start().runFetcher(backgroundScope)
            t.responses[feed] = { FeedResponse.Offline }
            assertEquals(saved, add(feed))
            val failing = "https://busy.example.com/feed.xml"
            page(failing, status = 500)
            assertEquals(saved, add(failing))
            assertTrue(items().all { it.kind == ItemKind.Show })
        }

    /** It would be saved as a show that can never update: the reason is said instead. */
    @Test
    fun aFeedAddressWithNoFeedSaysSo() =
        runTest {
            t.start().runFetcher(backgroundScope)
            page(feed)
            assertEquals(AddResult.Failed(AddFailure.NOT_A_FEED), add(feed))
            assertTrue(items().isEmpty())
        }

    @Test
    fun aPageWithSeveralFeedsAsksAndItsLinkCanBeSavedInstead() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val url = "https://blog.example.com/two"
            page(url, announcesFeed + announcesFeed.replace("feed.xml", "other.xml"))
            assertEquals(2, assertIs<AddResult.ChooseFeed>(add(url)).feeds.size)
            assertTrue(items().isEmpty())
            assertEquals(saved, t.core.addLink.saveLink(url))
            assertEquals(url, items().single().url)
        }

    @Test
    fun aSignInIsAskedForAndAFeedWithOneIsNeverSavedAsALink() =
        runTest {
            t.start().runFetcher(backgroundScope)
            val private = "https://private.example.com/members"
            t.responses[private] = {
                ShowsTestSupport.body(private, ByteArray(0), status = 401, challenge = listOf("Basic realm=\"x\""))
            }
            assertEquals(AddResult.NeedsSignIn("private.example.com", private), add(private))
            assertEquals(AddResult.Failed(AddFailure.SIGN_IN_FAILED), add(private, Credentials("ana", "wrong")))
            assertEquals(
                AddResult.Failed(AddFailure.SIGN_IN_FAILED),
                add("https://ana:wrong@private.example.com/members"),
            )
            assertTrue(items().isEmpty())
        }

    @Test
    fun aBareAddressIsALinkAndOtherTextIsNot() =
        runTest {
            t.start().runFetcher(backgroundScope)
            assertEquals(saved, add(" instagram.com/p/DAbc_123 "))
            assertEquals("https://instagram.com/p/DAbc_123", items().single().url)
            assertEquals(AddResult.Failed(AddFailure.NOT_WEB_ADDRESS), add("not an address"))
            assertEquals(AddResult.Failed(AddFailure.INSECURE), add("ftp://example.com/file"))
            assertEquals(AddResult.Failed(AddFailure.NOT_WEB_ADDRESS), t.core.addLink.saveLink("not an address"))
            assertEquals(1, items().size)
        }

    /** A show shared to MeTime has no details lookup; a pasted link has one, as when it's shared. */
    @Test
    fun aSavedLinkWaitsForItsDetails() =
        runTest {
            t.start()
            add("https://www.facebook.com/share/p/1AbCdEf/")
            val item = items().single()
            assertNull(item.thumbnailUrl)
            assertEquals(
                1,
                t.core.connection.database.detailsLookupQueries
                    .forItem(item.id)
                    .executeAsList()
                    .size,
            )
        }
}
