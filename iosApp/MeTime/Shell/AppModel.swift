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
    private var progressTask: Task<Void, Never>?

    /// On-device logging only. Never log titles, URLs, paths, notes or account IDs (Constitution X).
    nonisolated static let log = Logger(subsystem: "com.shohoud.metime", category: "app")

    static var appGroupId: String {
        Bundle.main.object(forInfoDictionaryKey: "MeTimeAppGroup") as? String ?? "group.com.shohoud.metime"
    }

    static var storageRoot: String { IosPlatformServicesKt.iosStorageRoot(appGroupId: appGroupId) }

    init() {
        core = AppModel.makeCore()
    }

    private static func makeCore() -> AppCore {
        BuildOverrides.beforeCoreStarts(storageRoot: storageRoot)
        let info = Bundle.main.infoDictionary
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: storageRoot,
            version: info?["CFBundleShortVersionString"] as? String ?? "0",
            build: info?["CFBundleVersion"] as? String ?? "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: BuildOverrides.clockOffsetMillis),
            diagnostics: NoDiagnostics.shared
        )
        return AppCore(platform: platform, schema: DefaultLibrarySchema.shared)
    }

    /// Starts the core off the main thread, showing repair progress if a repair runs.
    func start() async {
        if let simulated = BuildOverrides.simulatedProgress {
            phase = .repairing(processed: simulated.processed, total: simulated.total)
            return
        }
        watchProgress()
        do {
            let state = try await core.start()
            progressTask?.cancel()
            if case .migrationFailed = BuildOverrides.simulatedNotice {
                phase = .migrationFailed
                return
            }
            switch onEnum(of: state) {
            case .migrationFailed:
                phase = .migrationFailed
            case .ready:
                phase = .ready(initialArea: try await core.navigation.initialArea(), notice: BuildOverrides.simulatedNotice)
            case .readyLowStorage:
                phase = .ready(initialArea: try await core.navigation.initialArea(), notice: .lowStorage)
            case .libraryRecovered(let recovered):
                phase = .ready(
                    initialArea: try await core.navigation.initialArea(),
                    notice: StartupNotice(report: recovered.report)
                )
            }
        } catch {
            AppModel.log.error("Startup failed: \(String(describing: type(of: error)), privacy: .public)")
            phase = .unexpectedError
        }
    }

    private func watchProgress() {
        progressTask = Task { [weak self, core] in
            for await progress in core.startupProgress {
                guard let progress else { continue }
                let total = progress.totalRowsEstimate.map { Int(truncating: $0) }
                self?.phase = .repairing(processed: Int(progress.rowsProcessed), total: total)
            }
        }
    }

    /// Closes the core, runs `whileClosed` (for example replacing files) and starts again.
    func restartCore(whileClosed: () -> Void = {}) async {
        progressTask?.cancel()
        core.close()
        whileClosed()
        core = AppModel.makeCore()
        phase = .loading
        await start()
    }

    func recordArea(_ area: Area) {
        Task { [core] in
            do {
                try await core.navigation.recordArea(area: area)
            } catch {
                AppModel.log.error("Couldn't record the area: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    func recordBackgrounded() {
        guard core.isLibraryOpen else { return }
        Task { [core] in
            do {
                try await core.navigation.recordBackgrounded()
            } catch {
                AppModel.log.error("Couldn't record leaving the app: \(String(describing: type(of: error)), privacy: .public)")
            }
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
