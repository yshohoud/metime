package app.metime.android.shell

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import app.metime.android.MeTimeApplication
import app.metime.android.debug.DebugResults
import app.metime.android.debug.DebugSettings
import app.metime.android.debug.copySampleLibrary
import app.metime.android.debug.damagePages
import app.metime.android.debug.destroyHeader
import app.metime.android.debug.libraryFile
import kotlinx.coroutines.runBlocking
import java.io.File

/** Helpers that put the app into a known state before each UI test (debug builds only). */
object TestApp {
    val app: MeTimeApplication get() = ApplicationProvider.getApplicationContext()

    /** Equivalent to a fresh install: no library, no settings, no debug overrides. */
    fun freshInstall() {
        DebugSettings.reset(app)
        DebugResults.clear()
        // A reinstall also clears the app's scheduled work: no lookup run from an earlier test
        // (still waiting on its closed server) holds up this test's runs.
        androidx.work.WorkManager.getInstance(app).run {
            cancelAllWork().result.get()
            pruneWork().result.get()
        }
        runBlocking {
            app.restartCore { File(app.filesDir, "metime").deleteRecursively() }.await()
            app.session.value.awaitStarted()
        }
    }

    /**
     * Items open in MeTime's own viewers, not their source apps: for tests of those viewers, now
     * that "Open items in their apps" is on by default (feature 004 FR-055).
     */
    fun openInMeTime() {
        runBlocking {
            app.session.value.core.settings
                .setOpenInSourceApp(false)
        }
    }

    /** Replaces the library with the sample, then damages it ("pages" or "header"), with the core closed. */
    fun damagedSampleLibrary(kind: String) {
        runBlocking {
            app
                .restartCore {
                    copySampleLibrary(app)
                    val db = libraryFile(app)
                    if (kind == "header") destroyHeader(db) else damagePages(db)
                }.await()
        }
    }

    /** Replaces the library with the 10,000-item sample, with the core closed. */
    fun sampleLibrary() {
        runBlocking { app.restartCore { copySampleLibrary(app) }.await() }
    }

    /** Starts a new session, picking up debug settings changed since. */
    fun restart() {
        runBlocking { app.restartCore().await() }
    }

    fun simulateStartup(state: String?) {
        DebugSettings.setSimulatedStartup(app, state)
        runBlocking { app.restartCore().await() }
    }

    fun moveClockForward(hours: Long) {
        DebugSettings.setClockOffsetHours(app, hours)
    }

    /**
     * Waits for the app's "left the app" write: the process lifecycle reports stopping about 700 ms
     * after the last activity stops, then the write is queued on the session.
     */
    fun awaitBackgroundWrites() {
        Thread.sleep(PROCESS_STOP_DELAY_MS)
        runBlocking {
            app.session.value
                .launch { }
                .join()
        }
    }

    /**
     * Waits until the app is reported as in the background after the previous test closed its
     * activity (about 700 ms late). Returns at once when no activity has started.
     */
    fun awaitProcessStopped() {
        val deadline = System.currentTimeMillis() + PROCESS_STOP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            var started = false
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                started =
                    ProcessLifecycleOwner
                        .get()
                        .lifecycle.currentState
                        .isAtLeast(Lifecycle.State.STARTED)
            }
            if (!started) return
            Thread.sleep(POLL_MS)
        }
        error("The app was still in the foreground after ${PROCESS_STOP_TIMEOUT_MS} ms")
    }

    private const val PROCESS_STOP_DELAY_MS = 1_200L
    private const val PROCESS_STOP_TIMEOUT_MS = 5_000L
    private const val POLL_MS = 50L
}
