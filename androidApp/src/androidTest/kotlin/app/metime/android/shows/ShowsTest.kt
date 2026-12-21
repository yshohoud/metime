package app.metime.android.shows

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.TestListenableWorkerBuilder
import app.metime.android.MainActivity
import app.metime.android.lookup.DetailsLookupWorker
import app.metime.android.share.LibraryRows
import app.metime.android.share.ShareActivity
import app.metime.android.shell.TestApp
import app.metime.android.support.FakeFeedServer
import app.metime.core.shows.TestFeedAddresses
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * T091 (spec US6, mirroring the iOS T038, T049, T056, T063 and T070): podcasts and blogs on Android
 * against [FakeFeedServer]: add and play, a private feed's sign-in, the reader, updates, and a feed
 * shared from another app. The same core gives the same results (SC-009).
 */
@RunWith(AndroidJUnit4::class)
class ShowsTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val feeds = FakeFeedServer()
    private var scenario: ActivityScenario<MainActivity>? = null
    private val core get() = TestApp.app.session.value.core

    @Before
    fun setUp() {
        TestApp.freshInstall()
        feeds.start()
        // Debug builds: the loopback server's http addresses are kept as given.
        core.testFeedAddresses =
            TestFeedAddresses { it.startsWith("http://localhost:") || it.startsWith("http://127.0.0.1:") }
        core.testAppleLookup = feeds.base
    }

    @After
    fun tearDown() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { TestApp.app.episodePlayer.stop() }
        scenario?.close()
        core.testFeedAddresses = null
        core.testAppleLookup = null
        feeds.close()
        TestApp.freshInstall()
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.awaitTag("add_show")
    }

    private fun add(
        path: String,
        signIn: Pair<String, String>? = null,
    ) {
        compose.onNodeWithTag("add_show").performClick()
        compose.awaitTag("add_show_address")
        compose.onNodeWithTag("add_show_address").performTextInput(feeds.url(path))
        if (signIn != null) {
            compose.onNodeWithTag("add_show_needs_sign_in").performClick()
            compose.onNodeWithTag("sign_in_username").performTextInput(signIn.first)
            compose.onNodeWithTag("sign_in_password").performTextInput(signIn.second)
        }
        compose.onNodeWithTag("add_show_confirm").performScrollTo().performClick()
    }

    @Test
    fun aPodcastIsAddedAndAnEpisodePlays() {
        launch()
        add("/podcast.xml")
        compose.awaitEpisode("Episode 3")
        compose.awaitNode(hasText("Fake Mornings"))
        compose.onNodeWithTag("show_back").performClick()
        // The card reads as a collection (research R12).
        compose.awaitNode(card("Podcast, Fake Mornings, 3 episodes"))

        compose.onNode(card("Fake Mornings")).performClick()
        compose.awaitEpisode("Episode 3")
        compose.onNode(episode("Episode 3")).performClick()
        compose.awaitTag("mini_player")
        compose.waitUntil(TIMEOUT_MS) { feeds.paths().any { it.startsWith("/audio/3") } }
        val audio = feeds.requests.first { it.url.encodedPath.startsWith("/audio/") }
        assertNull("no credentials to a public file", audio.headers["Authorization"])
        assertNull("no cookies (F6)", audio.headers["Cookie"])
    }

    @Test
    fun aPrivateFeedAsksToSignInAndItsFilesGetTheCredentialsOnlyAfterAChallenge() {
        launch()
        add("/private.xml")
        compose.awaitTag("add_show_message")
        compose.onNodeWithTag("sign_in_username").performTextInput(FakeFeedServer.USERNAME)
        compose.onNodeWithTag("sign_in_password").performTextInput("right")
        compose.onNodeWithTag("add_show_confirm").performScrollTo().performClick()
        compose.awaitEpisode("Episode 3")
        compose.onNode(episode("Episode 3")).performClick()
        compose.awaitTag("mini_player")
        compose.waitUntil(TIMEOUT_MS) {
            feeds.requests.any {
                it.url.encodedPath.startsWith(
                    "/private-audio/",
                ) &&
                    it.headers["Authorization"] != null
            }
        }
        val files = feeds.requests.filter { it.url.encodedPath.startsWith("/private-audio/") }
        assertNull("the first request carries nothing (R5)", files.first().headers["Authorization"])
    }

    @Test
    fun aChangedPasswordShowsSignInFailedAndCanBeUpdated() {
        launch()
        add("/private.xml", signIn = FakeFeedServer.USERNAME to "right")
        compose.awaitEpisode("Episode 3")
        feeds.password = "changed"
        compose.onNodeWithTag("episode_list").performTouchInput { swipeDown() }
        compose.awaitTag("sign_in_banner")
        compose.onNodeWithTag("show_sign_in").performClick()
        compose.onNodeWithTag("sign_in_username").performTextInput(FakeFeedServer.USERNAME)
        compose.onNodeWithTag("sign_in_password").performTextInput("changed")
        compose.onNodeWithTag("sign_in_confirm").performClick()
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("sign_in_banner")).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun aBlogsPostOpensInTheReaderAndASummaryOffersTheWeb() {
        launch()
        add("/atom.xml")
        compose.awaitEpisode("Full post")
        compose.onNode(episode("Full post")).performClick()
        compose.awaitTag("reader_web")
        assertTrue(compose.onAllNodes(hasTestTag("reader_summary")).fetchSemanticsNodes().isEmpty())
        compose.onNodeWithTag("reader_done").performClick()
        compose.onNode(episode("Summary post")).performClick()
        compose.awaitTag("reader_summary")
    }

    @Test
    fun newEpisodesComeInOnRefreshAndAFailedCheckIsSaid() {
        launch()
        add("/podcast.xml")
        compose.awaitEpisode("Episode 3")
        feeds.episodes = listOf(1, 2, 3, 4)
        compose.onNodeWithTag("episode_list").performTouchInput { swipeDown() }
        compose.awaitEpisode("Episode 4")
        feeds.unavailable = true
        compose.onNodeWithTag("episode_list").performTouchInput { swipeDown() }
        compose.awaitNode(hasText("Couldn't update", substring = true))
    }

    @Test
    fun aFeedSharedFromAnotherAppIsAShowAndAnAppleLinkIsLookedUp() {
        share(feeds.url("/feed.xml"))
        share("https://podcasts.apple.com/us/podcast/fake-mornings/id1234567890")
        launch()
        // Both are the same show: the Apple link's lookup names /feed.xml (FR-014).
        compose.awaitNode(card("Podcast, Fake Mornings, 3 episodes"))
        compose.waitUntil(TIMEOUT_MS) { feeds.paths().any { it == "/lookup" } }
        val lookup = feeds.requests.first { it.url.encodedPath == "/lookup" }
        assertNull(lookup.headers["Cookie"])
        assertNull(lookup.headers["Referer"])
        assertTrue(lookup.headers["User-Agent"].orEmpty().startsWith("MeTime/"))
        // The Apple link's show merged into the shared feed's (FR-014): one item.
        compose.waitUntil(TIMEOUT_MS) { LibraryRows.items(TestApp.app).size == 1 }
        assertEquals("Fake Mornings", LibraryRows.items(TestApp.app).single().title)
    }

    @Test
    fun aPageWithTwoFeedsAsksWhich() {
        launch()
        add("/two/")
        compose.awaitNode(hasText("Notes"))
        compose.onNode(hasText("Notes")).performClick()
        compose.awaitEpisode("Full post")
    }

    /** "Add item" takes any link (FR-012): one that isn't a show is saved to the Library. */
    @Test
    fun aLinkThatIsntAShowIsSavedToTheLibrary() {
        launch()
        add("/plain/")
        compose.awaitNode(hasText("Saved to Me Time"))
        val item = LibraryRows.items(TestApp.app).single()
        assertEquals(feeds.url("/plain/"), item.url)
        compose.awaitTag("feed_item_${item.id}")
    }

    @Test
    fun aPageWithTwoFeedsCanBeSavedInstead() {
        launch()
        add("/two/")
        compose.awaitTag("add_save_link")
        compose.onNodeWithTag("add_save_link").performScrollTo().performClick()
        compose.awaitNode(hasText("Saved to Me Time"))
        assertEquals(feeds.url("/two/"), LibraryRows.items(TestApp.app).single().url)
    }

    @Test
    fun anEpisodeIsMarkedFinishedAndTheShowAllSeen() {
        launch()
        add("/podcast.xml")
        compose.awaitEpisode("Episode 2")
        compose.onNode(episode("Episode 2")).performTouchInput { longClick() }
        compose.onNodeWithTag("episode_mark").performClick()
        compose.awaitNode(episode("Episode 2, ") and descriptionHas("Finished"))
        compose.onNodeWithTag("show_back").performClick()
        // The first fill makes only the newest new (R7): the card says "1 new" until all are seen.
        compose.awaitNode(card("1 new"))
        val id = LibraryRows.items(TestApp.app).single().id
        compose.onNodeWithTag("feed_item_$id").performTouchInput { longClick() }
        compose.onNodeWithTag("menu_mark_all_seen").performClick()
        compose.waitUntil(TIMEOUT_MS) { compose.onAllNodes(card("1 new")).fetchSemanticsNodes().isEmpty() }
    }

    /** Play next automatically (on by default): an episode that ends is followed by the next newer one. */
    @Test
    fun anEpisodeThatEndsIsFollowedByTheNextNewer() {
        playEpisode2ToItsEnd()
        compose.waitUntil(TIMEOUT_MS) {
            TestApp.app.episodePlayer.current.value
                ?.title == "Episode 3"
        }
    }

    /** Play next automatically, off in Settings: playing stops when the episode ends. */
    @Test
    fun withAutoPlayOffPlayingStopsAtTheEnd() {
        runBlocking { core.settings.setAutoPlayNext(false) }
        playEpisode2ToItsEnd()
        compose.waitUntil(TIMEOUT_MS) { TestApp.app.episodePlayer.current.value == null }
        Thread.sleep(SETTLE_MS)
        assertNull("nothing follows", TestApp.app.episodePlayer.current.value)
    }

    private fun playEpisode2ToItsEnd() {
        launch()
        add("/podcast.xml")
        compose.awaitEpisode("Episode 2")
        compose.onNode(episode("Episode 2")).performClick()
        compose.waitUntil(TIMEOUT_MS) {
            TestApp.app.episodePlayer.isPlaying.value &&
                TestApp.app.episodePlayer.duration.value != null
        }
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            TestApp.app.episodePlayer.seek(
                NEAR_THE_END_SECONDS,
            )
        }
    }

    /** Scenario 5.3 (T089): a saved page that announces a feed offers to follow it from its card. */
    @Test
    fun aSavedPageIsFollowedFromItsCard() {
        share(feeds.url("/blog/"))
        runBlocking { TestListenableWorkerBuilder<DetailsLookupWorker>(TestApp.app).build().doWork() }
        launch()
        val page = LibraryRows.items(TestApp.app).single().id
        compose.awaitTag("feed_item_$page")
        compose.onNodeWithTag("feed_item_$page").performTouchInput { longClick() }
        compose.onNodeWithTag("menu_follow").performClick()
        compose.awaitEpisode("Episode 3")
        compose.waitUntil(TIMEOUT_MS) { LibraryRows.items(TestApp.app).size == 2 }
    }

    private fun share(text: String) {
        val intent =
            Intent(TestApp.app, ShareActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, text)
        ActivityScenario.launch<ShareActivity>(intent).use {
            compose.waitUntil(TIMEOUT_MS) { it.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
        }
    }

    private companion object {
        const val TIMEOUT_MS = 20_000L
        const val NEAR_THE_END_SECONDS = 57.0
        const val SETTLE_MS = 2_000L
    }
}

private fun ComposeTestRule.awaitTag(tag: String) =
    waitUntil(20_000L) { onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

private fun ComposeTestRule.awaitEpisode(title: String) = awaitNode(episode(title))

/** A card or an episode: one node with its whole description (FR-017). */
private fun tagged(
    prefix: String,
    description: String,
) = SemanticsMatcher("$prefix… with \"$description\"") { node ->
    node.config.getOrNull(SemanticsProperties.TestTag)?.let { it.startsWith(prefix) && it != "episode_list" } == true &&
        node.config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .any { description in it }
}

private fun card(description: String) = tagged("feed_item_", description)

private fun descriptionHas(text: String) =
    SemanticsMatcher("description has \"$text\"") { node ->
        node.config
            .getOrNull(SemanticsProperties.ContentDescription)
            .orEmpty()
            .any { text in it }
    }

private fun episode(title: String) = tagged("episode_", title)

private fun ComposeTestRule.awaitNode(matcher: SemanticsMatcher) =
    waitUntil(20_000L) { onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
