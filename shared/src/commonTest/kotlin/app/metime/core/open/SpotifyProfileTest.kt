package app.metime.core.open

import app.metime.core.capture.LinkNormalizer
import app.metime.core.capture.SourceRecognizer
import app.metime.core.library.model.ContentItem
import app.metime.core.library.model.ItemState
import app.metime.core.open.sources.SourceProfiles
import app.metime.core.open.sources.SpotifyProfile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A Spotify podcast episode plays in MeTime's embed viewer through Spotify's iFrame API (tester's
 * request, 2026-12-02). Spotify's Developer Policy III.13 forbids listening statistics, so MeTime keeps
 * only the episode's place, on the device, to resume it: no events of any kind.
 */
class SpotifyProfileTest {
    private val context = OpenContext(appId = "Com.Example.MeTime")

    private fun item(
        url: String,
        state: ItemState = ItemState.Unplayed,
        progress: Long = 0,
        duration: Long? = 1_800,
    ): ContentItem {
        val recognized = SourceRecognizer.recognize(LinkNormalizer.normalize(url))
        return ContentItem(
            id = "00000000-0000-4000-8000-000000000001",
            kind = recognized.kind,
            source = recognized.source,
            url = url,
            localRef = null,
            title = "An episode",
            thumbnailUrl = null,
            durationSeconds = duration,
            state = state,
            progressSeconds = progress,
            identityKey = recognized.identityKey,
            savedAt = 0,
            createdAt = 0,
            updatedAt = 0,
        )
    }

    private val episode = "https://open.spotify.com/episode/4rOoJ6Egrf8K2IrywzwOMk?si=abc"

    private fun embed(item: ContentItem) = assertIs<ViewerPlan.Embedded>(SpotifyProfile.viewerFor(item, context))

    @Test
    fun anEpisodePlaysInSpotifysEmbed() {
        val plan = embed(item(episode))
        val html = plan.page.html
        assertTrue("https://open.spotify.com/embed/iframe-api/v1" in html, "Spotify's own script, at run time")
        assertTrue("\"spotify:episode:4rOoJ6Egrf8K2IrywzwOMk\"" in html)
        assertEquals("https://com.example.metime", plan.page.baseUrl)
        assertTrue(plan.tracksPlayback, "its place is kept to resume it")
        assertEquals(
            LinkTarget.SOURCE_APP_OR_BROWSER,
            plan.page.linkTarget,
            "links go to the Spotify app (Design: Linking)",
        )
        assertEquals("Spotify", plan.app?.name)
        assertNull(plan.page.notice)
        assertTrue(plan.page.keepsCookies, "Spotify's player keeps its own session; Erase clears it")
        assertEquals(0, plan.startAtSeconds)
    }

    /** Feature 006 (FR-043): a playlist's Previous can start the episode again, as with YouTube. */
    @Test
    fun theViewerCanStartItAgain() {
        val html = embed(item(episode)).page.html
        assertTrue("restart: function () { if (controller) { controller.seek(0); controller.resume(); } }" in html)
    }

    @Test
    fun spotifysScriptMayEvaluateCodeOnItsPageOnly() {
        // Spotify's iFrame API script calls eval: without 'unsafe-eval' the player never loads (tester's
        // report, 2026-12-02: a black screen). YouTube's and Facebook's pages keep the stricter policy.
        val html = embed(item(episode)).page.html.replace("&#39;", "'")
        val csp = Regex("script-src [^;]*").find(html)!!.value
        assertTrue("'unsafe-eval'" in csp, csp)
        assertTrue("https://embed-cdn.spotifycdn.com" in csp)
        assertFalse(
            "'unsafe-eval'" in EmbedHtml.csp(scripts = setOf("https://www.youtube.com"), frames = setOf("https:")),
        )
    }

    @Test
    fun thePageSendsNoReferrer() {
        // FR-051: a referrer naming MeTime only where a source's terms require it (YouTube's do).
        assertTrue("<meta name=\"referrer\" content=\"no-referrer\">" in embed(item(episode)).page.html)
    }

    @Test
    fun anEpisodeInProgressResumesWhereItWas() {
        val plan = embed(item(episode, ItemState.InProgress, progress = 754))
        assertEquals(754, plan.startAtSeconds)
        assertTrue("754" in plan.page.html)
        assertEquals(
            0,
            embed(item(episode, ItemState.InProgress, progress = 1_798)).startAtSeconds,
            "near the end: over",
        )
        assertEquals(0, embed(item(episode, ItemState.Finished, progress = 754)).startAtSeconds)
    }

    @Test
    fun onlyEpisodesAreEmbedded() {
        // Music plays only 30-second previews without Premium (Developer Policy IV.1): those stay on Spotify's site.
        for (url in listOf(
            "https://open.spotify.com/track/4rOoJ6Egrf8K2IrywzwOMk",
            "https://open.spotify.com/show/4rOoJ6Egrf8K2IrywzwOMk",
            "https://spotify.link/abcDEF",
        )) {
            assertIs<ViewerPlan.InAppBrowser>(SpotifyProfile.viewerFor(item(url), context), url)
        }
        assertIs<ViewerPlan.InAppBrowser>(SpotifyProfile.viewerFor(item(episode), OpenContext(" ")))
    }

    @Test
    fun hostileValuesCantBreakOutOfThePage() {
        val hostile = item(episode).copy(identityKey = "spotify:episode:x\"</script><script>alert(1)")
        val plan = SpotifyProfile.viewerFor(hostile, context)
        if (plan is ViewerPlan.Embedded) assertFalse("<script>alert" in plan.page.html)
    }

    @Test
    fun spotifyKeepsNoListeningRecordAndOthersDo() {
        assertFalse(SpotifyProfile.keepsListeningRecord, "Developer Policy III.13")
        for (profile in SourceProfiles.all - SpotifyProfile) assertTrue(profile.keepsListeningRecord, profile.key)
        assertFalse(SourceProfiles.forSource("spotify").keepsListeningRecord)
    }
}
