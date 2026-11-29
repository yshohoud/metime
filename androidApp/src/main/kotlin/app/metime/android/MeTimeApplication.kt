package app.metime.android

import android.app.Application
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.metime.android.shell.AppSession
import app.metime.core.AppCore
import app.metime.core.platform.AndroidDatabaseDriverFactory
import app.metime.core.platform.androidPlatformServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class MeTimeApplication : Application() {
    /** Outlives activities, so startup isn't repeated on rotation. */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob())

    private lateinit var sessions: MutableStateFlow<AppSession>
    private val restartingState = MutableStateFlow(false)
    private val restartLock = Mutex()

    /** The current core session. Replaced by [restartCore]. */
    lateinit var session: StateFlow<AppSession>
        private set

    /** True while [restartCore] is closing the old session and starting a new one. */
    val restarting: StateFlow<Boolean> = restartingState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        sessions = MutableStateFlow(newSession())
        session = sessions.asStateFlow()
        ProcessLifecycleOwner.get().lifecycle.addObserver(AppLifecycle())
    }

    /**
     * Leaving and returning, observed once for the whole app (T135): unlike a screen-level observer,
     * this still runs when the activity is destroyed before Android reports the app as stopped.
     */
    private inner class AppLifecycle : DefaultLifecycleObserver {
        /** True once the app has been in the background; the first start isn't a return. */
        private var hasLeft = false

        override fun onStop(owner: LifecycleOwner) {
            hasLeft = true
            val current = session.value
            val area = current.shownArea.value ?: return
            current.launch { navigation.recordBackgrounded(area) }
        }

        override fun onStart(owner: LifecycleOwner) {
            if (!hasLeft) return
            val current = session.value
            // "Try opening MeTime again" (T136): coming back after a failed start retries it.
            if (current.failed.value) {
                restartCore()
                return
            }
            val area = current.shownArea.value ?: return
            current.launch {
                val next = navigation.areaOnReturn(area)
                if (next != area) current.areaCorrections.emit(next)
            }
        }
    }

    /**
     * Closes the core after its in-flight work finishes, runs [whileClosed] (for example deleting or
     * replacing files) and always starts a fresh session, all off the main thread (T122). The
     * returned value completes with the error [whileClosed] threw, or null. Used after erasing data
     * (US4) and by the debug menu.
     */
    @Suppress("TooGenericExceptionCaught") // The error is returned to the caller, never swallowed.
    fun restartCore(whileClosed: () -> Unit = {}): Deferred<Throwable?> =
        appScope.async(Dispatchers.IO) {
            restartLock.withLock {
                restartingState.value = true
                var failure: Throwable? = null
                try {
                    sessions.value.closeAndWait()
                    whileClosed()
                } catch (error: Exception) {
                    Log.w(TAG, "Restart step failed: ${error::class.simpleName}")
                    failure = error
                } finally {
                    sessions.value = newSession()
                    restartingState.value = false
                }
                failure
            }
        }

    private fun newSession(): AppSession {
        val overrides = BuildVariantHooks.takeOverrides(this)
        val platform =
            androidPlatformServices(
                context = this,
                version = BuildConfig.VERSION_NAME,
                build = BuildConfig.VERSION_CODE.toString(),
                clock = overrides.clock,
                databaseDrivers = overrides.databaseDrivers(AndroidDatabaseDriverFactory(this)),
            )
        val core = AppCore(platform, overrides.schema)
        return AppSession(
            core = core,
            scope = appScope,
            simulatedStartup = overrides.simulatedStartup,
            simulatedProgress = overrides.simulatedProgress,
        )
    }

    private companion object {
        const val TAG = "MeTime"
    }
}
