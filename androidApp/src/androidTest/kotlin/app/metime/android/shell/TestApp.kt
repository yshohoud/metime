package app.metime.android.shell

import androidx.test.core.app.ApplicationProvider
import app.metime.android.MeTimeApplication
import app.metime.android.debug.DebugResults
import app.metime.android.debug.DebugSettings
import kotlinx.coroutines.runBlocking
import java.io.File

/** Helpers that put the app into a known state before each UI test (debug builds only). */
object TestApp {
    val app: MeTimeApplication get() = ApplicationProvider.getApplicationContext()

    /** Equivalent to a fresh install: no library, no settings, no debug overrides. */
    fun freshInstall() {
        DebugSettings.reset(app)
        DebugResults.clear()
        runBlocking {
            app.restartCore { File(app.filesDir, "metime").deleteRecursively() }.await()
            app.session.value.awaitStarted()
        }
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

    private const val PROCESS_STOP_DELAY_MS = 1_200L
}
