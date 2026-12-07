package app.metime.core.lookup

import app.metime.core.fakes.testResource
import app.metime.core.library.model.ItemKind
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
    fun aMetaPageWithOnlyGenericImagesIsNothingUsable() {
        // Facebook's plugin page for this post shows only a site sprite.
        assertNull(DetailsParser.parse(LookupStep.SOURCE_DETAILS, "facebook", body("facebook-embed.html")))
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
