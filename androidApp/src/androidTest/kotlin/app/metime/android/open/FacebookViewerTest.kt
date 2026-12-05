package app.metime.android.open

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.webkit.CookieManager
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.BuildVariantHooks
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.library.model.ItemKind
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T069 (FR-030–FR-033, FR-040, research R5): the Facebook post viewer with a fake plugin page. No
 * notice and no cookies; MeTime's browser is always offered first; links go to MeTime's browser;
 * Mark as finished works; closing records estimated time on screen.
 */
@RunWith(AndroidJUnit4::class)
class FacebookViewerTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var id: String

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.openInMeTime()
        id = OpenTestItems.add("https://www.facebook.com/someone/posts/pfbid0abc", "facebook", ItemKind.Link, "A post")
        Intents.init()
        Intents
            .intending(
                hasAction(Intent.ACTION_VIEW),
            ).respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
    }

    @After
    fun tearDown() {
        Intents.release()
        BuildVariantHooks.testEmbedPage = null
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun shown(tag: String) =
        runCatching { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }.getOrDefault(false)

    private fun open() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(TIMEOUT_MS) { shown("feed_item_$id") }
        compose.onNodeWithTag("feed_item_$id").performClick()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_player") }
    }

    /** A custom tab pinned to a browser package: never an app that claims the link (FR-002, batch 4 review). */
    private fun customTabTo(url: String): Boolean =
        Intents.getIntents().any {
            it.dataString == url && it.hasExtra(CustomTabsIntent.EXTRA_SESSION_ID) && it.`package` != null
        }

    @Test
    fun aPostShowsWithNoNoticeNoCookiesAndNoBrowserButton() {
        BuildVariantHooks.testEmbedPage = FakePost.page()
        open()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_mark_finished") }
        assertFalse("no notice for Facebook", shown("viewer_notice"))
        // The viewer's own cookie manager: its throwaway profile's where the WebView has profiles.
        var accepts = true
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val cookies = if (ThrowawayProfile.supported) ThrowawayProfile.cookies() else CookieManager.getInstance()
            accepts = cookies.acceptCookie()
        }
        assertFalse("the post viewer keeps no cookies", accepts)
        assertFalse("removed from the top row (tester's decision, 2026-12-02)", shown("viewer_open_in_app_browser"))
    }

    @Test
    fun aPostThatDoesntLoadOffersMeTimesBrowser() {
        BuildVariantHooks.testEmbedPage = FakePost.page(loads = false)
        open()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_open_in_app_browser") }
        compose.onNodeWithTag("viewer_open_in_app_browser").performClick()
        compose.waitUntil(TIMEOUT_MS) { customTabTo("https://www.facebook.com/someone/posts/pfbid0abc") }
    }

    @Test
    fun aLinkInThePostOpensInMeTimesBrowser() {
        val link = "https://example.com/article-from-a-post"
        BuildVariantHooks.testEmbedPage = FakePost.page(leaveTo = link)
        open()
        compose.waitUntil(TIMEOUT_MS) { customTabTo(link) }
        assertTrue(shown("viewer_player"))
    }

    @Test
    fun markAsFinishedThenCloseRecordsTimeOnScreen() {
        BuildVariantHooks.testEmbedPage = FakePost.page()
        open()
        Thread.sleep(VIEW_MS)
        compose.onNodeWithTag("viewer_mark_finished").performClick()
        compose.waitUntil(TIMEOUT_MS) { shown("viewer_finished") }
        compose.onNodeWithTag("viewer_close").performClick()
        compose.waitUntil(TIMEOUT_MS) { "time_spent" in OpenTestItems.events(id) }
        assertTrue(OpenTestItems.state(id) == "finished")
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val VIEW_MS = 2_500L
    }
}

/** A stand-in for the Facebook plugin page: ready (or not loading) at once; optionally leaves for a link. */
object FakePost {
    fun page(
        leaveTo: String? = null,
        loads: Boolean = true,
    ): String {
        val leave = leaveTo?.let { "setTimeout(function(){ location.href = '$it'; }, 600);" } ?: ""
        val report = if (loads) "{ type: \"ready\" }" else "{ type: \"error\", kind: \"unavailable\" }"
        return """
            <!doctype html><html><body style="margin:0;background:#fff"><p>A post</p><script>
            window.metime.postMessage(JSON.stringify($report));
            window.metimePlayer = { play: function () {}, pause: function () {} };
            $leave
            </script></body></html>
            """.trimIndent()
    }
}
