package app.metime.android.open

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.intent.Intents
import androidx.test.espresso.intent.matcher.IntentMatchers.hasAction
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.BuildVariantHooks
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import app.metime.core.library.model.ItemKind
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * FR-055 (review): with "Open items in their apps" on, a tap opens the item in its installed app, and
 * the opening records only "opened"; an item whose app isn't installed still opens in MeTime.
 * Launches are stubbed, so no app actually opens.
 */
@RunWith(AndroidJUnit4::class)
class OpenInSourceAppTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() {
        TestApp.freshInstall()
        Intents.init()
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
        // The navigation bar, not the feed: a test may start with an empty library.
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("nav_settings")).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun turnOn() =
        runBlocking {
            val session = TestApp.app.session.value
            session.awaitStarted()
            session.core.settings.setOpenInSourceApp(true)
        }

    private fun tap(id: String): Intent {
        val before = Intents.getIntents().size
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("feed_item_$id")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("feed_item_$id").performClick()
        var intent: Intent? = null
        compose.waitUntil(TIMEOUT_MS) {
            intent =
                Intents.getIntents().drop(before).firstOrNull { hasAction(Intent.ACTION_VIEW).matches(it) }
            intent != null
        }
        return checkNotNull(intent)
    }

    @Test
    fun theSwitchIsOffByDefaultAndSaves() {
        launch()
        assertFalse(TestApp.app.session.value.core.settings.current.value.openInSourceApp)
        compose.onNodeWithTag("nav_settings").performClick()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("switch_open_in_source_app")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("switch_open_in_source_app").performScrollTo().performClick()
        compose.waitUntil(TIMEOUT_MS) { TestApp.app.session.value.core.settings.current.value.openInSourceApp }
    }

    @Test
    fun anItemOpensInItsInstalledApp() {
        val post = OpenTestItems.add("https://www.instagram.com/p/Cabc123/", source = "instagram", kind = ItemKind.Link)
        BuildVariantHooks.fakeInstalledPackages = setOf("com.instagram.android")
        turnOn()
        launch()
        val intent = tap(post)
        assertEquals("com.instagram.android", intent.`package` ?: intent.component?.packageName)
        assertFalse("not a custom tab", intent.hasExtra(CustomTabsIntent.EXTRA_SESSION_ID))
        compose.waitUntil(TIMEOUT_MS) { OpenTestItems.events(post).isNotEmpty() }
        assertEquals("opened, and no time spent", listOf("opened"), OpenTestItems.events(post))
    }

    @Test
    fun anItemWhoseAppIsntInstalledOpensInMeTime() {
        val post = OpenTestItems.add("https://www.instagram.com/p/Cabc123/", source = "instagram", kind = ItemKind.Link)
        BuildVariantHooks.fakeInstalledPackages = emptySet()
        turnOn()
        launch()
        val intent = tap(post)
        assertTrue("a custom tab", intent.hasExtra(CustomTabsIntent.EXTRA_SESSION_ID))
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
