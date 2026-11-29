@preconcurrency import MeTimeCore
import Foundation
import Observation
import os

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
    private(set) var core: AppCore
    private var overrides: SessionOverrides
    private var startTask: Task<Void, Never>?
    private var progressTask: Task<Void, Never>?
    private var restartTask: Task<Error?, Never>?

    /// On-device logging only. Never log titles, URLs, paths, notes or account IDs (Constitution X).
    nonisolated static let log = Logger(subsystem: "com.shohoud.metime", category: "app")

    static var appGroupId: String {
        Bundle.main.object(forInfoDictionaryKey: "MeTimeAppGroup") as? String ?? "group.com.shohoud.metime"
    }

    static var storageRoot: String { IosPlatformServicesKt.iosStorageRoot(appGroupId: appGroupId) }

    init() {
        (core, overrides) = AppModel.makeCore()
    }

    private static func makeCore() -> (AppCore, SessionOverrides) {
        BuildOverrides.beforeCoreStarts(storageRoot: storageRoot)
        let overrides = BuildOverrides.takeOverrides()
        let info = Bundle.main.infoDictionary
        let drivers = BuildOverrides.databaseDrivers(overrides)
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: storageRoot,
            version: info?["CFBundleShortVersionString"] as? String ?? "0",
            build: info?["CFBundleVersion"] as? String ?? "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: overrides.clockOffsetMillis),
            diagnostics: SentryBridge.shared,
            databaseDrivers: drivers
        )
        let core = AppCore(platform: platform, schema: DefaultLibrarySchema.shared)
        core.allowsTestPictures = overrides.allowsTestPictures
        return (core, overrides)
    }

    /// Starts the core once. Every window's `.task` awaits the same start, which isn't tied to any
    /// view: closing a window mid-repair doesn't cancel it or lose the repair message (T121).
    func start() async {
        if startTask == nil {
            startTask = Task { await run(core) }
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
        (core, overrides) = AppModel.makeCore()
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
            (core, overrides) = AppModel.makeCore()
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
        Task {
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
