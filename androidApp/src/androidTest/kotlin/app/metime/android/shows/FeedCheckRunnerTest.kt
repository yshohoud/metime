package app.metime.android.shows

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.core.AppCore
import app.metime.core.StartupState
import app.metime.core.platform.androidPlatformServices
import app.metime.core.shows.AddFailure
import app.metime.core.shows.AddResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * US6 review: stopping the runner mid-fetch (MeTime leaves the screen) still tells the core, so the
 * add waiting on it hears back and the next check of the same address is made.
 */
@RunWith(AndroidJUnit4::class)
class FeedCheckRunnerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "runner-test-${System.nanoTime()}")
    private val core = AppCore(androidPlatformServices(context, "test", "1", root = root, supportsShows = true))

    @After
    fun tearDown() {
        core.close()
        root.deleteRecursively()
    }

    @Test
    fun aFetchStoppedMidwayStillAnswersTheAddAndFreesTheCheck() =
        runBlocking {
            assertTrue(core.start() is StartupState.Ready)
            val fetches = AtomicInteger()
            var started = CompletableDeferred<Unit>()
            val runner =
                FeedCheckRunner(
                    core.feedChecks,
                    fetch = {
                        fetches.incrementAndGet()
                        started.complete(Unit)
                        awaitCancellation()
                    },
                    isOnline = { true },
                )
            runner.start()
            val address = "https://feeds.example.com/feed.xml"
            val add = async(Dispatchers.Default) { core.shows.add(address) }
            withTimeout(TIMEOUT_MS) { started.await() }
            runner.stop()
            assertEquals(AddResult.Failed(AddFailure.OFFLINE), withTimeout(TIMEOUT_MS) { add.await() })

            // Back on screen: the same address is fetched again, not left "in flight".
            started = CompletableDeferred()
            runner.start()
            val again = async(Dispatchers.Default) { core.shows.add(address) }
            withTimeout(TIMEOUT_MS) { started.await() }
            assertEquals(2, fetches.get())
            runner.stop()
            withTimeout(TIMEOUT_MS) { again.await() }
            Unit
        }

    private companion object {
        const val TIMEOUT_MS = 10_000L
    }
}
