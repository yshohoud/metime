@file:Suppress("FunctionOnlyReturningConstant", "UnusedParameter") // Mirrors the debug variant's API.

package app.metime.android

import android.content.Context
import androidx.compose.runtime.Composable
import app.metime.android.library.BuildSamples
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
            testPictures = BuildSamples.testPictures,
        )

    /** Release: only the item's own web address (feature 002 R5). Benchmark: plus the sample pictures. */
    fun pictureComponents(context: Context): ComponentRegistry.Builder.() -> Unit =
        BuildSamples.pictureComponents(context)

    /** Release builds: the embed viewer always shows the page the core built (feature 004). */
    fun testEmbedHtml(html: String): String? = null

    /** Release builds: whether an app is installed comes only from the system (feature 004). */
    fun fakeInstalledApps(): Set<String>? = null

    /**
     * Release builds: no album covers online until MetaBrainz confirms in writing that a paid app
     * may use the Cover Art Archive (constitution 2.6.0; docs/roadmap.md): no lookup after scans and
     * no setting. Set to true once it does.
     */
    const val MUSIC_COVERS_ONLINE_ALLOWED: Boolean = false

    /** Release builds: lookups reach only public addresses (contracts/details-lookup.md). */
    const val LOOKUP_ALLOWS_LOCAL_ADDRESSES: Boolean = false

    @Composable
    fun DebugSettingsEntry() = Unit

    @Composable
    fun DebugOverlay() = Unit
}
