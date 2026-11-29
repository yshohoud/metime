package app.metime.android.privacy

import android.net.TrafficStats
import android.os.Process
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.metime.android.MainActivity
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** T075: with default settings, walking every screen sends nothing off the device (SC-008). */
@RunWith(AndroidJUnit4::class)
class NoNetworkTrafficTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() {
        scenario?.close()
        TestApp.freshInstall()
    }

    @Test
    fun aFullWalkSendsNothing() {
        val uid = Process.myUid()
        val before = TrafficStats.getUidTxBytes(uid)
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitUntil(
            TIMEOUT_MS,
        ) { compose.onAllNodes(hasTestTag("empty_library")).fetchSemanticsNodes().isNotEmpty() }
        for (area in listOf("playlists", "insights", "settings", "library")) {
            compose.onNodeWithTag("nav_$area").performClick()
            compose.waitForIdle()
        }
        compose.onNodeWithTag("nav_settings").performClick()
        for (tag in listOf("row_storage", "row_version", "row_support")) {
            compose.onNode(hasScrollAction()).performScrollToNode(hasTestTag(tag))
        }
        compose.onNodeWithTag("row_licenses").performClick()
        compose.waitForIdle()
        // Give anything asynchronous time to try.
        Thread.sleep(SETTLE_MS)

        // Checked even in builds with no DSN, which could never send anything (T154).
        assertFalse("the diagnostics SDK was asked to start", TestApp.app.diagnostics.wasStartRequested)
        assertEquals("bytes sent by the app", 0L, TrafficStats.getUidTxBytes(uid) - before)
    }

    private companion object {
        const val TIMEOUT_MS = 10_000L
        const val SETTLE_MS = 3_000L
    }
}
