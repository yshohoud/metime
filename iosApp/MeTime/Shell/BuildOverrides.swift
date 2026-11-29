import Foundation

/// The only place release code touches debug overrides. In release builds every value is the
/// real one and no debug code is compiled in (Constitution X).
enum BuildOverrides {
    static func beforeCoreStarts(storageRoot: String) {
        #if DEBUG
        DebugOverrides.beforeCoreStarts(storageRoot: storageRoot)
        #endif
    }

    static var clockOffsetMillis: Int64 {
        #if DEBUG
        DebugOverrides.clockOffsetMillis
        #else
        0
        #endif
    }

    static var simulateStartupFailure: Bool {
        #if DEBUG
        DebugOverrides.simulatedStartup == "couldnt-start"
        #else
        false
        #endif
    }

    static var simulatedNotice: StartupNotice? {
        #if DEBUG
        DebugOverrides.simulatedNotice
        #else
        nil
        #endif
    }

    static var simulatedProgress: (processed: Int, total: Int?)? {
        #if DEBUG
        DebugOverrides.simulatedProgress
        #else
        nil
        #endif
    }
}
