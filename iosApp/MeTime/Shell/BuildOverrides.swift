@preconcurrency import MeTimeCore
import Foundation
import Nuke

/// What one core session uses, taken once when the core is created. Release builds always get the
/// real values; debug builds may override them for one session (T130).
struct SessionOverrides {
    var clockOffsetMillis: Int64 = 0
    var failStartup = false
    var notice: StartupNotice?
    var progress: (processed: Int, total: Int?)?
    var needsSpace: Int64?
    /// Debug builds: picture addresses the feed keeps as they are (feature 002 R12). Nil in release.
    var testPictures: (any TestPictureAddresses)?
    /// Debug builds: feed and episode addresses kept as given, for the UI tests' feed server. Nil in release.
    var testFeedAddresses: (any TestFeedAddresses)?
    /// Debug builds: the UI tests' stand-in for Apple's podcast lookup. Nil in release.
    var testAppleLookup: String?

    /// Hands the core the addresses it keeps as given (nil in release), before it starts.
    func applyTestAddresses(to core: AppCore) {
        core.testPictures = testPictures
        core.testFeedAddresses = testFeedAddresses
        core.testAppleLookup = testAppleLookup
    }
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

    /// UI tests: a fake player page in place of the real one (no live YouTube in tests); nil in release.
    static var testEmbedHtml: String? {
        #if DEBUG
        DebugOverrides.testEmbedHtml
        #else
        nil
        #endif
    }

    /// UI tests: the app ids (`ExternalApp.id`) to treat as installed; nil in release builds (feature 004).
    static var fakeInstalledApps: Set<String>? {
        #if DEBUG
        DebugOverrides.fakeInstalledApps
        #else
        nil
        #endif
    }

    /// The database drivers for one session: always the real ones in release builds (T141).
    static func databaseDrivers(_ overrides: SessionOverrides) -> DatabaseDriverFactory {
        #if DEBUG
        if overrides.failStartup { return FailingDatabaseDriverFactory() }
        return NativeDatabaseDriverFactory()
        #else
        return NativeDatabaseDriverFactory()
        #endif
    }

    /// The Library's picture loader: debug builds add the bundled sample pictures (feature 002 R12).
    nonisolated static func pictureLoader(wrapping loader: DataLoading) -> DataLoading {
        #if DEBUG
        SamplePictureLoader(wrapping: loader)
        #else
        loader
        #endif
    }

    /// Debug builds: details lookups may reach a local test server over http too (feature 003).
    nonisolated static var lookupAllowsLocalAddresses: Bool {
        #if DEBUG
        true
        #else
        false
        #endif
    }

    /// Debug builds with `-metime-record-network`: the recorder sees the picture session too.
    nonisolated static var recordingProtocols: [AnyClass] {
        #if DEBUG
        NetworkRecorder.isInstalled ? [NetworkRecorder.self] : []
        #else
        []
        #endif
    }

    /// Debug builds with `-metime-simulate-feed-error first|later`: Library reads fail, so the
    /// error screen and banner can be tested (feature 002 T037). Never in release.
    static func simulatedFeedFailure(firstPage: Bool) throws {
        #if DEBUG
        try DebugOverrides.simulatedFeedFailure(firstPage: firstPage)
        #endif
    }

    /// Try again was tapped: debug builds stop simulating read failures.
    static func feedRetried() {
        #if DEBUG
        DebugOverrides.feedRetried()
        #endif
    }

    /// Debug builds with `-metime-undo-seconds <n>`: how long the Undo capsule stays. Nil in release.
    static var undoSeconds: Double? {
        #if DEBUG
        DebugOverrides.undoSeconds
        #else
        nil
        #endif
    }

    /// How long the splash picture stays after startup; UI tests skip it (`-metime-skip-splash-hold`).
    static var splashSeconds: Double {
        #if DEBUG
        DebugOverrides.skipsSplashHold ? 0 : SplashHold.seconds
        #else
        SplashHold.seconds
        #endif
    }

    /// Runs once the core has started: debug builds may fill the library for UI tests (feature 002 T024).
    static func afterCoreStarted(_ core: AppCore) async {
        #if DEBUG
        await DebugOverrides.afterCoreStarted(core)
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
