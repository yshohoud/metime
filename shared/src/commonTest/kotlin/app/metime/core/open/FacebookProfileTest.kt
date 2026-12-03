package app.metime.core.open

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.open.sources.FacebookProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** T068 (FR-030–FR-032, research R5): Facebook's public embed, with MeTime's browser offered first. */
class FacebookProfileTest {
    private val context = OpenContext(appId = "com.example.metime")

    private fun item(url: String): ContentItem {
        val recognized = SourceRecognizer.recognize(LinkNormalizer.normalize(url))
        return ContentItem(
            id = "00000000-0000-4000-8000-000000000001",
            kind = recognized.kind,
            source = recognized.source,
            url = url,
            localRef = null,
            title = "A post",
            thumbnailUrl = null,
            durationSeconds = null,
            identityKey = recognized.identityKey,
            savedAt = 0,
            createdAt = 0,
            updatedAt = 0,
        )
    }

    private fun embed(url: String) = assertIs<ViewerPlan.Embedded>(FacebookProfile.viewerFor(item(url), context))

    @Test
    fun aPostShowsThroughThePublicPostPlugin() {
        val plan = embed("https://www.facebook.com/someone/posts/pfbid0abc")
        val html = plan.page.html
        val encoded = "https%3A%2F%2Fwww.facebook.com%2Fsomeone%2Fposts%2Fpfbid0abc"
        assertTrue("https://www.facebook.com/plugins/post.php?href=$encoded" in html, "the address as one query value")
        assertFalse("app_id" in html, "no app ID (FR-030)")
        assertFalse(plan.tracksPlayback)
        assertEquals(LinkTarget.IN_APP_BROWSER, plan.page.linkTarget, "links go to MeTime's browser (FR-031)")
        assertNull(plan.page.aspectRatio, "fits the post")
        assertEquals(8_000, plan.page.unavailableAfterMillis)
        assertNull(plan.page.notice)
        assertFalse("autoplay=true" in plan.page.html, "a post has nothing to play")
        assertFalse("addEventListener(\"resize\"" in plan.page.html, "a post isn't reloaded when the phone turns")
    }

    @Test
    fun videosAndReelsUseTheVideoPlugin() {
        for (url in listOf("https://www.facebook.com/watch?v=123456", "https://www.facebook.com/reel/123456")) {
            val html = embed(url).page.html
            assertTrue("/plugins/video.php?href=" in html, url)
            assertTrue("autoplay=true" in html, "a video starts on its own: $url")
            assertTrue("show_text=true" in html && "width=500" in html, url)
            // Turning the phone reloads the video (tester's decision, 2026-12-03).
            assertTrue("addEventListener(\"resize\"" in html && "frame.src = " in html, url)
        }
    }

    @Test
    fun hostileAddressesCantBreakOutOfThePage() {
        val html = embed("https://www.facebook.com/a/posts/x\"><script>alert(1)</script>").page.html
        assertFalse("<script>alert" in html)
        assertFalse("\"><" in html.substringAfter("plugins/").substringBefore("</iframe>"))
    }

    @Test
    fun onlyFacebookAddressesAreEmbedded() {
        assertIs<ViewerPlan.InAppBrowser>(
            FacebookProfile.viewerFor(item("https://example.com/a").copy(source = "facebook"), context),
        )
        assertIs<ViewerPlan.InAppBrowser>(
            FacebookProfile.viewerFor(item("https://www.facebook.com/a/posts/b"), OpenContext(" ")),
        )
    }

    @Test
    fun cantShowOffersMeTimesBrowserFirst() {
        val order = listOf(Fallback.OPEN_IN_APP_BROWSER, Fallback.OPEN_IN_APP, Fallback.OPEN_IN_BROWSER)
        assertEquals(order, FacebookProfile.fallbacks(PlayerErrorKind.UNAVAILABLE))
        assertEquals(listOf(Fallback.TRY_AGAIN) + order, FacebookProfile.fallbacks(PlayerErrorKind.NETWORK))
    }

    @Test
    fun facebookIsntToldWhichAppIsAsking() {
        val html = embed("https://www.facebook.com/someone/posts/pfbid0abc").page.html
        assertTrue("content=\"no-referrer\"" in html && "referrerpolicy=\"no-referrer\"" in html, "FR-051")
        assertFalse("strict-origin-when-cross-origin" in html)
    }

    @Test
    fun shortLinksPagesAndShimsOpenInTheBrowser() {
        for (url in listOf(
            "https://fb.watch/abc/",
            "https://www.facebook.com/share/r/xyz/",
            "https://www.facebook.com/SomePage",
            "https://l.facebook.com/l.php?u=https%3A%2F%2Fexample.com",
        )) {
            assertIs<ViewerPlan.InAppBrowser>(
                FacebookProfile.viewerFor(item(url).copy(source = "facebook"), context),
                url,
            )
        }
    }
}
