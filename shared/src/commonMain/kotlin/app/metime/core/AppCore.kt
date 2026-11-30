package app.metime.core

import app.metime.core.color.CardColors
import app.metime.core.color.ContentColorEngine
import app.metime.core.diagnostics.DiagnosticsController
import app.metime.core.erase.EraseResult
import app.metime.core.erase.EraseService
import app.metime.core.export.ExportService
import app.metime.core.feed.FeedItemMapper
import app.metime.core.feed.LibraryFeed
import app.metime.core.feed.LibraryItems
import app.metime.core.feed.TestPictureAddresses
import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibraryConnection
import app.metime.core.library.LibraryOpener
import app.metime.core.library.LibrarySchema
import app.metime.core.logging.coreLog
import app.metime.core.navigation.NavigationStateStore
import app.metime.core.platform.PlatformServices
import app.metime.core.settings.SettingsRepository
import app.metime.core.storage.StorageUsageService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.IOException
import kotlin.concurrent.Volatile

/** A step run at the start of [AppCore.start], before the library opens (used by erase resume, US4). */
internal fun interface StartupStep {
    fun run(platform: PlatformServices)
}

/** Composition root of the shared core (T030, contracts/shared-core-api.md). */
class AppCore(
    private val platform: PlatformServices,
    private val schema: LibrarySchema = DefaultLibrarySchema,
) : AutoCloseable {
    private val progress = MutableStateFlow<StartupProgress?>(null)
    private val mutex = Mutex()

    /**
     * One library thread for everything that touches the database (T123): startup, settings,
     * navigation and counts run there in order, and never on the caller's thread, which on iOS is
     * the main thread. IO, because a repair can block on disk for up to 30 seconds.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val libraryDispatcher = Dispatchers.IO.limitedParallelism(1)

    @Volatile private var state: StartupState? = null

    @Volatile private var library: LibraryConnection? = null

    @Volatile private var settingsRepository: SettingsRepository? = null

    @Volatile private var navigationStore: NavigationStateStore? = null

    @Volatile private var feed: LibraryFeed? = null

    @Volatile private var itemStore: LibraryItems? = null

    /** Steps run before the library opens, in order. Later features register theirs here. */
    internal val startupSteps: MutableList<StartupStep> = mutableListOf()

    /** Non-null only while a library repair runs. */
    val startupProgress: StateFlow<StartupProgress?> = progress.asStateFlow()

    /** Colour from content (T061). Needs no library, so it's usable before [start] finishes. */
    val colors: ContentColorEngine = ContentColorEngine()

    /** How much space MeTime uses (T079). Needs no library. */
    val storage: StorageUsageService = StorageUsageService(platform)

    /** Starts and stops opt-in diagnostics to match the privacy settings (T077). */
    val diagnostics: DiagnosticsController = DiagnosticsController(platform)

    /** Card colours from pictures, worked out once each (feature 002, research.md R6). Needs no library. */
    val cardColors: CardColors = CardColors(platform.fileSystem, platform.locations.paletteCacheDir, colors)

    /**
     * Picture addresses the feed keeps as they are (bundled sample pictures, a local test server;
     * research.md R12). Only debug builds and tests set it, before [start]; release builds never do,
     * and the core knows no such address itself.
     */
    var testPictures: TestPictureAddresses? = null
        set(value) {
            // Read once when the library opens; a later change would be silently ignored.
            check(state == null) { "Set testPictures before start()" }
            field = value
        }

    /** Library export, and "export what can be read" after a failed migration or a repair (T096). */
    val export: ExportService = ExportService(platform, libraryDispatcher, { library }, { state })

    init {
        // An interrupted erase is finished before anything else opens (T097), then leftover
        // temporary exports are removed (T096).
        startupSteps += StartupStep { EraseService(it).finishPending() }
        startupSteps += StartupStep { export.removeLeftovers() }
    }

    /** Available once [start] returned a state with an open library (not [StartupState.MigrationFailed]). */
    val settings: SettingsRepository
        get() = checkNotNull(settingsRepository) { "The library isn't open; call start() first" }

    /** Available once the library is open, like [settings]. */
    val navigation: NavigationStateStore
        get() = checkNotNull(navigationStore) { "The library isn't open; call start() first" }

    /** The Library feed (feature 002). Available once the library is open, like [settings]. */
    val libraryFeed: LibraryFeed
        get() = checkNotNull(feed) { "The library isn't open; call start() first" }

    /** Adds items (debug menu and tests now, capture later). Available once the library is open. */
    val items: LibraryItems
        get() = checkNotNull(itemStore) { "The library isn't open; call start() first" }

    /** The time by the core's clock (debug builds may move it), for labels like "Saved 2 min ago". */
    fun nowMillis(): Long = platform.clock.now().toEpochMilliseconds()

    /** True once [start] opened the library (false after [StartupState.MigrationFailed]). */
    val isLibraryOpen: Boolean get() = library != null

    internal val connection: LibraryConnection
        get() = checkNotNull(library) { "The library isn't open; call start() first" }

    /**
     * Finishes pending startup steps, then opens, checks, repairs and migrates the library. Expected
     * failures are returned as states; unexpected errors propagate. Makes no network calls.
     */
    @Throws(Exception::class)
    suspend fun start(): StartupState =
        mutex.withLock {
            state
                // Opening runs to completion even if the caller is cancelled (for example an iOS
                // window closing mid-repair), and caches its result, so the next start() returns the
                // same state, including a repair report, instead of opening the library again.
                ?: withContext(libraryDispatcher + NonCancellable) { openLibrary().also { state = it } }
        }

    private fun openLibrary(): StartupState {
        startupSteps.forEach { it.run(platform) }
        return when (val result = LibraryOpener(platform, schema) { progress.value = it }.open()) {
            is LibraryOpener.Result.MigrationFailed ->
                StartupState.MigrationFailed(result.fromVersion.toInt(), result.toVersion.toInt())
            is LibraryOpener.Result.RepairNeedsSpace -> StartupState.RepairNeedsSpace(result.neededBytes)
            is LibraryOpener.Result.Recovered -> {
                attach(result.connection)
                StartupState.LibraryRecovered(result.report)
            }
            is LibraryOpener.Result.Opened -> {
                attach(result.connection)
                val free = platform.freeSpace.freeBytes(platform.locations.root)
                if (free < LOW_STORAGE_BYTES) StartupState.ReadyLowStorage(free) else StartupState.Ready
            }
        }
    }

    /** The library counts as open only once everything is attached; otherwise it's closed (T145). */
    @Suppress("TooGenericExceptionCaught") // Closes the connection, then rethrows.
    private fun attach(connection: LibraryConnection) {
        try {
            val settings = SettingsRepository(connection.database, platform.clock, libraryDispatcher)
            // A saved opt-in starts capture at launch; each change applies at once (FR-016).
            settings.onChanged = diagnostics::apply
            diagnostics.apply(settings.current.value)
            settingsRepository = settings
            navigationStore = NavigationStateStore(settings, platform.clock, libraryDispatcher)
            feed = LibraryFeed(connection, libraryDispatcher, platform.clock, FeedItemMapper(testPictures))
            itemStore = LibraryItems(connection, libraryDispatcher, platform.clock)
            library = connection
        } catch (e: Exception) {
            settingsRepository = null
            navigationStore = null
            feed = null
            itemStore = null
            connection.close()
            throw e
        }
    }

    /** How many rows each table of the open library holds (used by the debug menu and export progress). */
    @Throws(Exception::class)
    suspend fun libraryCounts(): TableCounts =
        withContext(libraryDispatcher) {
            val db = connection.database
            TableCounts(
                items =
                    db.contentItemQueries
                        .count()
                        .executeAsOne()
                        .toInt(),
                notes =
                    db.noteQueries
                        .count()
                        .executeAsOne()
                        .toInt(),
                playlists =
                    db.playlistQueries
                        .countPlaylists()
                        .executeAsOne()
                        .toInt(),
                playlistEntries =
                    db.playlistQueries
                        .countEntries()
                        .executeAsOne()
                        .toInt(),
                engagementEvents =
                    db.engagementEventQueries
                        .count()
                        .executeAsOne()
                        .toInt(),
                settings =
                    db.settingQueries
                        .count()
                        .executeAsOne()
                        .toInt(),
            )
        }

    /**
     * Closes the library after every queued library call has finished (T137): runs under the
     * start lock on the library thread, never on the caller's thread. Apps use this; [close] is
     * for tests and for code that knows nothing is in flight.
     */
    @Throws(Exception::class)
    suspend fun shutdown() =
        mutex.withLock {
            withContext(libraryDispatcher + NonCancellable) { close() }
        }

    /**
     * Erases all MeTime data on this device (T097, FR-022). The caller has already confirmed it
     * twice. Stops diagnostics and deletes queued events, closes the library, then deletes
     * everything in app storage. Afterwards call [start] again for a first-launch state.
     */
    @Throws(Exception::class)
    suspend fun eraseAll(): EraseResult =
        mutex.withLock {
            withContext(libraryDispatcher + NonCancellable) {
                diagnostics.stopAll()
                close()
                // Remembered colours go with the cache folder (FR-009a).
                cardColors.clear()
                try {
                    EraseService(platform).eraseAll()
                    EraseResult.Completed
                } catch (e: IOException) {
                    // The marker makes the next start finish the job.
                    coreLog.w { "Erase didn't finish: ${e::class.simpleName}" }
                    EraseResult.Failed(e::class.simpleName ?: "IOException")
                }
            }
        }

    override fun close() {
        library?.close()
        library = null
        settingsRepository = null
        navigationStore = null
        feed = null
        itemStore = null
        state = null
    }

    private companion object {
        const val LOW_STORAGE_BYTES = 50L * 1024 * 1024
    }
}
