@file:Suppress("FunctionOnlyReturningConstant", "UnusedParameter") // Mirrors the debug variant's API.

package app.metime.android

import android.content.Context
import androidx.compose.runtime.Composable
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibrarySchema
import app.metime.core.platform.Clock
import app.metime.core.platform.DatabaseDriverFactory
import kotlin.time.Clock as KotlinClock

/** Release builds: real clock, real schema, no simulations, no debug menu (Constitution X). */
object BuildVariantHooks {
    fun clock(context: Context): Clock = Clock { KotlinClock.System.now() }

    fun schema(context: Context): LibrarySchema = DefaultLibrarySchema

    fun databaseDrivers(
        context: Context,
        real: DatabaseDriverFactory,
    ): DatabaseDriverFactory = real

    fun simulatedStartup(context: Context): StartupState? = null

    fun simulatedProgress(context: Context): StartupProgress? = null

    @Composable
    fun DebugSettingsEntry() = Unit

    @Composable
    fun DebugOverlay() = Unit
}
