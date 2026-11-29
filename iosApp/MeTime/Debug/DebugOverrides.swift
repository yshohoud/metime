#if DEBUG
import Foundation

/// Debug-only overrides, read from launch arguments (UI tests) or set from the debug menu (T052).
/// Launch arguments such as `-metime-simulate-startup recovered` land in UserDefaults' argument
/// domain and take precedence over values saved by the debug menu.
enum DebugOverrides {
    enum Key {
        static let reset = "metime-reset"
        static let clockOffsetHours = "metime-clock-offset-hours"
        static let simulateStartup = "metime-simulate-startup"
    }

    static let simulations = ["low-storage", "migration-failed", "repairing", "recovered", "recovered-empty", "couldnt-start"]

    private nonisolated(unsafe) static var didReset = false

    private static var defaults: UserDefaults { .standard }

    /// `-metime-reset YES` behaves like a fresh install: delete the library before the core starts.
    static func beforeCoreStarts(storageRoot: String) {
        guard defaults.bool(forKey: Key.reset), !didReset else { return }
        didReset = true
        let root = URL(fileURLWithPath: storageRoot)
        do {
            if FileManager.default.fileExists(atPath: root.path) {
                try FileManager.default.removeItem(at: root)
            }
        } catch {
            // A failed reset would run UI tests against the previous library: stop loudly.
            preconditionFailure("Debug reset failed: \(String(describing: type(of: error)))")
        }
    }

    static var clockOffsetHours: Int {
        get { defaults.integer(forKey: Key.clockOffsetHours) }
        set { defaults.set(newValue, forKey: Key.clockOffsetHours) }
    }

    static var clockOffsetMillis: Int64 { Int64(clockOffsetHours) * 3_600_000 }

    static var simulatedStartup: String? {
        get {
            let value = defaults.string(forKey: Key.simulateStartup)
            return value == "none" ? nil : value
        }
        set { defaults.set(newValue ?? "none", forKey: Key.simulateStartup) }
    }

    static var simulatedNotice: StartupNotice? {
        switch simulatedStartup {
        case "low-storage": .lowStorage
        case "migration-failed": .migrationFailed
        case "recovered": .recovered(items: 120, playlists: 3, notes: 45, skipped: 7)
        case "recovered-empty": .startedFresh
        default: nil
        }
    }

    static var simulatedProgress: (processed: Int, total: Int?)? {
        simulatedStartup == "repairing" ? (1_200, 4_000) : nil
    }
}
#endif
