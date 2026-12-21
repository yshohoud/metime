package app.metime.android

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import app.metime.android.diagnostics.SentryBridge
import app.metime.android.library.Pictures
import app.metime.android.lookup.LookupScheduler
import app.metime.android.open.CustomTabsBrowser
import app.metime.android.open.ExternalApps
import app.metime.android.open.OpenCoordinator
import app.metime.android.player.EpisodePlayer
import app.metime.android.share.ShareShortcut
import app.metime.android.share.drainShares
import app.metime.android.shell.AppSession
import app.metime.android.shell.SessionShows
import app.metime.android.shell.SplashHold
import app.metime.android.shows.FeedCheckRunner
import app.metime.android.shows.OkHttpFeedFetcher
import app.metime.core.AppCore
import app.metime.core.erase.EraseResult
import app.metime.core.platform.AndroidDatabaseDriverFactory
import app.metime.core.platform.KeystoreCredentialStore
import app.metime.core.platform.androidPlatformServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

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

    /** Outlives activities, so only the first screen of a process waits. */
    val splashHold = SplashHold(SystemClock::uptimeMillis)

    /** Media3 logs playback errors with their causes (host names among them): not in release (Constitution X). */
    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    private fun quietMedia3() {
        if (!BuildConfig.DEBUG) {
            androidx.media3.common.util.Log.setLogLevel(
                androidx.media3.common.util.Log.LOG_LEVEL_OFF,
            )
        }
    }

    override fun onCreate() {
        super.onCreate()
        quietMedia3()
        sessions = MutableStateFlow(newSession())
        session = sessions.asStateFlow()
        ProcessLifecycleOwner.get().lifecycle.addObserver(AppLifecycle())
        // Off the main thread: it's a call into the system, and startup is measured (benchmark).
        appScope.launch(Dispatchers.IO) { ShareShortcut.publish(this@MeTimeApplication) }
    }

    /**
     * Leaving and returning, observed once for the whole app (T135): unlike a screen-level observer,
     * this still runs when the activity is destroyed before Android reports the app as stopped.
     */
    private inner class AppLifecycle : DefaultLifecycleObserver {
        /** True once the app has been in the background; the first start isn't a return. */
        private var hasLeft = false

        /** The session that was showing a failed start when the user left, if any. */
        private var leftWhileFailed: AppSession? = null

        override fun onStop(owner: LifecycleOwner) {
            hasLeft = true
            val current = session.value
            leftWhileFailed = current.takeIf { it.failed.value }
            val area = current.shownArea.value ?: return
            current.launch { navigation.recordBackgrounded(area) }
        }

        override fun onStart(owner: LifecycleOwner) {
            if (!hasLeft) return
            val current = session.value
            // "Try opening MeTime again" (T136): coming back to the failure the user left retries it.
            // A session that failed after the user returned shows its message first.
            val retry = leftWhileFailed === current && current.failed.value
            leftWhileFailed = null
            if (retry) {
                restartCore()
                return
            }
            // Shares that couldn't be applied when made (Queued) are applied on every return, as on
            // iOS (batch 3 review M6, invariant 6); their lookups follow.
            current.launch {
                drainShares()
                LookupScheduler.now(this@MeTimeApplication)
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

    /**
     * Erases all data (T098, FR-022) and starts a fresh session, which is the first-launch state.
     * If erasing stops partway, the new session's start finishes it (the erase-pending marker).
     */
    @Suppress("TooGenericExceptionCaught") // Recorded for the user, then rethrown.
    fun eraseAll(): Deferred<EraseResult> =
        appScope.async(Dispatchers.IO) {
            restartLock.withLock {
                restartingState.value = true
                try {
                    val old = sessions.value
                    old.closeAndWait(clearPictures = true)
                    old.core.eraseAll().also { result ->
                        if (result is EraseResult.Failed) {
                            Log.w(TAG, "Erase will finish at the next start: ${result.reason}")
                            eraseFailedState.value = true
                        }
                        // After the library, so a missing or broken WebView never stops it (batch 3 review).
                        clearWebData() // The YouTube player's cookies and storage (feature 004, research R11).
                    }
                } catch (e: Exception) {
                    // Shown to the user (T150), then rethrown into the Deferred.
                    eraseFailedState.value = true
                    throw e
                } finally {
                    sessions.value = newSession()
                    restartingState.value = false
                }
            }
        }

    /**
     * Removes what the embed viewer's web views kept (cookies, storage, cache). Skipped when the device
     * has no WebView; a WebView that can't start (being updated, disabled) is logged, and Erase goes on.
     */
    private suspend fun clearWebData() =
        withContext(Dispatchers.Main) {
            if (androidx.webkit.WebViewCompat.getCurrentWebViewPackage(this@MeTimeApplication) ==
                null
            ) {
                return@withContext
            }
            try {
                val cookies = android.webkit.CookieManager.getInstance()
                suspendCancellableCoroutine { done -> cookies.removeAllCookies { done.resume(Unit) } }
                cookies.flush()
                android.webkit.WebStorage
                    .getInstance()
                    .deleteAllData()
                app.metime.android.open.ThrowawayProfile
                    .delete()
                android.webkit.WebView(this@MeTimeApplication).apply {
                    clearCache(true)
                    destroy()
                }
            } catch (e: android.util.AndroidRuntimeException) {
                // WebView can't start right now (invariant 11: this named failure only).
                Log.w(TAG, "Web data couldn't be cleared: ${e::class.simpleName}")
            }
        }

    private val eraseFailedState = MutableStateFlow(false)

    /** True when the last erase didn't finish; the UI says so until dismissed (T150). */
    val eraseFailed: StateFlow<Boolean> = eraseFailedState.asStateFlow()

    fun dismissEraseFailure() {
        eraseFailedState.value = false
    }

    /** One bridge for the whole process: restarting the core mustn't start a second SDK. */
    val diagnostics: SentryBridge by lazy { SentryBridge(this, BuildConfig.SENTRY_DSN) }

    private fun newSession(): AppSession {
        val overrides = BuildVariantHooks.takeOverrides(this)
        val platform =
            androidPlatformServices(
                context = this,
                version = BuildConfig.VERSION_NAME,
                build = BuildConfig.VERSION_CODE.toString(),
                clock = overrides.clock,
                databaseDrivers = overrides.databaseDrivers(AndroidDatabaseDriverFactory(this)),
                diagnostics = diagnostics,
                credentials = credentials,
                // Feature 005 US6 (T090): podcasts and blogs on Android.
                supportsShows = true,
                // Feature 006 (T065): playlists on Android.
                supportsPlaylists = true,
                // Feature 007: music albums from folders, in debug builds until both apps are done (T078).
                supportsMusicFolders = BuildConfig.DEBUG,
            )
        val core = AppCore(platform, overrides.schema)
        core.testPictures = overrides.testPictures
        return AppSession(
            core = core,
            pictures =
                Pictures.loader(
                    this,
                    platform.locations.imageCacheDir,
                    BuildVariantHooks.pictureComponents(this),
                ),
            scope = appScope,
            simulatedStartup = overrides.simulatedStartup,
            simulatedProgress = overrides.simulatedProgress,
            feedReadFailure = overrides.feedReadFailure,
            openings = { core, scope -> OpenCoordinator(this, core, scope, externalApps, CustomTabsBrowser(this)) },
            music = { core, scope ->
                app.metime.android.music
                    .MusicScanRunner(this, core, scope)
            },
            shows =
                SessionShows(
                    player = { episodePlayer },
                    fetcher =
                        OkHttpFeedFetcher(
                            BuildConfig.VERSION_NAME,
                            BuildVariantHooks.LOOKUP_ALLOWS_LOCAL_ADDRESSES,
                        ),
                    isOnline = FeedCheckRunner.online(this),
                ),
        )
    }

    /** Feed sign-ins, sealed by a Keystore key, outside backups (feature 005 research R5). One for the process. */
    val credentials: KeystoreCredentialStore by lazy {
        KeystoreCredentialStore(java.io.File(noBackupFilesDir, KeystoreCredentialStore.FILE_NAME))
    }

    /** The one episode player (feature 005 T085); outlives core restarts, which stop what it plays. */
    val episodePlayer: EpisodePlayer by lazy {
        EpisodePlayer(this, { credentials }, BuildVariantHooks.LOOKUP_ALLOWS_LOCAL_ADDRESSES) {
            session.value.pictures.imageLoader
        }
    }

    /** The sources' own apps on this device (feature 004, FR-012). */
    val externalApps: ExternalApps by lazy { ExternalApps(this, BuildVariantHooks::fakeInstalledApps) }

    private companion object {
        const val TAG = "MeTime"
    }
}
