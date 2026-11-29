package app.metime.android.shell

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

/** T122: restarting the core never blocks the UI thread and always leaves a working session. */
@RunWith(AndroidJUnit4::class)
class RestartCoreTest {
    @Before
    fun setUp() = TestApp.freshInstall()

    @After
    fun tearDown() = TestApp.freshInstall()

    @Test
    fun aFailingChangeStillInstallsAWorkingSession() =
        runBlocking {
            val app = TestApp.app
            val before = app.session.value
            val result = app.restartCore { throw IOException("simulated failure while closed") }.await()

            assertTrue("the error is returned to the caller", result is IOException)
            val after = app.session.value
            assertNotSame(before, after)
            after.awaitStarted()
            assertTrue("the new session opened the library", after.core.isLibraryOpen)
        }

    @Test
    fun restartingFromTheMainThreadReturnsImmediately() {
        val app = TestApp.app
        var elapsedMs = Long.MAX_VALUE
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val started = System.nanoTime()
            // The change sleeps; the call must not wait for it on the main thread.
            app.restartCore { Thread.sleep(SLOW_CHANGE_MS) }
            elapsedMs = (System.nanoTime() - started) / 1_000_000
        }
        assertTrue("restartCore blocked the main thread for $elapsedMs ms", elapsedMs < MAIN_THREAD_BUDGET_MS)
        runBlocking { app.session.value.awaitStarted() }
    }

    private companion object {
        const val SLOW_CHANGE_MS = 1_500L
        const val MAIN_THREAD_BUDGET_MS = 200L
    }
}
