package app.metime.core.lookup

import app.metime.core.fakes.testResource
import app.metime.core.library.model.ItemKind
import app.metime.core.library.model.Validation
import app.metime.core.library.model.Visibility
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** T027: details from saved responses, validated before they're kept (FR-018, research.md R6). */
class DetailsParserTest {
    private fun body(
        file: String,
        finalUrl: String = "https://example.com/a/page",
        contentType: String? = if (file.endsWith(".json")) "application/json" else "text/html; charset=utf-8",
        bytes: ByteArray = testResource("lookup/$file"),
    ) = FetchResponse.Body(finalUrl, 200, contentType, bytes, truncated = false)

    private fun html(
        text: String,
        finalUrl: String = "https://example.com/a/page",
    ) = FetchResponse.Body(finalUrl, 200, "text/html", text.encodeToByteArray(), false)

    /** Feature 005 T066 (scenario 5.3): a page's announced feed, for "Follow as a blog". */
    @Test
    fun aPageThatAnnouncesAFeedCanBeFollowed() {
        val page =
            html(
                """<html><head><title>Notes</title>
                <link rel="alternate" type="application/rss+xml" title="Notes" href="/feed.xml">
                </head><body><p>Hello</p></body></html>""",
                finalUrl = "https://blog.example/posts/1",
            )
        val details = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", page))
        assertEquals("https://blog.example/feed.xml", details.followableFeed)
        val plain =
            assertNotNull(
                DetailsParser.parse(LookupStep.OWN_PAGE, "web", html("<html><head><title>T</title></head></html>")),
            )
        assertNull(plain.followableFeed)
    }

    @Test
    fun youtubeAndSpotifyOEmbed() {
        val youtube =
            assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "youtube", body("youtube-oembed.json")))
        assertEquals("Rick Astley - Never Gonna Give You Up (Official Video) (4K Remaster)", youtube.title)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", youtube.pictureUrl)
        assertEquals("Rick Astley", youtube.author)
        val spotify =
            assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "spotify", body("spotify-oembed.json")))
        assertEquals("My Path to Spotify: Women in Engineering", spotify.title)
        assertTrue(spotify.pictureUrl!!.startsWith("https://image-cdn-ak.spotifycdn.com/"))
    }

    @Test
    fun youtubePlaylistOEmbed() {
        val playlist =
            assertNotNull(
                DetailsParser.parse(LookupStep.SOURCE_DETAILS, "youtube", body("youtube-playlist-oembed.json")),
            )
        assertEquals("Coding Challenges", playlist.title)
        // The first video's picture: YouTube has no picture of its own for a playlist.
        assertEquals("https://i.ytimg.com/vi/17WoOqgXsRM/hqdefault.jpg", playlist.pictureUrl)
        assertEquals("The Coding Train", playlist.author)
    }

    @Test
    fun anOEmbedAnswerWithoutTitleOrPictureIsNothingUsable() {
        // TikTok's answer for this video carries neither.
        assertNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "tiktok", body("tiktok-oembed.json")))
    }

    @Test
    fun xSyndicationGivesThePostTextAndAuthor() {
        val x = assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "x", body("x-syndication.json")))
        assertEquals("just setting up my twttr", x.title)
        assertEquals("jack", x.author)
        assertNull(x.pictureUrl)
    }

    @Test
    fun instagramEmbedGivesThePostPicture() {
        val ig =
            assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "instagram", body("instagram-embed.html")))
        assertTrue(ig.pictureUrl!!.startsWith("https://scontent-sjc6-1.cdninstagram.com/"), ig.pictureUrl)
        assertTrue("&amp;" !in ig.pictureUrl!!, "entities are decoded")
        assertEquals("everydayastronaut", ig.author)
    }

    @Test
    fun aMetaPageWithOnlyGenericImagesSaysOnlyThatFacebooksPlayerCantShowIt() {
        // Facebook's plugin page for this post shows only a site sprite ("no longer available").
        val post =
            assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body("facebook-embed.html")))
        assertEquals(ItemDetails(embeddable = false), post, "only that the player can't show it")
        assertNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "threads", body("facebook-embed.html")))
    }

    /** A public reel whose content can't be embedded: Facebook's player shows only a notice. */
    @Test
    fun aFacebookVideoThePlayerRefusesIsNotEmbeddable() {
        val reel =
            assertNotNull(
                DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body("facebook-reel-not-embeddable.html")),
            )
        assertEquals(false, reel.embeddable)
        assertNull(reel.title)
        assertNull(reel.visibility, "the notice doesn't say whether the reel is public")
        val withVideo =
            html(
                testResource("lookup/facebook-reel-not-embeddable.html").decodeToString() +
                    "<script>var t = '<video></video>';</script>",
            )
        assertEquals(
            false,
            DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", withVideo)?.embeddable,
            "the notice wins over a stray <video> in the page's scripts",
        )
    }

    /** Facebook's player showed the item signed out, so anyone can see it. */
    @Test
    fun aFacebookVideoThePlayerShowsIsEmbeddableAndPublic() {
        for (file in listOf(
            "facebook-reel-embed.html",
            "facebook-video-captioned-embed.html",
            // With the hidden "Video unavailable" template every working player page carries.
            "facebook-reel-playable-embed.html",
        )) {
            val video = assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body(file)), file)
            assertEquals(true, video.embeddable, file)
            assertEquals(Visibility.Public, video.visibility, file)
        }
    }

    @Test
    fun aFacebookReelWithNoCaptionGivesItsPosterAndPicture() {
        val reel =
            assertNotNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body("facebook-reel-embed.html")))
        assertNull(reel.title, "the reel has no caption; the page's <title> is just \"Facebook\"")
        assertEquals("Example Page", reel.author)
        assertTrue(
            reel.pictureUrl!!.contains("/t15.5256-10/"),
            "the video's frame, not the poster's photo: ${reel.pictureUrl}",
        )
        assertTrue("&amp;" !in reel.pictureUrl!!)
    }

    @Test
    fun aCaptionedFacebookVideoGivesItsCaptionAndPoster() {
        val video =
            assertNotNull(
                DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body("facebook-video-captioned-embed.html")),
            )
        assertEquals("How to Share With Just Friends", video.title)
        assertEquals("Facebook", video.author)
        assertNull(video.pictureUrl, "the poster's tiny profile photo is never the item's picture")
    }

    @Test
    fun aTikTokPageGivesItsCaptionPosterCoverAndLength() {
        // TikTok's oEmbed stopped giving a title or cover (2026-12-02); its page's data block has them.
        val video =
            assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "tiktok", body("tiktok-video-page.html")))
        assertEquals("Morning stretches for slow days #slowliving", video.title)
        assertEquals("Example Creator", video.author)
        assertTrue(video.pictureUrl!!.startsWith("https://p16-common-sign.tiktokcdn-us.com/"), video.pictureUrl)
        assertTrue("/cover~" in video.pictureUrl!!, "the cover, not the full-size original")
        assertEquals(137, video.durationSeconds)
    }

    @Test
    fun aTikTokWithNoCaptionIsNamedByItsPosterAndTheSiteTitleIsNeverUsed() {
        val video =
            assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "tiktok", body("tiktok-video-page-no-caption.html")))
        assertNull(video.title, "not \"TikTok - Make Your Day\"")
        assertEquals("examplecreator", video.author, "the handle when there's no display name")
        assertNull(video.durationSeconds)
        assertNull(
            DetailsParser.parse(LookupStep.OWN_PAGE, "tiktok", body("tiktok-page-without-data.html"))?.title,
            "TikTok's site title is never an item's",
        )
    }

    // The general page parser: Open Graph first, then <title>, then the page's own heading, then its
    // description's first line; a site's own name is never a title, and is taken off the end of one.

    @Test
    fun aSitesNameIsTakenOffTheEndOfATitle() {
        for (separator in listOf(" | ", " - ", " – ", " — ")) {
            val page =
                html(
                    """<meta property="og:site_name" content="Example Blog">
                    <meta property="og:title" content="Slow mornings${separator}Example Blog">""",
                )
            assertEquals("Slow mornings", DetailsParser.parse(LookupStep.OWN_PAGE, "web", page)?.title, separator)
        }
    }

    /** Open Graph is used when it's there, even when it's only the site's name (a home page). */
    @Test
    fun aGeneralPageKeepsATitleThatIsTheSitesName() {
        val page =
            html(
                """<head><meta property="og:site_name" content="Platformer">
                <meta property="og:title" content="Platformer"><meta name="description" content="News at the intersection.">
                </head><body><h1>Write, plan, share.</h1></body>""",
            )
        assertEquals("Platformer", DetailsParser.parse(LookupStep.OWN_PAGE, "web", page)?.title)
    }

    /** Review: a page's title is decoded once, so text about markup keeps its brackets. */
    @Test
    fun entitiesInPageTitlesAreDecodedOnce() {
        assertEquals(
            "Why <div> soup hurts",
            DetailsParser.parse(LookupStep.OWN_PAGE, "web", html("<title>Why &lt;div&gt; soup hurts</title>"))?.title,
        )
        assertEquals(
            "vector<int> & friends",
            DetailsParser
                .parse(
                    LookupStep.OWN_PAGE,
                    "web",
                    html("""<meta property="og:title" content="vector&lt;int&gt; &amp; friends">"""),
                )?.title,
        )
        assertEquals(
            "1 < 2",
            DetailsParser
                .parse(
                    LookupStep.OWN_PAGE,
                    "web",
                    html("""<meta name="description" content="1 &lt; 2&#10;more">"""),
                )?.title,
        )
    }

    /** Review: text with no spaces is cut to the limit without splitting a character. */
    @Test
    fun aFirstLineWithoutSpacesIsCutToTheLimit() {
        val line = "😀".repeat(200)
        val title =
            assertNotNull(
                DetailsParser
                    .parse(
                        LookupStep.OWN_PAGE,
                        "web",
                        html("""<meta name="description" content="$line">"""),
                    )?.title,
            )
        assertEquals(121, Validation.codePoints(title), "120 characters and the ellipsis")
        assertTrue(title.endsWith("…"))
        assertTrue(!title.dropLast(1).last().isHighSurrogate(), "no half character")
    }

    @Test
    fun aPageWithoutTitleTagsIsNamedByItsHeading() {
        val page = html("""<html><body><nav>Menu</nav><h1> Slow <em>mornings</em> </h1><p>Text.</p></body></html>""")
        assertEquals("Slow mornings", DetailsParser.parse(LookupStep.OWN_PAGE, "web", page)?.title)
    }

    @Test
    fun aPageWithOnlyADescriptionIsNamedByItsFirstLine() {
        val page = html("""<meta name="description" content="Notes on slow mornings.&#10;Second line.">""")
        assertEquals("Notes on slow mornings.", DetailsParser.parse(LookupStep.OWN_PAGE, "web", page)?.title)
    }

    /** A Facebook post's own page names it by its Open Graph title, without Facebook's suffix. */
    @Test
    fun aFacebookPostPageGivesItsHeadlineAndPicture() {
        val url = "https://www.facebook.com/groups/examplebookclub/posts/1000000000000001"
        val post =
            assertNotNull(
                DetailsParser.parse(
                    LookupStep.OWN_PAGE,
                    "facebook",
                    body("facebook-group-post-page.html", finalUrl = url),
                ),
            )
        assertEquals("Starting a reading habit again", post.title)
        assertTrue(post.pictureUrl!!.startsWith("https://scontent-sjc3-1.xx.fbcdn.net/"), post.pictureUrl)
        assertEquals("Facebook", post.siteName)
        assertEquals(Visibility.Public, post.visibility, "shown without signing in")
        assertNull(post.embeddable, "the page doesn't say whether the player can show it")
    }

    /** With only Facebook's own name as og:title, the post is named by the first line of its text. */
    @Test
    fun aFacebookPostWithoutAHeadlineIsNamedByItsFirstLine() {
        val url = "https://www.facebook.com/somepage/posts/1"
        val post =
            assertNotNull(
                DetailsParser.parse(
                    LookupStep.OWN_PAGE,
                    "facebook",
                    body("facebook-post-page-without-title.html", finalUrl = url),
                ),
            )
        assertEquals("Finished the coastal trail today & the view was worth every step.", post.title)
    }

    /** Facebook puts counts before a reel's title ("48K views · 91K reactions | …"): they're dropped. */
    @Test
    fun aFacebookTitleLosesWhatComesBeforeItsBar() {
        val url = "https://www.facebook.com/reel/1000000000000001/"
        val page =
            html(
                "<meta property=\"og:title\" content=\"48K views &#xb7; 91K reactions | " +
                    "I&#x2019;m 59, and training | Facebook\">",
                url,
            )
        assertEquals("I’m 59, and training", DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", page)?.title)
        val plain = html("""<meta property="og:title" content="A morning run | Facebook">""", url)
        assertEquals("A morning run", DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", plain)?.title)
        val onlyCounts = html("""<meta property="og:title" content="12 views | Facebook">""", url)
        assertEquals(
            "12 views",
            DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", onlyCounts)?.title,
            "nothing after it: kept",
        )
    }

    /** A long first line is cut at a word, so a card shows a short name. */
    @Test
    fun aLongFacebookFirstLineIsShortened() {
        val words = List(40) { "word$it" }.joinToString(" ")
        val page = html("""<meta property="og:description" content="$words">""", "https://www.facebook.com/p/posts/1")
        val title = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", page)?.title)
        assertTrue(title.length <= 121, title)
        assertTrue(title.endsWith("…"), title)
        assertTrue(words.startsWith(title.removeSuffix("…")), "cut between words")
    }

    /** Review: Facebook's signed-out pages served at the post's own address never name it. */
    @Test
    fun facebooksSignedOutPagesAtThePostsAddressGiveNothing() {
        val url = "https://www.facebook.com/groups/private/posts/1"
        val pages =
            listOf(
                "<title>Facebook - log in or sign up</title>",
                """<meta property="og:title" content="Facebook">
                <meta name="description" content="Log into Facebook to start sharing and connecting.">""",
                """<meta property="og:title" content="Facebook"><meta property="og:description" content="See posts, photos and more on Facebook.">
                <meta property="og:image" content="https://static.xx.fbcdn.net/rsrc.php/logo.png">""",
            )
        for (page in pages) {
            val details = DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", html(page, url))
            assertNull(details?.title, page)
            assertNull(details?.pictureUrl, "Facebook's own picture isn't the post's")
            assertEquals(Visibility.Private, details?.visibility, "only signed-in people can see it: $page")
        }
        val recovery =
            html(
                """<meta property="og:title" content="Fresh bread today | Facebook">""",
                "https://www.facebook.com/recoverycafe/posts/1",
            )
        assertEquals(
            "Fresh bread today",
            DetailsParser.parse(LookupStep.OWN_PAGE, "facebook", recovery)?.title,
            "a page named recovery…",
        )
    }

    /** Facebook's login page (signed-out requests to m.facebook.com) never names an item. */
    @Test
    fun aFacebookLoginPageGivesNoTitle() {
        val login = "https://m.facebook.com/login.php?next=https%3A%2F%2Fm.facebook.com%2Fgroups%2Fa%2Fposts%2F1"
        val details =
            DetailsParser.parse(
                LookupStep.OWN_PAGE,
                "facebook",
                body("facebook-login-page.html", finalUrl = login),
            )
        assertNull(details?.title)
        assertEquals(Visibility.Private, details?.visibility, "the post sent a signed-out visitor to log in")
        assertNull(
            DetailsParser.parse(
                LookupStep.OWN_PAGE,
                "facebook",
                html("<title>Facebook</title>", "https://www.facebook.com/"),
            ),
            "a post that sends visitors to Facebook's home page may just be gone: not known to be private",
        )
        val sameTitleElsewhere =
            DetailsParser.parse(
                LookupStep.OWN_PAGE,
                "facebook",
                body("facebook-login-page.html", finalUrl = "https://www.facebook.com/groups/a/posts/1"),
            )
        assertNull(sameTitleElsewhere?.title, "its title gives it away even without the login address")
    }

    @Test
    fun aFacebookSystemPreviewTitleLosesWhatComesBeforeItsBar() {
        assertEquals("A morning run", FacebookPage.previewTitle("12K views · 3K reactions | A morning run | Facebook"))
    }

    /** iOS's system link preview gets the same Facebook title rules as the page. */
    @Test
    fun aFacebookSystemPreviewTitleLosesFacebooksNameAndLoginTitlesAreDropped() {
        val request =
            LookupRequest("00000000-0000-4000-8000-000000000001", LookupStep.SYSTEM_LINK_PREVIEW, "u", 0, "*/*", 1)

        fun title(text: String) =
            (Responses.interpret("facebook", request, FetchResponse.SystemPreview(text, null)) as? LookupResult.Found)
                ?.details
                ?.title
        assertEquals("Starting a reading habit again", title("Starting a reading habit again | Facebook"))
        assertNull(title("Log in or sign up to view"))
        assertNull(title("Facebook"))
        assertNull(title("Facebook - log in or sign up"))
        assertNull(title("Log into Facebook | Facebook"))
        assertEquals(
            "Notes | Facebook",
            (
                Responses.interpret(
                    "web",
                    request,
                    FetchResponse.SystemPreview("Notes | Facebook", null),
                ) as LookupResult.Found
            ).details.title,
            "other sources keep theirs",
        )
    }

    @Test
    fun anArticleWithOpenGraphAndJsonLd() {
        val article =
            assertNotNull(
                DetailsParser.parse(
                    LookupStep.OWN_PAGE,
                    "web",
                    body("article.html", finalUrl = "https://journal.example/2026/mornings"),
                ),
            )
        assertEquals("Why Slow Mornings Matter", article.title)
        assertEquals(
            "https://journal.example/images/mornings.jpg",
            article.pictureUrl,
            "relative pictures resolve against the page",
        )
        assertEquals(1_840, article.wordCount)
        assertEquals("Ada Example", article.author)
        assertEquals("The Example Journal", article.siteName)
        assertEquals(ItemKind.Article, article.kind)
    }

    @Test
    fun wordsAreCountedWhenThePageDoesntSay() {
        val page = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", body("article-no-wordcount.html")))
        assertEquals("Long read without word count", page.title)
        assertEquals(801, page.wordCount, "the article's heading and paragraphs, not the menu or footer")
        assertEquals(ItemKind.Article, page.kind)
    }

    @Test
    fun openGraphBeatsTwitterCardsAndHttpPicturesAreUpgraded() {
        val page = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", body("page-og-only.html")))
        assertEquals("A Recipe for Lentil Soup", page.title)
        assertEquals("https://cdn.example.com/soup.jpg", page.pictureUrl)
        assertNull(page.kind, "a short page stays a link")
    }

    @Test
    fun latin1PagesAreDecoded() {
        val page =
            assertNotNull(
                DetailsParser.parse(LookupStep.OWN_PAGE, "web", body("page-latin1.html", contentType = "text/html")),
            )
        assertEquals("Café crème brûlée", page.title)
    }

    @Test
    fun hostilePagesYieldOnlySafePlainValues() {
        val page = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", body("hostile.html")))
        val title = page.title!!
        assertTrue("<" !in title && "script" !in title.lowercase(), title)
        assertTrue('‮' !in title && '\u0007' !in title, title)
        assertTrue(title.startsWith("Hello"), title)
        assertNull(page.pictureUrl, "javascript: pictures are dropped")
        assertNull(page.wordCount, "absurd word counts are dropped")
        assertNull(page.durationSeconds, "absurd durations are dropped")
    }

    @Test
    fun limitsHold() {
        val long =
            html(
                "<title>${"t".repeat(
                    900,
                )}</title><meta property=\"og:image\" content=\"https://e.example/${"p".repeat(2_100)}\">",
            )
        val page = assertNotNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", long))
        assertEquals(500, page.title!!.length)
        assertNull(page.pictureUrl)
        val duration =
            html(
                "<title>v</title><script type=\"application/ld+json\">" +
                    "{\"@type\":\"VideoObject\",\"duration\":\"PT1H2M3S\"}</script>",
            )
        assertEquals(3_723, DetailsParser.parse(LookupStep.OWN_PAGE, "web", duration)!!.durationSeconds)
    }

    @Test
    fun aPageThatRedirectedReportsWhereItReallyIs() {
        val page =
            DetailsParser.parse(
                LookupStep.OWN_PAGE,
                "web", // A TikTok page's own title is never used; a web link's page is.
                html("<title>v</title>", finalUrl = "https://www.tiktok.com/@a/video/123?x=1"),
            )
        assertEquals("tiktok:123", page!!.resolvedIdentityKey)
    }

    @Test
    fun aHugeBodyIsHandledWithoutTrouble() {
        val big = "<html><head><title>Big</title></head><body>" + "<p>word </p>".repeat(300_000) + "</body></html>"
        val page = DetailsParser.parse(LookupStep.OWN_PAGE, "web", html(big))
        assertEquals("Big", page!!.title)
    }

    /**
     * Review H3: malformed 2 MB pages are read in linear time. A page four times larger may take at
     * most about eight times as long (quadratic reading would take sixteen), so the check doesn't
     * depend on how fast the machine is (the iOS simulator on CI is several times slower).
     */
    @Test
    fun malformedHugePagesAreReadQuickly() {
        val pages: List<(Int) -> String> =
            listOf(
                { n -> "<html><title>t</title>" + "<p>word ".repeat(n / 8) },
                { n -> "<html><title>t</title><meta " + "a".repeat(n) },
                { n -> "<html><title>t</title>" + "<meta aaaa ".repeat(n / 11) },
                { n -> "<html><title>t</title><" + "x".repeat(n) },
                { n -> "<html><title>t</title>" + "<script>".repeat(n / 8) },
                { n -> "<html><title>t</title>" + "&amp;".repeat(n / 5) },
                { n -> "<html><title>t</title><article>" + "a& ".repeat(n / 3) + ";</article>" },
            )

        fun timeToRead(page: String): kotlin.time.Duration {
            val started =
                kotlin.time.TimeSource.Monotonic
                    .markNow()
            DetailsParser.parse(LookupStep.OWN_PAGE, "web", html(page))
            return started.elapsedNow()
        }
        for (page in pages) {
            val small = page(SMALL_PAGE)
            timeToRead(small) // Warms up, so the first timing isn't the slowest.
            val smallTime = timeToRead(small)
            val bigTime = timeToRead(page(SMALL_PAGE * 4))
            assertTrue(
                bigTime < smallTime * 8 + 100.milliseconds,
                "${small.take(40)}… 4× larger took $bigTime against $smallTime",
            )
        }
    }

    /** Review M5: picture addresses with credentials or pointing at private hosts are dropped. */
    @Test
    fun picturesOnPrivateHostsOrWithCredentialsAreDropped() {
        listOf(
            "https://user:pw@cdn.example/p.jpg",
            "https://192.168.1.1/cgi-bin/reboot?x.jpg",
            "https://10.0.0.5/p.jpg",
            "https://172.20.1.1/p.jpg",
            "https://169.254.1.1/p.jpg",
            "https://127.0.0.1/p.jpg",
            "https://localhost/p.jpg",
            "https://printer.local/p.jpg",
            "https://[fd00::1]/p.jpg",
            "https://[::1]/p.jpg",
        ).forEach { address ->
            val page = html("""<title>t</title><meta property="og:image" content="$address">""")
            assertNull(DetailsParser.parse(LookupStep.OWN_PAGE, "web", page)!!.pictureUrl, address)
        }
        val fine = html("""<title>t</title><meta property="og:image" content="https://172.15.0.1/p.jpg">""")
        assertEquals("https://172.15.0.1/p.jpg", DetailsParser.parse(LookupStep.OWN_PAGE, "web", fine)!!.pictureUrl)
    }

    /** Review L5: references are decoded once. */
    @Test
    fun entitiesAreDecodedOnce() {
        assertEquals("&lt; & <", DetailsParser.cleanTitle("&amp;lt; &amp; &lt;"))
    }

    private companion object {
        /** About 0.5 MB: four times this is the 2 MB a page may be. */
        const val SMALL_PAGE = 500_000
    }
}
