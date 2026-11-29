package app.metime.android

import android.app.Application
import app.metime.android.shell.AppSession
import app.metime.core.AppCore
import app.metime.core.platform.AndroidDatabaseDriverFactory
import app.metime.core.platform.androidPlatformServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class MeTimeApplication : Application() {
    /** Outlives activities, so startup isn't repeated on rotation. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob())

    private lateinit var sessions: MutableStateFlow<AppSession>

    /** The current core session. Replaced by [restartCore]. */
    val session: StateFlow<AppSession> get() = sessions.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        sessions = MutableStateFlow(newSession())
    }

    /**
     * Closes the core, runs [whileClosed] (for example deleting or replacing files) and starts a
     * fresh session. Used after erasing data (US4) and by the debug menu.
     */
    fun restartCore(whileClosed: () -> Unit = {}) {
        sessions.value.close()
        whileClosed()
        sessions.value = newSession()
    }

    private fun newSession(): AppSession {
        val platform =
            androidPlatformServices(
                context = this,
                version = BuildConfig.VERSION_NAME,
                build = BuildConfig.VERSION_CODE.toString(),
                clock = BuildVariantHooks.clock(this),
                databaseDrivers = BuildVariantHooks.databaseDrivers(this, AndroidDatabaseDriverFactory(this)),
            )
        val core = AppCore(platform, BuildVariantHooks.schema(this))
        return AppSession(
            core = core,
            scope = appScope,
            simulatedStartup = BuildVariantHooks.simulatedStartup(this),
            simulatedProgress = BuildVariantHooks.simulatedProgress(this),
        )
    }
}
