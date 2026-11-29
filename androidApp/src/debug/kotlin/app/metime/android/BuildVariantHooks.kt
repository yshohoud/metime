package app.metime.android

import android.content.Context
import androidx.compose.runtime.Composable
import app.metime.android.debug.DebugMenuEntry
import app.metime.android.debug.DebugResultDialog
import app.metime.android.debug.DebugSettings
import app.metime.android.debug.FailingDrivers
import app.metime.android.debug.FailingMigrationSchema
import app.metime.android.debug.SimulatedStartup
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibrarySchema
import app.metime.core.platform.Clock
import app.metime.core.platform.DatabaseDriverFactory
import kotlin.time.Duration.Companion.hours
import kotlin.time.Clock as KotlinClock

/** Debug builds: the clock, schema and startup can be overridden from the debug menu and UI tests. */
object BuildVariantHooks {
    fun clock(context: Context): Clock {
        val app = context.applicationContext
        return Clock { KotlinClock.System.now() + DebugSettings.clockOffsetHours(app).hours }
    }

    fun schema(context: Context): LibrarySchema =
        if (DebugSettings.simulateMigrationFailure(context)) FailingMigrationSchema else DefaultLibrarySchema

    /** "Couldn't start" is simulated for real: the drivers throw, so the actual failure path runs. */
    fun databaseDrivers(
        context: Context,
        real: DatabaseDriverFactory,
    ): DatabaseDriverFactory =
        if (DebugSettings.simulatedStartup(context) == SimulatedStartup.COULDNT_START) FailingDrivers else real

    fun simulatedStartup(context: Context): StartupState? =
        SimulatedStartup.state(DebugSettings.simulatedStartup(context))

    fun simulatedProgress(context: Context): StartupProgress? =
        SimulatedStartup.progress(DebugSettings.simulatedStartup(context))

    @Composable
    fun DebugSettingsEntry() = DebugMenuEntry()

    /** Shown over every screen: results of debug-menu actions. */
    @Composable
    fun DebugOverlay() = DebugResultDialog()
}
