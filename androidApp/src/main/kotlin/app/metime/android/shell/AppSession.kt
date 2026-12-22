package app.metime.android.shell

import android.database.sqlite.SQLiteException
import android.util.Log
import app.metime.android.library.FeedReadFailure
import app.metime.android.library.LibraryState
import app.metime.android.library.PictureLoader
import app.metime.android.music.MusicScanRunner
import app.metime.android.open.OpenCoordinator
import app.metime.android.player.EpisodePlayer
import app.metime.android.playlists.PlaylistRunner
import app.metime.android.shows.AddShowRequest
import app.metime.android.shows.FeedCheckRunner
import app.metime.android.shows.OkHttpFeedFetcher
import app.metime.android.shows.ShowRoute
import app.metime.core.AppCore
import app.metime.core.StartupProgress
import app.metime.core.StartupState
import app.metime.core.feed.FeedItem
import app.metime.core.navigation.Area
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * One running [AppCore]: starts it off the main thread and exposes the result to the UI (T041).
 * Expected failures arrive as startup states; an unexpected one becomes [failed], shown as the
 * "couldn't start" screen rather than a crash (T119, Constitution XI).
 */
class AppSession(
    val core: AppCore,
    /** Library pictures for this session; shut down with it, so no download outlives it (feature 002). */
    val pictures: PictureLoader,
    private val scope: CoroutineScope,
    simulatedStartup: StartupState?,
    simulatedProgress: StartupProgress?,
    private val feedReadFailure: FeedReadFailure? = null,
    openings: ((AppCore, CoroutineScope) -> OpenCoordinator)? = null,
    /** Feature 005: what playing and checking shows need; null in tests that don't use them. */
    shows: SessionShows? = null,
    /** Feature 007: reads music folders; null where music folders are off or in tests that don't use them. */
    music: ((AppCore, CoroutineScope) -> MusicScanRunner)? = null,
) {
    private val player: (() -> EpisodePlayer)? = shows?.player

    /** This session's work; completing it lets [closeAndWait] wait for writes already queued. */
    private val sessionJob = SupervisorJob(scope.coroutineContext[Job])
    private val sessionScope = scope + sessionJob

    /** Opens items in their viewers (feature 004); null only in tests that don't open items. */
    val opening: OpenCoordinator? = openings?.invoke(core, sessionScope)

    /** Library writes and the reads that depend on them run in order on one background thread. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val libraryDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val startupState = MutableStateFlow<StartupState?>(null)
    private val failure = MutableStateFlow(false)

    /** Null until startup finishes. */
    val startup: StateFlow<StartupState?> = startupState.asStateFlow()

    /** True when startup failed unexpectedly. */
    val failed: StateFlow<Boolean> = failure.asStateFlow()

    /** Feature 005: the episode player, when this session can play. */
    val episodes: EpisodePlayer? get() = player?.invoke()

    /** Feature 005: the core's feed checks, run while MeTime is on screen (null without shows). */
    val feedChecks: FeedCheckRunner? =
        shows?.takeIf { core.supportsShows }?.let { FeedCheckRunner(core.feedChecks, it.fetcher::fetch, it.isOnline) }

    /** Feature 005: the show screen over the Library, or null. */
    val showRoute = MutableStateFlow<ShowRoute?>(null)

    /** Feature 007: the album screen over the Library, or null. */
    val albumRoute = MutableStateFlow<String?>(null)

    /** Feature 005: "Add item" is open, or null. */
    val addShow = MutableStateFlow<AddShowRequest?>(null)

    /** Feature 006: the playlist open in the Playlists tab, or null for the list. */
    val playlistRoute = MutableStateFlow<String?>(null)

    /** Feature 006: "Add to playlist" is open for this item or episode, or null. */
    val addToPlaylist = MutableStateFlow<app.metime.core.playlists.PlaylistTarget?>(null)

    /** Feature 006: short messages shown over any area ("Added to Commute"). */
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 4)

    /** Feature 006: runs the playlist playing, on screen or not (FR-047); null without playlists. */
    val playlistRunner: PlaylistRunner? =
        if (core.supportsPlaylists) PlaylistRunner(this, sessionScope) else null

    /** Feature 007: reads the music folders the user picked; null where they're off. */
    val musicScans: MusicScanRunner? = music?.takeIf { core.supportsMusicFolders }?.invoke(core, sessionScope)

    /**
     * Feature 007: plays an album in the session's scope, so its place is still saved after the
     * album's screen closes (FR-032); null without a player.
     */
    fun albumPlayback(res: android.content.res.Resources): app.metime.android.music.AlbumPlayback? =
        episodes?.let {
            app.metime.android.music
                .AlbumPlayback(it, core, sessionScope, res)
        }

    init {
        opening?.onShow = { showRoute.value = ShowRoute(it) }
    }

    /** The area on screen, published by the shell; the app records it when the user leaves (T135). */
    val shownArea = MutableStateFlow<Area?>(null)

    /** Areas the shell must switch to, for example the Library after a day away (FR-006). */
    val areaCorrections = MutableSharedFlow<Area>(extraBufferCapacity = 1)

    /** Non-null while the library is being repaired. */
    val progress: StateFlow<StartupProgress?> =
        if (simulatedProgress != null) MutableStateFlow(simulatedProgress) else core.startupProgress

    /** What the splash screen waits for. */
    val splashStage: SplashStage
        get() =
            when (startup.value) {
                null -> if (progress.value == null && !failed.value) SplashStage.Starting else SplashStage.Message
                is StartupState.MigrationFailed, is StartupState.RepairNeedsSpace -> SplashStage.Message
                else -> SplashStage.Ready
            }

    /**
     * Turning any startup failure into a state is the point here: the user sees an honest message
     * instead of a crash loop. Cancellation is rethrown.
     */
    @Suppress("TooGenericExceptionCaught")
    private val startJob: Job =
        sessionScope.launch(libraryDispatcher) {
            try {
                val real = core.start()
                if (simulatedProgress == null) startupState.value = simulatedStartup ?: real
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Log.e(TAG, "Startup failed: ${error::class.simpleName}")
                failure.value = true
            }
        }

    init {
        // After startJob, which the runner waits for.
        playlistRunner?.let { runner -> sessionScope.launch(Dispatchers.Main) { runner.start() } }
    }

    /**
     * Runs [block] on the library thread, after startup. A storage error (disk full, I/O, a
     * rejected write) is logged by type and doesn't crash the app (T120); features that save user
     * content must report their own failures (FR-026). Other errors propagate.
     */
    fun launch(block: suspend AppCore.() -> Unit): Job =
        sessionScope.launch(libraryDispatcher) {
            startJob.join()
            if (!core.isLibraryOpen) return@launch
            try {
                core.block()
            } catch (error: SQLiteException) {
                Log.w(TAG, "Library write failed: ${error::class.simpleName}")
            } catch (error: IOException) {
                Log.w(TAG, "Library write failed: ${error::class.simpleName}")
            }
        }

    /**
     * The Library's pages and scroll position, kept for the whole session so switching areas and
     * back keeps the place (FR-012). Created on first use, once the library is open.
     */
    val library: LibraryState by lazy { LibraryState(core.libraryFeed, libraryScope, feedReadFailure) }

    /**
     * Holds the Library's cached pages. Separate from [sessionScope] because paging keeps a
     * collector running for as long as the scope lives: [closeAndWait] cancels it first, otherwise
     * waiting for the session's work would never finish.
     */
    private val libraryScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Items whose shown picture was already handed over this session, so each is read once. */
    private val keepRequested =
        java.util.concurrent.ConcurrentHashMap
            .newKeySet<String>()

    /**
     * Keeps the picture just shown for [item], whose picture isn't kept yet (feature 003, FR-015b):
     * the bytes come from the picture cache, so nothing is downloaded again.
     */
    fun keepShownPicture(item: FeedItem) {
        val address = item.pictureAddress ?: return
        if (!keepRequested.add(item.id)) return
        launch {
            val bytes =
                pictures.imageLoader.diskCache?.openSnapshot(address)?.use { snapshot ->
                    okio.FileSystem.SYSTEM.read(snapshot.data) { readByteArray() }
                } ?: return@launch
            lookups.keepShownPicture(item.id, bytes)
        }
    }

    /** Waits until startup has finished. */
    suspend fun awaitStarted() = startJob.join()

    /**
     * Stops taking new work, waits for startup and every write already queued to finish, then
     * closes the core (T123), so the database is never closed under a running query.
     */
    suspend fun closeAndWait(clearPictures: Boolean = false) {
        // Cancels every picture download first, so none lands in the cache after an erase; before
        // an erase the picture cache is emptied too (contract, Erase).
        pictures.shutdown(clear = clearPictures)
        withContext(Dispatchers.Main) {
            playlistRunner?.stop()
            opening?.shutdown()
            feedChecks?.stop()
            // The episode playing keeps its place before the library closes (feature 005); with
            // nothing playing, a next episode still being looked up is dropped with this core.
            player?.invoke()?.stop()
        }
        libraryScope.cancel()
        // A cover lookup can take minutes; it is dropped rather than waited for (feature 007).
        musicScans?.stop()
        sessionJob.complete()
        sessionJob.join()
        core.shutdown()
    }

    private companion object {
        const val TAG = "MeTime"
    }
}

/** What a session needs for feature 005: the app's one player, the feed requests, and whether it's online. */
class SessionShows(
    val player: () -> EpisodePlayer,
    val fetcher: OkHttpFeedFetcher,
    val isOnline: () -> Boolean,
)
