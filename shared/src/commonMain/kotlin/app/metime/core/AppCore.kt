package app.metime.core

import app.metime.core.library.DefaultLibrarySchema
import app.metime.core.library.LibraryConnection
import app.metime.core.library.LibraryOpener
import app.metime.core.library.LibrarySchema
import app.metime.core.navigation.NavigationStateStore
import app.metime.core.platform.PlatformServices
import app.metime.core.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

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
    private var state: StartupState? = null
    private var library: LibraryConnection? = null
    private var settingsRepository: SettingsRepository? = null
    private var navigationStore: NavigationStateStore? = null

    /** Steps run before the library opens, in order. Later features register theirs here. */
    internal val startupSteps: MutableList<StartupStep> = mutableListOf()

    /** Non-null only while a library repair runs. */
    val startupProgress: StateFlow<StartupProgress?> = progress.asStateFlow()

    /** Available once [start] returned a state with an open library (not [StartupState.MigrationFailed]). */
    val settings: SettingsRepository
        get() = checkNotNull(settingsRepository) { "The library isn't open; call start() first" }

    /** Available once the library is open, like [settings]. */
    val navigation: NavigationStateStore
        get() = checkNotNull(navigationStore) { "The library isn't open; call start() first" }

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
                ?: withContext(Dispatchers.Default + NonCancellable) { openLibrary().also { state = it } }
        }

    private fun openLibrary(): StartupState {
        startupSteps.forEach { it.run(platform) }
        return when (val result = LibraryOpener(platform, schema) { progress.value = it }.open()) {
            is LibraryOpener.Result.MigrationFailed ->
                StartupState.MigrationFailed(result.fromVersion.toInt(), result.toVersion.toInt())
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

    private fun attach(connection: LibraryConnection) {
        library = connection
        val settings = SettingsRepository(connection.database, platform.clock)
        settingsRepository = settings
        navigationStore = NavigationStateStore(settings, platform.clock)
    }

    /** How many rows each table of the open library holds (used by the debug menu and export progress). */
    @Throws(Exception::class)
    suspend fun libraryCounts(): TableCounts =
        withContext(Dispatchers.Default) {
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

    override fun close() {
        library?.close()
        library = null
        settingsRepository = null
        navigationStore = null
        state = null
    }

    private companion object {
        const val LOW_STORAGE_BYTES = 50L * 1024 * 1024
    }
}
