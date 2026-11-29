import Foundation

/// What one core session uses, taken once when the core is created. Release builds always get the
/// real values; debug builds may override them for one session (T130).
struct SessionOverrides {
    var clockOffsetMillis: Int64 = 0
    var failStartup = false
    var notice: StartupNotice?
    var progress: (processed: Int, total: Int?)?
    var needsSpace: Int64?
}

/// The only place release code touches debug overrides. In release builds every value is the
/// real one and no debug code is compiled in (Constitution X).
@MainActor
enum BuildOverrides {
    static func beforeCoreStarts(storageRoot: String) {
        #if DEBUG
        DebugOverrides.beforeCoreStarts(storageRoot: storageRoot)
        #endif
    }

    static func takeOverrides() -> SessionOverrides {
        #if DEBUG
        DebugOverrides.takeOverrides()
        #else
        SessionOverrides()
        #endif
    }
}
