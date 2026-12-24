package app.metime.android

import android.content.Context
import androidx.compose.runtime.Composable
import app.metime.android.debug.DebugMenuEntry
import app.metime.android.debug.DebugResultDialog
import app.metime.android.debug.DebugSettings
import app.metime.android.debug.FailingDrivers
import app.metime.android.debug.FailingMigrationSchema
import app.metime.android.debug.SimulatedStartup
import app.metime.android.library.BuildSamples
import app.metime.android.library.FeedReadFailure
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.platform.Clock
import coil3.ComponentRegistry
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.hours
import kotlin.time.Clock as KotlinClock

/** Debug builds: the clock, schema and startup can be overridden from the debug menu and UI tests. */
object BuildVariantHooks {
    /**
     * The overrides for one new session. Simulations that take over the whole screen (repairing,
     * migration failed, couldn't start) and the failing-migration switch are one-shot: they are
     * cleared as soon as a session uses them, so the next launch is always normal (T130).
     */
    fun takeOverrides(context: Context): SessionOverrides {
        val app = context.applicationContext
        val simulated = DebugSettings.simulatedStartup(app)
        val failMigration = DebugSettings.simulateMigrationFailure(app)
        if (simulated in SimulatedStartup.blocking) DebugSettings.setSimulatedStartup(app, null)
        if (failMigration) DebugSettings.setSimulateMigrationFailure(app, false)
        return SessionOverrides(
            clock = Clock { KotlinClock.System.now() + DebugSettings.clockOffsetHours(app).hours },
            schema = if (failMigration) FailingMigrationSchema else DefaultLibrarySchema,
            // "Couldn't start" is simulated for real: the drivers throw, so the actual failure path runs.
            databaseDrivers = { real -> if (simulated == SimulatedStartup.COULDNT_START) FailingDrivers else real },
            simulatedStartup = SimulatedStartup.state(simulated),
            simulatedProgress = SimulatedStartup.progress(simulated),
            testPictures = BuildSamples.testPictures,
            feedReadFailure = takeFeedReadFailure(app),
        )
    }

    /** A one-shot simulated Library read failure from the debug settings, cleared once taken. */
    private fun takeFeedReadFailure(context: Context): FeedReadFailure? {
        val which = DebugSettings.simulatedFeedError(context) ?: return null
        DebugSettings.setSimulatedFeedError(context, null)
        val pending = AtomicBoolean(true)
        return FeedReadFailure { firstPage ->
            val matches = firstPage == (which == DebugSettings.FEED_ERROR_FIRST)
            if (matches && pending.compareAndSet(true, false)) throw IOException("Simulated read failure")
        }
    }

    /** Bundled sample pictures for `metime-sample:` addresses (feature 002 R12). */
    fun pictureComponents(context: Context): ComponentRegistry.Builder.() -> Unit =
        BuildSamples.pictureComponents(context)

    /** Debug builds and UI tests: packages to treat as installed, or null for the system's answer (feature 004). */
    @Volatile
    var fakeInstalledPackages: Set<String>? = null

    fun fakeInstalledApps(): Set<String>? = fakeInstalledPackages

    /** UI tests: a fake player page in place of the real one (no live YouTube in tests, Constitution IX). */
    @Volatile
    var testEmbedPage: String? = null

    @Suppress("UnusedParameter") // Mirrors the release variant's API.
    fun testEmbedHtml(html: String): String? = testEmbedPage

    /**
     * Album covers online (feature 007 research R14): the Cover Art Archive may be used in
     * development builds only until MetaBrainz confirms in writing that a paid app may use it
     * (constitution 2.6.0; docs/roadmap.md). Flip the release value once it does.
     */
    const val MUSIC_COVERS_ONLINE_ALLOWED: Boolean = true

    /** Debug builds: lookups may reach a local test server (MockWebServer) as well. */
    const val LOOKUP_ALLOWS_LOCAL_ADDRESSES: Boolean = true

    @Composable
    fun DebugSettingsEntry() = DebugMenuEntry()

    /** Shown over every screen: results of debug-menu actions. */
    @Composable
    fun DebugOverlay() = DebugResultDialog()
}
