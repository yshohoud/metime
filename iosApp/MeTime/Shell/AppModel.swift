@preconcurrency import MeTimeCore
import Foundation
import Nuke
import Observation
import os
import WebKit

/// Owns the shared core and turns its startup result into what the UI shows (T046).
@MainActor
@Observable
final class AppModel {
    enum Phase: Equatable {
        case loading
        case repairing(processed: Int, total: Int?)
        case migrationFailed
        case ready(initialArea: Area, notice: StartupNotice?)
        /// The library needs a repair but the device is too full; nothing was changed (T132).
        case repairNeedsSpace(neededBytes: Int64)
        /// Startup failed unexpectedly. Shown honestly rather than hidden (Constitution XI).
        case unexpectedError
    }

    private(set) var phase: Phase = .loading
    /// True when the last erase didn't finish; the app says so until dismissed (T150).
    var eraseFailed = false
    /// Keeps the splash picture up a little after startup.
    let splash = SplashHold(seconds: BuildOverrides.splashSeconds)
    private(set) var core: AppCore
    /// Library pictures for this core session; shut down before the core closes (feature 002).
    private(set) var pictures: ImagePipeline
    /// The Library's items for this core session, once the library is open (feature 002).
    private(set) var library: LibraryFeedModel?
    private var overrides: SessionOverrides
    private var startTask: Task<Void, Never>?
    private var progressTask: Task<Void, Never>?
    private var restartTask: Task<Error?, Never>?

    /// On-device logging only. Never log titles, URLs, paths, notes or account IDs (Constitution X).
    nonisolated static let log = Logger(subsystem: "com.shohoud.metime", category: "app")

    /// What one core session is made of: the core, its overrides and its picture pipeline.
    private struct CoreSession {
        let core: AppCore
        let overrides: SessionOverrides
        let pictures: ImagePipeline
    }

    /// The running app's model, for the app delegate and background work (feature 003).
    static weak var current: AppModel?

    /// Runs this session's details lookups; set once the library is open (feature 003).
    var lookupRunner: DetailsLookupRunner?
    var feedRunner: FeedCheckRunner? // Feature 005: feed checks while the library is open.
    let player = AudioPlayerController() // Feature 005: the one player for episodes (research R9).

    /// Items whose shown picture was already handed over this session, so each is read once.
    var keepRequested = Set<String>()

    /// The next foreground run of due lookups while MeTime stays open (research.md R7).
    var nextLookupRun: Task<Void, Never>?

    /// Whether this process already observes the Share Extension's library-changed signal.
    static var observingLibraryChanges = false

    init() {
        let session = AppModel.makeCore()
        (core, overrides, pictures) = (session.core, session.overrides, session.pictures)
        AppModel.current = self
        observeLibraryChangedElsewhere()
    }

    private func useNewCore() {
        let session = AppModel.makeCore()
        (core, overrides, pictures) = (session.core, session.overrides, session.pictures)
    }

    private static func makeCore() -> CoreSession {
        let root: String
        let drivers: DatabaseDriverFactory
        let overrides: SessionOverrides
        if let appGroupRoot = storageRoot {
            BuildOverrides.beforeCoreStarts(storageRoot: appGroupRoot)
            overrides = BuildOverrides.takeOverrides()
            root = appGroupRoot
            drivers = BuildOverrides.databaseDrivers(overrides)
        } else {
            // Nothing is kept here: opening the library fails, so startup shows "MeTime couldn't start".
            log.fault("The App Group container isn't available")
            overrides = BuildOverrides.takeOverrides()
            root = FileManager.default.temporaryDirectory.appendingPathComponent("metime-no-app-group").path
            drivers = MissingAppGroupDriverFactory()
        }
        let info = Bundle.main.infoDictionary
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: root,
            version: info?["CFBundleShortVersionString"] as? String ?? "0",
            build: info?["CFBundleVersion"] as? String ?? "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: overrides.clockOffsetMillis),
            diagnostics: SentryBridge.shared,
            databaseDrivers: drivers,
            lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: true),
            keychain: Keychain()
        )
        let core = AppCore(platform: platform, schema: DefaultLibrarySchema.shared)
        overrides.applyTestAddresses(to: core)
        let imageCache = URL(fileURLWithPath: platform.locations.imageCacheDir.description())
        return CoreSession(core: core, overrides: overrides, pictures: Pictures.pipeline(cacheDirectory: imageCache))
    }

    /// Starts the core once. Every window's `.task` awaits the same start, which isn't tied to any
    /// view: closing a window mid-repair doesn't cancel it or lose the repair message (T121).
    func start() async {
        if startTask == nil {
            // Opening may migrate or repair the library in the shared App Group container: it runs
            // in a background task so leaving the app doesn't suspend it mid-write (T019). Opening
            // can't be cancelled, so running out of background time only ends the task.
            let core = core
            startTask = BackgroundWork.run("Open the library", cancelOnExpiry: false) { await self.run(core) }
        }
        await startTask?.value
    }

    private func run(_ core: AppCore) async {
        if let simulated = overrides.progress {
            phase = .repairing(processed: simulated.processed, total: simulated.total)
            return
        }
        if let needed = overrides.needsSpace {
            phase = .repairNeedsSpace(neededBytes: needed)
            return
        }
        // This run's own progress watcher: a later run never has its watcher cancelled by this one.
        let progress = watchProgress(core)
        defer { progress.cancel() }
        do {
            let state = try await core.start()
            progress.cancel()
            await openLibrary(core)
            if case .migrationFailed = overrides.notice {
                phase = .migrationFailed
                return
            }
            switch onEnum(of: state) {
            case .migrationFailed:
                phase = .migrationFailed
            case .repairNeedsSpace(let postponed):
                phase = .repairNeedsSpace(neededBytes: postponed.neededBytes)
            case .ready:
                phase = .ready(initialArea: try await core.navigation.initialArea(), notice: overrides.notice)
            case .readyLowStorage:
                phase = .ready(initialArea: try await core.navigation.initialArea(), notice: .lowStorage)
            case .libraryRecovered(let recovered):
                phase = .ready(
                    initialArea: try await core.navigation.initialArea(),
                    notice: StartupNotice(report: recovered.report)
                )
            }
        } catch is CancellationError {
            // Only a core restart cancels this; the restart starts again.
            AppModel.log.info("Startup cancelled")
        } catch {
            AppModel.log.error("Startup failed: \(String(describing: type(of: error)), privacy: .public)")
            phase = .unexpectedError
        }
    }

    /// The Library's model for this session, once the library is open (feature 002).
    private func openLibrary(_ core: AppCore) async {
        guard core.isLibraryOpen else { return }
        library = LibraryFeedModel(feed: core.libraryFeed)
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
        lookupRunner = DetailsLookupRunner(
            lookups: core.lookups,
            fetcher: URLSessionDetailsFetcher(version: version, allowLocal: BuildOverrides.lookupAllowsLocalAddresses),
            nowMillis: { core.nowMillis() }
        )
        feedRunner?.stop()
        feedRunner = FeedCheckRunner.started(for: core, version: version)
        await BuildOverrides.afterCoreStarted(core)
        ConnectionMonitor.shared.start { Task { await AppModel.current?.runDueLookups() } } // Started at launch; tests start here.
        Task { await runDueLookups() }
    }

    private func watchProgress(_ core: AppCore) -> Task<Void, Never> {
        progressTask?.cancel()
        let task = Task { [weak self] in
            for await progress in core.startupProgress {
                guard !Task.isCancelled, let self, let progress else { continue }
                // A late value must never replace a finished startup.
                switch self.phase {
                case .loading, .repairing: break
                default: continue
                }
                let total = progress.totalRowsEstimate.map { Int(truncating: $0) }
                self.phase = .repairing(processed: Int(progress.rowsProcessed), total: total)
            }
        }
        progressTask = task
        return task
    }

    /// Waits for the current start to finish, closes the core, runs `whileClosed` (for example
    /// replacing files) and starts again.
    ///
    /// `whileClosed` runs off the main thread (it may copy or delete large files) and its error is
    /// returned. A new core is always started, even when `whileClosed` fails (T122).
    ///
    /// Restarts are serialized: a second call waits for the first to finish, so two restarts never
    /// close, change files or start cores at the same time (T137). The core closes through
    /// `shutdown()`, on the library thread after queued work.
    @discardableResult
    func restartCore(whileClosed: @escaping @Sendable () throws -> Void = {}) async -> Error? {
        let previous = restartTask
        let task = Task { () -> Error? in
            _ = await previous?.value
            return await performRestart(whileClosed)
        }
        restartTask = task
        return await task.value
    }

    private func performRestart(_ whileClosed: @escaping @Sendable () throws -> Void) async -> Error? {
        await startTask?.value
        progressTask?.cancel()
        phase = .loading
        // Downloads stop before the core closes, so none outlives this session; the cache is kept.
        Pictures.stop(pictures)
        // The episode stops with its session (US1 review): its place is saved before the core closes.
        player.stop()
        library = nil
        do {
            try await core.shutdown()
        } catch {
            AppModel.log.error("Closing the core failed: \(String(describing: type(of: error)), privacy: .public)")
        }
        let failure: Error? = await Task.detached {
            do {
                try whileClosed()
                return nil
            } catch {
                return error
            }
        }.value
        useNewCore()
        startTask = nil
        await start()
        return failure
    }

    /// Erases all data (T099, FR-022) and starts a fresh core: the first-launch state. Serialized
    /// with restarts. If erasing stops partway, the next start finishes it (the erase-pending marker).
    func eraseAll() async {
        let previous = restartTask
        let task = Task { () -> Error? in
            _ = await previous?.value
            await startTask?.value
            progressTask?.cancel()
            phase = .loading
            // No download may land in the picture cache once the erase has started (FR-009a).
            await Pictures.stopAndClear(pictures)
            // Nothing erased keeps playing, on screen or on the lock screen (US1 review).
            player.stop()
            // What the YouTube player kept (cookies, storage; feature 004, research R11).
            await WKWebsiteDataStore.default().removeData(
                ofTypes: WKWebsiteDataStore.allWebsiteDataTypes(), modifiedSince: .distantPast
            )
            library = nil
            do {
                let result = try await core.eraseAll()
                if case .failed = onEnum(of: result) {
                    AppModel.log.error("Erase will finish at the next start")
                    eraseFailed = true
                }
            } catch {
                AppModel.log.error("Erase failed: \(String(describing: type(of: error)), privacy: .public)")
                eraseFailed = true
            }
            useNewCore()
            startTask = nil
            await start()
            return nil
        }
        restartTask = task
        _ = await task.value
    }

    /// Navigation state is a convenience: if it can't be saved, the app keeps working, so the error
    /// is only logged (by type). Features that save user content report failures (FR-026).
    func recordArea(_ area: Area) {
        // Read the navigation store now: after a restart the old core's getter would throw.
        guard core.isLibraryOpen else { return }
        let navigation = core.navigation
        Task {
            do {
                try await navigation.recordArea(area: area)
            } catch {
                AppModel.log.error("Couldn't record the area: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    /// Records the area on screen when the app goes to the background (T124).
    func recordBackgrounded(_ area: Area) {
        guard core.isLibraryOpen else { return }
        let navigation = core.navigation
        // A write in the shared App Group container must finish before suspension (T019).
        _ = BackgroundWork.run("Record leaving the app") {
            do {
                try await navigation.recordBackgrounded(current: area)
            } catch {
                AppModel.log.error("Couldn't record leaving the app: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    /// The area to show when the app returns to the foreground: the Library after a day away (FR-006).
    func areaOnReturn(_ area: Area) async -> Area {
        guard core.isLibraryOpen else { return area }
        do {
            return try await core.navigation.areaOnReturn(current: area)
        } catch {
            AppModel.log.error("Couldn't check the area on return: \(String(describing: type(of: error)), privacy: .public)")
            return area
        }
    }
}

/// A message to show over the main areas after startup.
enum StartupNotice: Equatable {
    case lowStorage
    case recovered(items: Int, playlists: Int, notes: Int, skipped: Int, lost: [LostKind] = [])
    case startedFresh
    case migrationFailed

    init(report: RecoveryReport) {
        if report.nothingRecovered {
            self = .startedFresh
        } else {
            self = .recovered(
                items: Int(report.recovered.items),
                playlists: Int(report.recovered.playlists),
                notes: Int(report.recovered.notes),
                skipped: Int(report.skipped.total),
                lost: LostKind.all.filter { report.incomplete.contains($0.core) }
            )
        }
    }
}

/// Content lost in numbers that couldn't be counted (T133), in the order the message lists them.
enum LostKind: Equatable, CaseIterable {
    case items, notes, playlists, history

    static let all: [LostKind] = allCases

    var core: RecoveredKind {
        switch self {
        case .items: .items
        case .notes: .notes
        case .playlists: .playlists
        case .history: .history
        }
    }
}

/// Where the library lives.
extension AppModel {
    /// The App Group from the build configuration; never a default, so a misconfigured debug build
    /// can't open the release library (feature 003 T018).
    static var appGroupId: String? {
        (Bundle.main.object(forInfoDictionaryKey: "MeTimeAppGroup") as? String).flatMap { $0.isEmpty ? nil : $0 }
    }

    /// The App Group container shared with the Share Extension, or nil when it's missing (a signing
    /// problem). Startup then fails visibly rather than using another folder (feature 003 T018).
    static var storageRoot: String? {
        appGroupId.flatMap { IosPlatformServicesKt.iosStorageRoot(appGroupId: $0) }
    }
}
