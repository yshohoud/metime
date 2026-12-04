package app.metime.android.library

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import app.metime.android.MainActivity
import app.metime.android.library.SampleItemsInLibrary.id
import app.metime.android.share.LibraryRows
import app.metime.android.share.ShareActivity
import app.metime.android.share.ShareTestServer
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T073 (US3 scenario 2, FR-004, FR-013): with the Library on screen, a share (the share activity
 * over it, as in a split screen) puts the item at the top without moving what's on screen, and its
 * card fills in when the details arrive.
 */
@RunWith(AndroidJUnit4::class)
class LibraryAfterShareTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val site = ShareTestServer()
    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        site.start()
    }

    @After
    fun tearDown() {
        scenario?.close()
        site.close()
        TestApp.freshInstall()
    }

    @Test
    fun aShareGoesToTheTopWithoutMovingTheScreenAndFillsIn() {
        TestApp.sampleLibrary()
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(TIMEOUT_MS) {
            runCatching { compose.onNodeWithTag("library_feed").performScrollToKey(id(40)) }.isSuccess
        }
        compose.waitForIdle()
        val before = LibraryRows.items(TestApp.app).size

        // Shared from another app while the Library is open: the share activity sits over it.
        val share =
            Intent(TestApp.app, ShareActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, site.url("/article/mornings"))
        scenario!!.onActivity { it.startActivity(share) }
        waitUntil { LibraryRows.items(TestApp.app).size == before + 1 && mainActivityResumed() }
        Thread.sleep(SETTLE_MS)
        compose.waitForIdle()
        assertEquals("what was on screen stays", "feed_item_${id(40)}", firstVisibleTag())

        // At the top: the new item, which fills in when its details arrive.
        compose.onNodeWithTag("library_feed").performScrollToIndex(0)
        val newId = LibraryRows.items(TestApp.app).single { it.url == site.url("/article/mornings") }.id
        compose.waitUntil(TIMEOUT_MS) { firstVisibleTag() == "feed_item_$newId" }
        compose.waitUntil(DETAILS_MS) { label("feed_item_$newId").startsWith("Why Slow Mornings Matter") }
    }

    private fun mainActivityResumed(): Boolean {
        var resumed = false
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            resumed =
                ActivityLifecycleMonitorRegistry
                    .getInstance()
                    .getActivitiesInStage(Stage.RESUMED)
                    .any { it is MainActivity }
        }
        return resumed
    }

    private fun waitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MS
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(50)
        assertEquals("waited for the share", true, condition())
    }

    private fun label(tag: String): String =
        compose
            .onAllNodes(hasTestTag(tag))
            .fetchSemanticsNodes()
            .firstOrNull()
            ?.config
            ?.getOrNull(SemanticsProperties.ContentDescription)
            ?.joinToString()
            .orEmpty()

    /**
     * The topmost card that starts on screen, by test tag. The grid's top padding clears the status
     * bar, so the bottom of the card above the top one shows in that strip; it doesn't count. Cards
     * the grid has composed but not placed (prefetched or kept for reuse) report a top of 0, so they
     * don't count either.
     */
    private fun firstVisibleTag(): String? =
        compose
            .onAllNodes(
                SemanticsMatcher("card") {
                    it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("feed_item_") == true
                },
            ).fetchSemanticsNodes()
            .filter { it.layoutInfo.isPlaced && it.positionInRoot.y >= 0 } // Unclipped, unlike boundsInRoot.
            .minByOrNull { it.positionInRoot.y }
            ?.config
            ?.getOrNull(SemanticsProperties.TestTag)

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val DETAILS_MS = 20_000L
        const val SETTLE_MS = 1_000L
    }
}
