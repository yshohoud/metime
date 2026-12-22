package app.metime.android.share

import android.content.Intent
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import app.metime.android.shell.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T066 (US2, SC-005): with no connection, a share is saved and confirmed straight away; its lookup
 * waits for a connection and, once there is one, the details and kept picture arrive within a
 * minute. The emulator's airplane mode is really switched, and always switched back.
 */
@RunWith(AndroidJUnit4::class)
class OfflineShareTest {
    private val site = ShareTestServer()

    @Before
    fun setUp() {
        TestApp.freshInstall()
        site.start()
    }

    @After
    fun tearDown() {
        airplaneMode(false)
        awaitConnection(true) // The next test starts online.
        site.close()
        TestApp.freshInstall()
    }

    private fun airplaneMode(on: Boolean) {
        val state = if (on) "enable" else "disable"
        InstrumentationRegistry
            .getInstrumentation()
            .uiAutomation
            .executeShellCommand("cmd connectivity airplane-mode $state")
            .close()
    }

    private fun awaitConnection(connected: Boolean) {
        val manager = TestApp.app.getSystemService(android.net.ConnectivityManager::class.java)
        val deadline = System.currentTimeMillis() + SWITCH_MILLIS
        while ((manager.activeNetwork != null) != connected && System.currentTimeMillis() < deadline) Thread.sleep(100)
        assertEquals("connected", connected, manager.activeNetwork != null)
    }

    @Test
    fun offlineTheShareIsSavedAndItsDetailsArriveWhenTheConnectionReturns() {
        airplaneMode(true)
        awaitConnection(false)

        val intent =
            Intent(TestApp.app, ShareActivity::class.java)
                .setAction(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, site.url("/article/offline"))
        val scenario = ActivityScenario.launch<ShareActivity>(intent)
        // Where playlists are on, "Saved" stays 4 s with Add to playlist (feature 006, R8).
        val card = if (TestApp.app.session.value.core.supportsPlaylists) 8_000L else 0L
        val closeBy = System.currentTimeMillis() + CONFIRM_MILLIS + card
        while (scenario.state != Lifecycle.State.DESTROYED && System.currentTimeMillis() < closeBy) Thread.sleep(20)
        assertEquals("saved and confirmed without a connection", Lifecycle.State.DESTROYED, scenario.state)
        // The share is the library's only item, so the library-wide lookup checks below are about it.
        val saved = LibraryRows.items().single()
        // Its details are still to come: no title from the page yet, and a lookup is waiting for it.
        assertTrue("no details yet", saved.title != "Why Slow Mornings Matter")
        assertTrue("a lookup is queued", LibraryRows.nextLookupDueAt() != null)

        // The lookup waits for a connection instead of running and failing. The share's lookup is
        // added after any the app's start queued (APPEND_OR_REPLACE), so there may be two, the
        // second waiting on the first: none has run, and each waits for a connection.
        val work =
            WorkManager
                .getInstance(TestApp.app)
                .getWorkInfosForUniqueWork("details-lookup-now")
                .get()
        assertTrue("a lookup is waiting", work.any { it.state == WorkInfo.State.ENQUEUED })
        for (info in work) {
            assertTrue(
                "none ran offline: ${info.state}",
                info.state in setOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED),
            )
            assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        }
        assertTrue("no request while offline", site.requests.isEmpty())
        // Offline used up no attempt: the lookup is still due now, not pushed back as a failed try would be.
        val due = LibraryRows.nextLookupDueAt()
        assertTrue(
            "still due now: $due",
            due != null &&
                due <=
                TestApp.app.session.value.core
                    .nowMillis(),
        )

        airplaneMode(false)
        awaitConnection(true)
        val picture = File(TestApp.app.filesDir, "metime/pictures/${saved.id}.jpg")
        val deadline = System.currentTimeMillis() + DETAILS_MILLIS
        var item = saved
        while ((item.title != "Why Slow Mornings Matter" || !picture.exists()) &&
            System.currentTimeMillis() < deadline
        ) {
            Thread.sleep(500)
            item = LibraryRows.items().single()
        }
        assertEquals("Why Slow Mornings Matter", item.title)
        assertTrue("the picture is kept with the item", picture.exists())
        assertEquals("still the only item", listOf(saved.id), LibraryRows.items().map { it.id })
        assertFalse("its details are done, not pending", LibraryRows.detailsStillPending(saved.id))
    }

    private companion object {
        const val CONFIRM_MILLIS = 1_000L
        const val SWITCH_MILLIS = 20_000L

        /** SC-005: within a minute of the connection returning. */
        const val DETAILS_MILLIS = 60_000L
    }
}
