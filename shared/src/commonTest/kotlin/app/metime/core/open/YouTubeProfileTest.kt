package app.metime.core.open

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemState
import app.metime.core.open.sources.YouTubeProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/** T040 (FR-020, FR-021, FR-025, FR-026, research R4, R11): the YouTube embed follows YouTube's rules. */
class YouTubeProfileTest {
    private val context = OpenContext(appId = "Com.Example.MeTime")

    private fun item(
        url: String,
        state: ItemState = ItemState.Unplayed,
        progress: Long = 0,
    ): ContentItem {
        val recognized = SourceRecognizer.recognize(LinkNormalizer.normalize(url))
        return ContentItem(
            id = "00000000-0000-4000-8000-000000000001",
            kind = recognized.kind,
            source = recognized.source,
            url = url,
            localRef = null,
            title = "A video",
            thumbnailUrl = null,
            durationSeconds = 300,
            state = state,
            progressSeconds = progress,
            identityKey = recognized.identityKey,
            savedAt = 0,
            createdAt = 0,
            updatedAt = 0,
        )
    }

    private fun embed(
        url: String,
        state: ItemState = ItemState.Unplayed,
        progress: Long = 0,
    ) = assertIs<ViewerPlan.Embedded>(YouTubeProfile.viewerFor(item(url, state, progress), context))

    @Test
    fun aVideoPlaysInThePrivacyEnhancedPlayerIdentifyingTheApp() {
        val plan = embed("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        val html = plan.page.html
        assertEquals("https://com.example.metime", plan.page.baseUrl, "the app ID, lowercased (R4)")
        assertTrue("https://www.youtube.com/iframe_api" in html, "loaded from YouTube at run time (III.B.1)")
        assertTrue("https://www.youtube-nocookie.com" in html)
        assertTrue("\"dQw4w9WgXcQ\"" in html)
        assertTrue("origin: \"https://com.example.metime\"" in html, "origin = base address (R11)")
        assertTrue("playsinline: 1" in html && "rel: 0" in html && "enablejsapi: 1" in html)
        assertTrue(plan.tracksPlayback)
        assertEquals(LinkTarget.SOURCE_APP_OR_BROWSER, plan.page.linkTarget)
        assertEquals("YouTube", plan.app?.name)
        assertTrue("strict-origin-when-cross-origin" in html, "never suppresses the Referer (R11)")
        assertEquals(
            "https://www.youtube.com/t/terms",
            plan.page.notice?.termsUrl,
            "the notice links YouTube's Terms (III.A.1)",
        )
        assertEquals("https://policies.google.com/privacy", plan.page.notice?.privacyUrl)
    }

    @Test
    fun onlyDocumentedParametersAndCallsAreUsed() {
        val html = embed("https://youtu.be/dQw4w9WgXcQ").page.html
        val vars = Regex("playerVars: \\{([^}]*)\\}").find(html)!!.groupValues[1]
        val keys = Regex("(?:^|,)\\s*(\\w+):").findAll(vars).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("playsinline", "rel", "start", "enablejsapi", "origin"), keys)
        val calls = Regex("player\\.(\\w+)\\(").findAll(html).map { it.groupValues[1] }.toSet()
        assertTrue(calls.isNotEmpty())
        assertTrue(
            // seekTo: a playlist's Previous starts the video again (feature 006, FR-043).
            calls.all { it in setOf("playVideo", "pauseVideo", "seekTo", "getCurrentTime", "getDuration") },
            calls.toString(),
        )
        assertFalse("autoplay" in html, "playback starts only when the viewer asks, once on screen (RMF)")
        assertFalse(Regex("iframe\\s*\\{").containsMatchIn(html), "no CSS aimed at the player's frame")
        assertTrue("frame-src https:" in html, "YouTube's own frame redirects are never blocked")
    }

    @Test
    fun itStartsAtTheSavedPositionOnlyWhenInProgress() {
        assertEquals(90, embed("https://youtu.be/dQw4w9WgXcQ", ItemState.InProgress, 90).startAtSeconds)
        assertTrue("start: 90" in embed("https://youtu.be/dQw4w9WgXcQ", ItemState.InProgress, 90).page.html)
        assertEquals(0, embed("https://youtu.be/dQw4w9WgXcQ", ItemState.Unplayed, 0).startAtSeconds)
        assertEquals(
            0,
            embed("https://youtu.be/dQw4w9WgXcQ", ItemState.Finished, 300).startAtSeconds,
            "a replay starts over",
        )
    }

    @Test
    fun shortsAreTall() {
        assertEquals(9f / 16f, embed("https://www.youtube.com/shorts/abcdefghijk").page.aspectRatio)
        assertEquals(16f / 9f, embed("https://youtu.be/dQw4w9WgXcQ").page.aspectRatio)
    }

    @Test
    fun linksThatArentOneVideoOpenInTheBrowser() {
        for (url in listOf("https://www.youtube.com/playlist?list=PL1", "https://www.youtube.com/@channel")) {
            assertIs<ViewerPlan.InAppBrowser>(YouTubeProfile.viewerFor(item(url), context), url)
        }
    }

    @Test
    fun withoutAnAppIdThereIsNoEmbed() {
        val plan = YouTubeProfile.viewerFor(item("https://youtu.be/dQw4w9WgXcQ"), OpenContext(appId = " "))
        assertIs<ViewerPlan.InAppBrowser>(plan, "never identifies itself as https:// (R4)")
    }

    @Test
    fun cantPlayHereOffersTheAppThenTheBrowser() {
        val plain = listOf(Fallback.OPEN_IN_APP, Fallback.OPEN_IN_BROWSER)
        assertEquals(plain, YouTubeProfile.fallbacks(PlayerErrorKind.NOT_EMBEDDABLE))
        assertEquals(plain, YouTubeProfile.fallbacks(PlayerErrorKind.UNAVAILABLE))
        assertEquals(listOf(Fallback.TRY_AGAIN) + plain, YouTubeProfile.fallbacks(PlayerErrorKind.NETWORK))
    }
}
