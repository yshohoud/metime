package app.metime.android.shell

import androidx.test.core.app.ApplicationProvider
import app.metime.android.MeTimeApplication
import app.metime.android.debug.DebugResults
import app.metime.android.debug.DebugSettings
import java.io.File

/** Helpers that put the app into a known state before each UI test (debug builds only). */
object TestApp {
    val app: MeTimeApplication get() = ApplicationProvider.getApplicationContext()

    /** Equivalent to a fresh install: no library, no settings, no debug overrides. */
    fun freshInstall() {
        DebugSettings.reset(app)
        DebugResults.clear()
        app.restartCore { File(app.filesDir, "metime").deleteRecursively() }
    }

    fun simulateStartup(state: String?) {
        DebugSettings.setSimulatedStartup(app, state)
        app.restartCore()
    }

    fun moveClockForward(hours: Long) {
        DebugSettings.setClockOffsetHours(app, hours)
    }
}
