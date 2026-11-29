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
        /// Startup failed unexpectedly. Shown honestly rather than hidden (Constitution XI).
        case unexpectedError
    }

    private(set) var phase: Phase = .loading
    private(set) var core: AppCore
    private var overrides: SessionOverrides
    private var startTask: Task<Void, Never>?
    private var progressTask: Task<Void, Never>?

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
        let drivers: DatabaseDriverFactory =
            overrides.failStartup ? SimulatedFailureDriverFactory() : NativeDatabaseDriverFactory()
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: storageRoot,
            version: info?["CFBundleShortVersionString"] as? String ?? "0",
            build: info?["CFBundleVersion"] as? String ?? "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: overrides.clockOffsetMillis),
            diagnostics: NoDiagnostics.shared,
            databaseDrivers: drivers
        )
        return (AppCore(platform: platform, schema: DefaultLibrarySchema.shared), overrides)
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
        watchProgress(core)
        defer { progressTask?.cancel() }
        do {
            let state = try await core.start()
            progressTask?.cancel()
            if case .migrationFailed = overrides.notice {
                phase = .migrationFailed
                return
            }
            switch onEnum(of: state) {
            case .migrationFailed:
                phase = .migrationFailed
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

    private func watchProgress(_ core: AppCore) {
        progressTask?.cancel()
        progressTask = Task { [weak self] in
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
    }

    /// Waits for the current start to finish, closes the core, runs `whileClosed` (for example
    /// replacing files) and starts again.
    ///
    /// `whileClosed` runs off the main thread (it may copy or delete large files) and its error is
    /// returned. A new core is always started, even when `whileClosed` fails (T122).
    @discardableResult
    func restartCore(whileClosed: @escaping @Sendable () throws -> Void = {}) async -> Error? {
        await startTask?.value
        progressTask?.cancel()
        phase = .loading
        core.close()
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

    /// Navigation state is a convenience: if it can't be saved, the app keeps working, so the error
    /// is only logged (by type). Features that save user content report failures (FR-026).
    func recordArea(_ area: Area) {
        Task { [core] in
            do {
                try await core.navigation.recordArea(area: area)
            } catch {
                AppModel.log.error("Couldn't record the area: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    /// Records the area on screen when the app goes to the background (T124).
    func recordBackgrounded(_ area: Area) {
        guard core.isLibraryOpen else { return }
        Task { [core] in
            do {
                try await core.navigation.recordBackgrounded(current: area)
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
    case recovered(items: Int, playlists: Int, notes: Int, skipped: Int)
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
                skipped: Int(report.skipped.total)
            )
        }
    }
}
