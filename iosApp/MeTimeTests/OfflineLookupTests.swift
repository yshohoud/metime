@preconcurrency import MeTimeCore
import BackgroundTasks
import Foundation
import Testing
@testable import MeTime

/// T067 (US2, FR-017, SC-005): offline, due lookups make no request and lose no attempt; when the
/// connection returns with the app open they run and the details arrive; a background refresh is
/// planned for the next retry.
@MainActor
struct OfflineLookupTests {
    private func startedCore() async throws -> AppCore {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("offline-\(UUID())").path
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: root,
            version: "0",
            build: "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
            diagnostics: NoDiagnostics.shared,
            databaseDrivers: NativeDatabaseDriverFactory(),
            lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: false),
            keychain: nil
        )
        let core = AppCore(platform: platform, schema: DefaultLibrarySchema.shared)
        core.testPictures = DebugTestPictures()
        _ = try await core.start()
        return core
    }

    private func share(_ url: String, in core: AppCore) async throws -> String {
        let outcome = try await core.capture.capture(
            payload: SharePayload(url: url, text: nil, subject: nil, reportedApp: nil, preview: nil),
            deadlineMillis: 2_000
        )
        guard case .saved(let saved) = onEnum(of: outcome) else { throw Unexpected() }
        return saved.itemId
    }

    @Test func offlineNothingIsRequestedAndTheDetailsArriveWhenTheConnectionReturns() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        var runner: DetailsLookupRunner?
        var returnedRun: Task<Void, Never>?
        let monitor = ConnectionMonitor(onReturn: { returnedRun = Task { await runner?.runDue() } })
        runner = DetailsLookupRunner(
            lookups: core.lookups,
            fetcher: URLSessionDetailsFetcher(version: "0", allowLocal: true),
            nowMillis: { core.nowMillis() },
            isOnline: { monitor.isOnline },
            submitRefresh: { _ in }
        )
        let id = try await share("\(server.base)/article/offline", in: core)

        monitor.pathChanged(online: false)
        for _ in 0..<3 { await runner?.runDue() }
        #expect(server.requests.isEmpty, "no request while offline")
        // Looking hands the lookup out, so it's handed straight back.
        let waiting = try await core.lookups.due(limit: 10)
        #expect(waiting.map(\.attempt) == [1], "no attempt used up")
        for request in waiting { try await core.lookups.skippedOffline(request: request) }

        // The connection returns with the app open: the monitor runs the due lookups.
        monitor.pathChanged(online: true)
        await try #require(returnedRun).value

        let page = try await core.libraryFeed.firstPage(limit: 10, filter: LibraryFilter.companion.NONE)
        let item = try #require(page.items.first { $0.id == id })
        #expect(item.title == "Why Slow Mornings Matter")
    }

    @Test func theConnectionReturningRunsOnReturnOnce() {
        var returns = 0
        let monitor = ConnectionMonitor(onReturn: { returns += 1 })
        monitor.pathChanged(online: false)
        monitor.pathChanged(online: true)
        monitor.pathChanged(online: true)
        monitor.pathChanged(online: false)
        monitor.pathChanged(online: true)
        #expect(returns == 2)
    }

    @Test func aBackgroundRefreshIsPlannedForTheNextRetry() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        var planned: Date?
        let runner = DetailsLookupRunner(
            lookups: core.lookups,
            fetcher: URLSessionDetailsFetcher(version: "0", allowLocal: true),
            nowMillis: { core.nowMillis() },
            isOnline: { true },
            submitRefresh: { planned = $0.earliestBeginDate }
        )
        _ = try await share("\(server.base)/down/a", in: core)
        await runner.runDue()
        let when = try #require(planned)
        let wait = when.timeIntervalSinceNow
        #expect(wait > 4 * 60 && wait <= 5 * 60, "the first retry, in about 5 minutes (\(wait) s)")
    }

    private struct Unexpected: Error {}
}
