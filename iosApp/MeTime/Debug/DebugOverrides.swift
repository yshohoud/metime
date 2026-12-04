#if DEBUG
import Foundation
@preconcurrency import MeTimeCore

/// Debug-only overrides, read from launch arguments (UI tests) or set from the debug menu (T052).
/// Launch arguments such as `-metime-simulate-startup recovered` land in UserDefaults' argument
/// domain and take precedence over values saved by the debug menu.
@MainActor
enum DebugOverrides {
    enum Key {
        static let reset = "metime-reset"
        static let clockOffsetHours = "metime-clock-offset-hours"
        static let simulateStartup = "metime-simulate-startup"
        static let loadSample = "metime-load-sample"
        static let damageLibrary = "metime-damage-library"
        static let recordNetwork = "metime-record-network"
        static let testMarkers = "metime-test-markers"
        static let pictureTestLibrary = "metime-picture-test-library"
        static let simulateFeedError = "metime-simulate-feed-error"
        static let shareLink = "metime-share-link"
        static let setAsideShare = "metime-set-aside-share"
        static let undoSeconds = "metime-undo-seconds"
    }

    struct SimulatedReadFailure: Error {}

    private static var usedFeedError = false

    /// `-metime-simulate-feed-error first|later`. With `first`, every read of the first page fails
    /// until Try again is tapped, so a reload on a change at startup can't hide the error screen.
    /// With `later`, the first read of a later page fails, once per process.
    static func simulatedFeedFailure(firstPage: Bool) throws {
        guard !usedFeedError, let which = defaults.string(forKey: Key.simulateFeedError) else { return }
        guard (which == "first") == firstPage else { return }
        if !firstPage { usedFeedError = true }
        throw SimulatedReadFailure()
    }

    /// Try again was tapped: simulated failures stop.
    static func feedRetried() {
        usedFeedError = true
    }

    /// `-metime-undo-seconds <n>`: how long the Undo capsule stays, so a UI test can audit it.
    static var undoSeconds: Double? {
        let seconds = defaults.double(forKey: Key.undoSeconds)
        return seconds > 0 ? seconds : nil
    }

    static var showsTestMarkers: Bool { defaults.bool(forKey: Key.testMarkers) }

    private static var filledPictureTestLibrary = false

    /// `-metime-picture-test-library <base address>` (feature 002 T021): fills an empty library with
    /// items whose pictures point at the UI test's local server: `<base>/ok/<n>.jpg` for 120 items,
    /// then one each of `/missing/`, `/big/` and `/slow/`. Once per process.
    static func afterCoreStarted(_ core: AppCore) async {
        await shareTestLink(core)
        guard !filledPictureTestLibrary, let base = defaults.string(forKey: Key.pictureTestLibrary) else { return }
        filledPictureTestLibrary = true
        let paths = (0..<120).map { "ok/\($0).jpg" } + ["missing/0.jpg", "big/0.jpg", "slow/0.jpg"]
        do {
            for (index, path) in paths.enumerated() {
                _ = try await core.items.add(item: NewItem(
                    kind: ItemKindVideo.shared,
                    source: "youtube",
                    url: "https://example.com/watch/\(index)",
                    title: "Picture test \(index)",
                    thumbnailUrl: "\(base)/\(path)",
                    durationSeconds: KotlinLong(value: 60)
                ))
            }
        } catch {
            preconditionFailure("Picture test library failed: \(String(describing: type(of: error)))")
        }
    }

    private static var sharedTestLink = false

    /// `-metime-share-link <address>` (feature 003 T037): saves the address as if it were shared
    /// from another app, then runs its lookup. Once per process.
    private static func shareTestLink(_ core: AppCore) async {
        guard !sharedTestLink, let link = defaults.string(forKey: Key.shareLink) else { return }
        sharedTestLink = true
        do {
            _ = try await core.capture.capture(
                payload: SharePayload(url: link, text: nil, subject: nil, reportedApp: nil, preview: nil),
                deadlineMillis: 2_000
            )
        } catch {
            preconditionFailure("Sharing the test link failed: \(String(describing: type(of: error)))")
        }
        Task { @MainActor in await AppModel.current?.runDueLookups() }
    }

    static let simulations = [
        "low-storage", "migration-failed", "repairing", "recovered", "recovered-empty", "couldnt-start", "needs-space"
    ]

    private static var didPrepare = false

    /// A blocking simulation is used once per process, even when it comes from a launch argument
    /// (which can't be cleared), so "Try again" really starts normally (T130, T136).
    private static var usedBlockingSimulation = false

    /** Simulations that take over the whole screen; they last one launch (T130). */
    static let blocking: Set<String> = ["migration-failed", "repairing", "couldnt-start", "needs-space"]

    private static var defaults: UserDefaults { .standard }

    /// Launch options for UI tests, applied once per process before the core starts:
    /// `-metime-reset YES` behaves like a fresh install; `-metime-load-sample YES` loads the
    /// 10,000-item sample library; `-metime-damage-library pages|header` really damages it, so the
    /// real repair runs (T129). A failure stops the run loudly rather than testing the wrong library.
    static func beforeCoreStarts(storageRoot: String) {
        guard !didPrepare else { return }
        didPrepare = true
        if defaults.bool(forKey: Key.recordNetwork) { NetworkRecorder.install() }
        let root = URL(fileURLWithPath: storageRoot)
        let library = root.appendingPathComponent("library.db")
        do {
            if defaults.bool(forKey: Key.reset), FileManager.default.fileExists(atPath: root.path) {
                try FileManager.default.removeItem(at: root)
            }
            if defaults.bool(forKey: Key.loadSample) { try DebugFiles.copySampleLibrary(to: library) }
            // `-metime-set-aside-share YES` (T076a): a share the inbox set aside, as after repeated failures.
            if defaults.bool(forKey: Key.setAsideShare) {
                let aside = root.appendingPathComponent("quarantine/inbox")
                try FileManager.default.createDirectory(at: aside, withIntermediateDirectories: true)
                try Data("{}".utf8).write(to: aside.appendingPathComponent("debug.json"))
            }
            switch defaults.string(forKey: Key.damageLibrary) {
            case "pages": try DebugFiles.damagePages(of: library)
            case "header": try DebugFiles.destroyHeader(of: library)
            default: break
            }
        } catch {
            preconditionFailure("Debug launch preparation failed: \(String(describing: type(of: error)))")
        }
    }

    /// The overrides for one new core. Blocking simulations are cleared once used, so the next
    /// launch is always normal (T130).
    static func takeOverrides() -> SessionOverrides {
        var simulated = simulatedStartup
        if let current = simulated, blocking.contains(current) {
            if usedBlockingSimulation {
                simulated = nil
            } else {
                usedBlockingSimulation = true
                defaults.removeObject(forKey: Key.simulateStartup)
            }
        }
        return SessionOverrides(
            clockOffsetMillis: Int64(clockOffsetHours) * 3_600_000,
            failStartup: simulated == "couldnt-start",
            notice: notice(for: simulated),
            progress: simulated == "repairing" ? (1_200, 4_000) : nil,
            needsSpace: simulated == "needs-space" ? 120 * 1_024 * 1_024 : nil,
            testPictures: DebugTestPictures()
        )
    }

    static var clockOffsetHours: Int {
        get { defaults.integer(forKey: Key.clockOffsetHours) }
        set { defaults.set(newValue, forKey: Key.clockOffsetHours) }
    }

    static var simulatedStartup: String? {
        get {
            let value = defaults.string(forKey: Key.simulateStartup)
            return value == "none" ? nil : value
        }
        set { defaults.set(newValue ?? "none", forKey: Key.simulateStartup) }
    }

    private static func notice(for simulated: String?) -> StartupNotice? {
        switch simulated {
        case "low-storage": .lowStorage
        case "migration-failed": .migrationFailed
        case "recovered": .recovered(items: 120, playlists: 3, notes: 45, skipped: 7, lost: [.notes])
        case "recovered-empty": .startedFresh
        default: nil
        }
    }
}
/// Debug builds keep the bundled sample pictures and the picture tests' local server as they are.
final class DebugTestPictures: TestPictureAddresses {
    func allows(address: String) -> Bool {
        address.wholeMatch(of: /metime-sample:\/\/p[0-9]{2}/) != nil
            || address.wholeMatch(of: /http:\/\/(127\.0\.0\.1|localhost)(:[0-9]+)?\/.*/) != nil
    }
}
#endif
