package app.metime.android.lookup

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import app.metime.android.share.LibraryRows
import app.metime.android.share.ShareTestServer
import app.metime.android.shell.TestApp
import app.metime.core.capture.SharePayload
import app.metime.core.lookup.FetchFailure
import app.metime.core.lookup.FetchResponse
import app.metime.core.lookup.LookupRequest
import app.metime.core.lookup.LookupStep
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * T033: the worker runs due lookups exactly as contracts/details-lookup.md says, keeps the picture,
 * and plans the next run for a retry (research.md R7).
 */
@RunWith(AndroidJUnit4::class)
class DetailsLookupWorkerTest {
    private val site = ShareTestServer()

    @Before
    fun setUp() {
        TestApp.freshInstall()
        site.start()
    }

    @After
    fun tearDown() {
        site.close()
        TestApp.freshInstall()
    }

    private val core get() = TestApp.app.session.value.core

    private fun runWorker(): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<DetailsLookupWorker>(TestApp.app).build().doWork() }

    private fun item() = LibraryRows.items().single()

    @Test
    fun aDueLookupFindsTheDetailsAndKeepsThePicture() {
        runBlocking { core.capture.capture(SharePayload(text = site.url("/article/a"))) }
        assertEquals(ListenableWorker.Result.success(), runWorker())
        val item = item()
        assertEquals("Why Slow Mornings Matter", item.title)
        assertEquals("nothing left to look up", null, LibraryRows.nextLookupDueAt())
        assertTrue(File(TestApp.app.filesDir, "metime/pictures/${item.id}.jpg").exists())
        val page = site.requests.first { it.url.encodedPath.startsWith("/article") }
        assertEquals(null, page.headers["Cookie"])
        assertEquals(null, page.headers["Referer"])
        assertTrue(page.headers["User-Agent"]!!.startsWith("MeTime/"))
        assertTrue(page.headers["Accept"]!!.startsWith("text/html"))
        assertTrue(site.requests.map { it.url.encodedPath }.all { it.startsWith("/article") || it == "/picture.jpg" })
        assertFalse("its details are done, not pending", LibraryRows.detailsStillPending(item.id))
    }

    @Test
    fun aFailingSiteLeavesTheItemSavedAndRetriesLater() {
        site.failPages = true
        runBlocking { core.capture.capture(SharePayload(text = site.url("/article/a"))) }
        assertEquals(ListenableWorker.Result.success(), runWorker())
        assertEquals("still saved, as shared", site.url("/article/a"), item().url)
        // The failed try counts: the lookup waits for its retry, 5 minutes out (FR-016). A lookup only
        // leased while it runs would be due 10 minutes out instead, so the wait tells the two apart.
        val due = LibraryRows.nextLookupDueAt()
        val wait = due?.minus(core.nowMillis())
        assertTrue("a retry is queued about 5 minutes out: $wait ms", wait != null && wait in 4 * 60_000L..5 * 60_000L)
        // T069: the retry is planned in the background, about 5 minutes out (FR-016).
        val later =
            androidx.work.WorkManager
                .getInstance(TestApp.app)
                .getWorkInfosForUniqueWork("details-lookup-later")
                .get()
                .last()
        assertEquals(androidx.work.WorkInfo.State.ENQUEUED, later.state)
        val delay = later.initialDelayMillis
        assertTrue("about 5 minutes ($delay ms)", delay in 4 * 60_000L..5 * 60_000L)
        assertTrue("its details are still pending", LibraryRows.detailsStillPending(item().id))
    }

    /** Batch 3 review M3: a redirect to a private address is never followed, even as an address literal. */
    @Test
    fun aRedirectToAPrivateAddressIsBlocked() {
        val fetcher = OkHttpDetailsFetcher("1", allowLocalAddresses = true)
        val request =
            LookupRequest(
                itemId = "x",
                step = LookupStep.OWN_PAGE,
                url = site.url("/to-private"),
                maxBytes = 1_000,
                accept = "text/html",
                attempt = 1,
                foundTitle = false,
                foundPicture = false,
                foundAnything = false,
                sawRetryableFailure = false,
            )
        val response = runBlocking { fetcher.fetch(request) }
        assertEquals(FetchResponse.Failure(FetchFailure.BLOCKED_REDIRECT), response)
        assertEquals(listOf("/to-private"), site.requests.map { it.url.encodedPath })
    }
}
