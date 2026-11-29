@file:Suppress("FunctionOnlyReturningConstant", "UnusedParameter") // Mirrors the debug variant's API.

package app.metime.android

import android.content.Context
import androidx.compose.runtime.Composable
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.platform.Clock
import coil3.ComponentRegistry
import kotlin.time.Clock as KotlinClock

/** Release builds: real clock, real schema, real drivers, no simulations, no debug menu (Constitution X). */
object BuildVariantHooks {
    fun takeOverrides(context: Context): SessionOverrides =
        SessionOverrides(
            clock = Clock { KotlinClock.System.now() },
            schema = DefaultLibrarySchema,
            databaseDrivers = { it },
            simulatedStartup = null,
            simulatedProgress = null,
        )

    /** No extra picture sources: only the item's own web address (feature 002 R5). */
    fun pictureComponents(context: Context): ComponentRegistry.Builder.() -> Unit = {}

    @Composable
    fun DebugSettingsEntry() = Unit

    @Composable
    fun DebugOverlay() = Unit
}
