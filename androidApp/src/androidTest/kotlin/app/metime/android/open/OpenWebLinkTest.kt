package app.metime.android.open

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.SystemClock
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.BuildVariantHooks
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.library.model.ItemKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T019 (FR-001, FR-005, FR-006, FR-012, SC-001): a tap opens the item in a custom tab, with
 * "Open in <app>" only when that app is installed; coming back closes the session. Launches are
 * stubbed, so no browser actually opens.
 */
@RunWith(AndroidJUnit4::class)
class OpenWebLinkTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        TestApp.openInMeTime()
        Intents.init()
        // Browser launches only: the test framework's own activities still start.
        Intents
            .intending(hasAction(Intent.ACTION_VIEW))
            .respondWith(Instrumentation.ActivityResult(Activity.RESULT_OK, null))
    }

    @After
    fun tearDown() {
        Intents.release()
        BuildVariantHooks.fakeInstalledPackages = null
        scenario?.close()
        TestApp.freshInstall()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("library_feed")).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Taps [id]'s card and returns the browser intent and how long it took to appear. */
    private fun tap(id: String): Pair<Intent, Long> {
        val before = Intents.getIntents().size
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("feed_item_$id")).fetchSemanticsNodes().isNotEmpty() }
        val start = SystemClock.elapsedRealtime()
        compose.onNodeWithTag("feed_item_$id").performClick()
        var intent: Intent? = null
        compose.waitUntil(TIMEOUT_MS) {
            intent =
                Intents.getIntents().drop(before).firstOrNull { hasAction(Intent.ACTION_VIEW).matches(it) }
            intent != null
        }
        return checkNotNull(intent) to SystemClock.elapsedRealtime() - start
    }

    @Test
    fun aTapOpensTheItemInACustomTabWithinASecond() {
        val id = OpenTestItems.add("https://example.com/article")
        launch()
        val (intent, millis) = tap(id)
        assertEquals("https://example.com/article", intent.dataString)
        assertTrue("a custom tab with a (pending) session", intent.hasExtra(CustomTabsIntent.EXTRA_SESSION_ID))
        assertTrue("on screen within 1 s (SC-001), took $millis ms", millis < 1_000)
        assertEquals(listOf("opened"), OpenTestItems.events(id))
        assertNull(
            "no app to offer for a web page",
            intent.getParcelableArrayListExtra<android.os.Bundle>(CustomTabsIntent.EXTRA_MENU_ITEMS),
        )
    }

    @Test
    fun openInTheAppIsOfferedOnlyWhenItsInstalled() {
        val post = OpenTestItems.add("https://www.instagram.com/p/Cabc123/", source = "instagram", kind = ItemKind.Link)
        launch()
        val (without, _) = tap(post)
        assertNull(without.getParcelableArrayListExtra<android.os.Bundle>(CustomTabsIntent.EXTRA_MENU_ITEMS))
        scenario?.moveToState(Lifecycle.State.CREATED)
        scenario?.moveToState(Lifecycle.State.RESUMED) // Back from the tab: its session closes.

        BuildVariantHooks.fakeInstalledPackages = setOf("com.instagram.android")
        val (with, _) = tap(post)
        val items = with.getParcelableArrayListExtra<android.os.Bundle>(CustomTabsIntent.EXTRA_MENU_ITEMS)
        assertNotNull(items)
        assertEquals("Open in Instagram", items!!.single().getString(CustomTabsIntent.KEY_MENU_ITEM_TITLE))
    }

    @Test
    fun comingBackClosesTheSessionSoTheNextTapOpensAgain() {
        val id = OpenTestItems.add("https://example.com/article")
        launch()
        tap(id)
        scenario?.moveToState(Lifecycle.State.CREATED)
        scenario?.moveToState(Lifecycle.State.RESUMED)
        tap(id)
        compose.waitUntil(TIMEOUT_MS) { OpenTestItems.events(id).count { it == "opened" } == 2 }
    }

    /** FR-003, invariant 12 (review H1): a tap that can't open says why, and the message stays. */
    @Test
    fun anAddressThatIsntAWebAddressSaysSo() {
        val id = OpenTestItems.add("https://example.com/old")
        OpenTestItems.setRawUrl(id, "ftp://example.com/file")
        launch()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("feed_item_$id")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("feed_item_$id").performClick()
        val text = TestApp.app.getString(app.metime.android.R.string.open_not_web_address)
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty() }
        Thread.sleep(MESSAGE_STAYS_MS)
        compose.onNodeWithText(text).assertIsDisplayed()
        assertTrue("nothing recorded", OpenTestItems.events(id).isEmpty())
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val MESSAGE_STAYS_MS = 1_000L
    }
}
