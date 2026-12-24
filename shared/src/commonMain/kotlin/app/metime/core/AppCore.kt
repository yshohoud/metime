package app.metime.core

import app.metime.core.capture.AddLink
import app.metime.core.capture.CaptureService
import app.metime.core.capture.DrainReport
import app.metime.core.capture.IdentityBackfill
import app.metime.core.capture.PlaylistUpgrade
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
import app.metime.core.listen.Listening
import app.metime.core.logging.coreLog
import app.metime.core.lookup.DetailsLookupService
import app.metime.core.lookup.FacebookAccessRequeue
import app.metime.core.lookup.FacebookTitleRequeue
import app.metime.core.lookup.FacebookTitleTrim
import app.metime.core.music.Music
import app.metime.core.navigation.NavigationStateStore
import app.metime.core.open.ItemOpener
import app.metime.core.open.OpenContext
import app.metime.core.open.PlayerDataExpiry
import app.metime.core.open.sources.SourceProfiles
import app.metime.core.platform.CredentialStoreUnavailable
import app.metime.core.platform.PlatformServices
import app.metime.core.platform.isSqliteBusy
import app.metime.core.platform.isStorageFailure
import app.metime.core.playlists.EntryClassifier
import app.metime.core.playlists.PlaylistPlayback
import app.metime.core.playlists.PlaylistTarget
import app.metime.core.playlists.Playlists
import app.metime.core.settings.SettingsRepository
import app.metime.core.shows.AppleLookup
import app.metime.core.shows.FeedChecks
import app.metime.core.shows.FeedUrls
import app.metime.core.shows.Shows
import app.metime.core.shows.TestFeedAddresses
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

    /** Items that kept their plain link as their identity in this start's identity backfill (research.md R9). */
    internal var identityBackfillCollisions = 0
        private set

    @Volatile private var settingsRepository: SettingsRepository? = null

    @Volatile private var navigationStore: NavigationStateStore? = null

    @Volatile private var feed: LibraryFeed? = null

    @Volatile private var itemStore: LibraryItems? = null

    @Volatile private var itemOpener: ItemOpener? = null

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

    /**
     * Feature 005: feed and episode addresses kept as given, http included, so UI tests can use a
     * local feed server. Only debug builds and tests set it; release builds never do.
     */
    var testFeedAddresses: TestFeedAddresses?
        get() = FeedUrls.testAddresses
        set(value) {
            FeedUrls.testAddresses = value
        }

    /** Feature 005: a local stand-in for Apple's podcast lookup (UI tests); debug builds and tests only. */
    var testAppleLookup: String?
        get() = AppleLookup.testBase
        set(value) {
            AppleLookup.testBase = value
        }

    /**
     * Saving shares from other apps (feature 003, contracts/capture-api.md). Usable before [start]:
     * a share arriving before the library is open waits in the inbox and is applied once it opens.
     */
    val capture: CaptureService

    /** Looking up saved items' details (feature 003, contracts/capture-api.md). Idle until the library opens. */
    val lookups: DetailsLookupService = DetailsLookupService(platform, libraryDispatcher, { library }, { testPictures })

    /** Feed requests the apps make for shows (feature 005, contracts/shows-api.md). Idle until the library opens. */
    val feedChecks: FeedChecks = FeedChecks(platform, libraryDispatcher, { library })

    /** Playing episodes in MeTime's own player (feature 005, research R8). */
    val listening: Listening =
        Listening(platform, libraryDispatcher, { library }) { settingsRepository?.current?.value?.autoPlayNext == true }

    /** Podcasts and blogs followed through their feeds (feature 005). Usable once the library is open. */
    val shows: Shows = Shows(platform, libraryDispatcher, { library }, feedChecks, listening::closeIfLive)

    /** Feature 007: music albums from folders the user picked. */
    val music: Music =
        Music(
            platform,
            libraryDispatcher,
            { library },
            autoPlayNext = { settingsRepository?.current?.value?.autoPlayNext == true },
            coversOnline = { settingsRepository?.current?.value?.musicCoversOnline == true },
        )

    /** "Add item": any link pasted in the app (feature 005 FR-010). Usable once the library is open. */
    val addLink: AddLink

    /** Whether this app offers podcasts and blogs yet (feature 005, research R15). */
    val supportsShows: Boolean get() = platform.supportsShows

    /** The one live play-through of a playlist (feature 006, research R6). */
    val playlistPlayback: PlaylistPlayback =
        PlaylistPlayback(
            platform,
            libraryDispatcher,
            { library },
            { classifier() },
        ) { settingsRepository?.current?.value?.autoPlayNext == true }

    /** Making and changing playlists (feature 006, contracts/playlists-api.md). Usable once the library is open. */
    val playlists: Playlists =
        Playlists(
            platform,
            libraryDispatcher,
            { library },
            { FeedItemMapper(testPictures, platform.locations.picturesDir) },
            { classifier() },
            playlistPlayback,
        )

    /** Whether this app offers playlists yet (feature 006: Android first, plan Complexity Tracking). */
    val supportsPlaylists: Boolean get() = platform.supportsPlaylists

    /** Whether this app offers music albums from local folders yet (feature 007, T001). */
    val supportsMusicFolders: Boolean get() = platform.supportsMusicFolders

    private val classifier: () -> EntryClassifier? = { library?.let { EntryClassifier(it, itemOpener) } }

    init {
        // Something started outside the playlist stops it at its place (FR-048); its own starts pass.
        listening.beforePlay = { playlistPlayback.startingOutside(PlaylistTarget.Episode(it)) }
        shows.beforeOpen = { playlistPlayback.startingOutside(PlaylistTarget.Episode(it)) }
        music.beforePlay = { playlistPlayback.startingOutside(PlaylistTarget.Item(it)) }
    }

    /** Library export, and "export what can be read" after a failed migration or a repair (T096). */
    val export: ExportService = ExportService(platform, libraryDispatcher, { library }, { state })

    init {
        capture = CaptureService(platform, libraryDispatcher, { library }, lookups)
        addLink = AddLink(shows, capture, platform.supportsShows)
        // An interrupted erase is finished before anything else opens (T097), then leftover
        // temporary exports are removed (T096).
        startupSteps +=
            StartupStep { platform -> platform.libraryLock.exclusive { EraseService(platform).finishPending() } }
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

    /** Opens library items (feature 004, contracts/open-api.md). Available once the library is open. */
    val opener: ItemOpener
        get() = checkNotNull(itemOpener) { "The library isn't open; call start() first" }

    /** How each source opens (feature 004, research R1): the apps' declarations tests read [SourceProfiles.apps]. */
    val sources: SourceProfiles get() = SourceProfiles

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
        // Another process (the iOS Share Extension) waits while the library is checked, repaired or migrated.
        val opened = platform.libraryLock.exclusive { LibraryOpener(platform, schema) { progress.value = it }.open() }
        if (opened is LibraryOpener.Result.Opened || opened is LibraryOpener.Result.Recovered) {
            // Open again: the Share Extension may write into it once more (T108 review).
            platform.fileSystem.delete(platform.locations.needsRepairMarker, mustExist = false)
        }
        return when (val result = opened) {
            is LibraryOpener.Result.MigrationFailed ->
                StartupState.MigrationFailed(result.fromVersion.toInt(), result.toVersion.toInt())
            is LibraryOpener.Result.RepairNeedsSpace -> StartupState.RepairNeedsSpace(result.neededBytes)
            is LibraryOpener.Result.Recovered -> {
                attach(result.connection)
                backfillIdentities(result.connection)
                expirePlayerData(result.connection)
                drainInbox()
                StartupState.LibraryRecovered(result.report)
            }
            is LibraryOpener.Result.Opened -> {
                attach(result.connection)
                backfillIdentities(result.connection)
                expirePlayerData(result.connection)
                drainInbox()
                val free = platform.freeSpace.freeBytes(platform.locations.root)
                if (free < LOW_STORAGE_BYTES) StartupState.ReadyLowStorage(free) else StartupState.Ready
            }
        }
    }

    /**
     * The first start after the upgrade refines item identities (research.md R9). A full disk, a busy
     * library or a damaged page leaves it for the next start rather than stop this one opening
     * (batch 7 review; it isn't marked done, so it runs again).
     */
    @Suppress("TooGenericExceptionCaught") // Only the named conditions are handled; the rest propagate.
    private fun backfillIdentities(connection: LibraryConnection) {
        identityBackfillCollisions =
            try {
                IdentityBackfill(connection).runIfNeeded()
            } catch (e: Exception) {
                if (!e.isStorageFailure() && !e.isSqliteBusy() && !platform.databaseDrivers.isCorruption(e)) throw e
                coreLog.w { "Identity backfill postponed (${e::class.simpleName}); it runs again next start" }
                0
            }
        runOneTimeUpgrades(connection)
    }

    /**
     * YouTube playlists saved as links become playlists, once (PlaylistUpgrade), untitled Facebook
     * posts are looked up again, once (FacebookTitleRequeue), as are Facebook items not yet known to be
     * public or embeddable (FacebookAccessRequeue), Facebook titles lose the counts before them
     * (FacebookTitleTrim), and playlists deleted over a day ago are
     * purged (feature 006). Like the backfill, a
     * full disk, a busy library or a damaged page leaves it for the next start.
     */
    @Suppress("TooGenericExceptionCaught") // Only the named conditions are handled; the rest propagate.
    private fun runOneTimeUpgrades(connection: LibraryConnection) {
        try {
            PlaylistUpgrade(connection) { platform.clock.now().toEpochMilliseconds() }.runIfNeeded()
            FacebookTitleRequeue(connection) { platform.clock.now().toEpochMilliseconds() }.runIfNeeded()
            FacebookAccessRequeue(connection) { platform.clock.now().toEpochMilliseconds() }.runIfNeeded()
            FacebookTitleTrim(connection) { platform.clock.now().toEpochMilliseconds() }.runIfNeeded()
            // Playlists deleted more than a day ago go, with their entries (feature 006, research R4).
            val purged = playlists.purgeDeleted(connection)
            if (purged > 0) coreLog.i { "Deleted playlists purged: $purged" }
        } catch (e: Exception) {
            if (!e.isStorageFailure() && !e.isSqliteBusy() && !platform.databaseDrivers.isCorruption(e)) throw e
            coreLog.w { "One-time upgrades postponed (${e::class.simpleName}); they run again next start" }
        }
    }

    /**
     * What players reported is kept at most 30 days (feature 004, research R11). A full disk, a busy
     * library or a damaged page leaves it for the next start rather than stop this one opening.
     */
    @Suppress("TooGenericExceptionCaught") // Only the named conditions are handled; the rest propagate.
    private fun expirePlayerData(connection: LibraryConnection) {
        try {
            val cleared = PlayerDataExpiry.run(connection, platform.clock.now().toEpochMilliseconds())
            if (cleared > 0) coreLog.i { "Player data expired for $cleared items" }
        } catch (e: Exception) {
            if (!e.isStorageFailure() && !e.isSqliteBusy() && !platform.databaseDrivers.isCorruption(e)) throw e
            coreLog.w { "Player data expiry postponed (${e::class.simpleName})" }
        }
    }

    /**
     * Another process changed the library (the iOS Share Extension saved a share or kept a
     * lookup's answer, research.md R11): applies any shares still waiting, then has the open
     * Library read again, since writes from another process don't reach this connection's query
     * notifications (T074, FR-013).
     */
    @Throws(Exception::class)
    suspend fun libraryChangedElsewhere() {
        val open = library ?: return
        withContext(libraryDispatcher) {
            drainInbox()
            open.driver.notifyListeners("content_item", "note") // The tables the Library reads.
        }
    }

    /** Shares that arrived while the library was closed are applied as soon as it opens (research.md R1). */
    private fun drainInbox() {
        // A drain that can't run now (the inbox can't be read) never stops the app opening (review H2).
        val report =
            try {
                capture.drainNow()
            } catch (e: IOException) {
                coreLog.w { "Waiting shares couldn't be applied yet (${e::class.simpleName}); next time" }
                return
            }
        if (report != DrainReport(0, 0, 0, 0)) {
            coreLog.i {
                "Inbox applied: ${report.applied} saved, ${report.alreadySaved} already saved, " +
                    "${report.quarantined} kept aside"
            }
        }
    }

    /** The library counts as open only once everything is attached; otherwise it's closed (T145). */
    @Suppress("TooGenericExceptionCaught") // Closes the connection, then rethrows.
    private fun attach(connection: LibraryConnection) {
        try {
            val settings = SettingsRepository(connection.database, platform.clock, libraryDispatcher)
            // A saved opt-in starts capture at launch; each change applies at once (FR-016).
            settings.onChanged = { changed ->
                diagnostics.apply(changed)
                // "Find album covers online" turned off stops the lookup at once, request and all.
                if (!changed.musicCoversOnline) music.stopCovers()
            }
            diagnostics.apply(settings.current.value)
            settingsRepository = settings
            navigationStore = NavigationStateStore(settings, platform.clock, libraryDispatcher)
            feed =
                LibraryFeed(
                    connection,
                    libraryDispatcher,
                    platform.clock,
                    FeedItemMapper(testPictures, platform.locations.picturesDir),
                )
            itemStore =
                LibraryItems(
                    connection,
                    libraryDispatcher,
                    platform.clock,
                    platform.databaseDrivers::isCorruption,
                    platform.credentials,
                )
            itemOpener =
                ItemOpener(
                    connection,
                    libraryDispatcher,
                    platform.clock,
                    OpenContext(platform.appInfo.appId),
                    platform.databaseDrivers::isCorruption,
                ).also { opener -> opener.beforeOpen = { playlistPlayback.startingOutside(PlaylistTarget.Item(it)) } }
            library = connection
        } catch (e: Exception) {
            settingsRepository = null
            navigationStore = null
            feed = null
            itemStore = null
            itemOpener = null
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
                // Items marked as deleted aren't in the Library or the export's items (FR-032, FR-036).
                items =
                    db.contentItemQueries
                        .countLive()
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
            withContext(libraryDispatcher + NonCancellable) {
                feedChecks.reset()
                close()
            }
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
                feedChecks.reset()
                close()
                forgetAllCredentials()
                // Remembered colours go with the cache folder (FR-009a).
                cardColors.clear()
                try {
                    platform.libraryLock.exclusive { EraseService(platform).eraseAll() }
                    EraseResult.Completed
                } catch (e: IOException) {
                    // The marker makes the next start finish the job.
                    coreLog.w { "Erase didn't finish: ${e::class.simpleName}" }
                    EraseResult.Failed(e::class.simpleName ?: "IOException")
                }
            }
        }

    /** Erase removes every show's username and password too (research R5). */
    private fun forgetAllCredentials() {
        try {
            platform.credentials.removeAll()
        } catch (e: CredentialStoreUnavailable) {
            coreLog.w { "Credentials not erased: ${e::class.simpleName}" }
        }
    }

    override fun close() {
        // A cover lookup going on (minutes of requests) never holds up closing or erasing (feature 007).
        music.stopCovers()
        // Sessions a viewer still holds must not write to a closed connection (batch 1 review).
        itemOpener?.closeAll()
        listening.abandon()
        playlistPlayback.abandon()
        library?.close()
        library = null
        settingsRepository = null
        navigationStore = null
        feed = null
        itemStore = null
        itemOpener = null
        state = null
    }

    private companion object {
        const val LOW_STORAGE_BYTES = 50L * 1024 * 1024
    }
}
