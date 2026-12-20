@preconcurrency import MeTimeCore
import Foundation
import Testing
@testable import MeTime

/// Feature 003 T035: the app's lookup runner fetches exactly as contracts/details-lookup.md says and
/// keeps what it finds; failures leave the item saved and retried later.
@MainActor
struct DetailsLookupRunnerTests {
    private func startedCore() async throws -> AppCore {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("runner-\(UUID())").path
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

    private func runner(_ core: AppCore) -> DetailsLookupRunner {
        DetailsLookupRunner(
            lookups: core.lookups,
            fetcher: URLSessionDetailsFetcher(version: "9.9", allowLocal: true),
            nowMillis: { core.nowMillis() }
        )
    }

    @Test func aDueLookupFillsInTheItemAndKeepsItsPicture() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        _ = try await core.capture.capture(
            payload: SharePayload(url: "\(server.base)/article/a", text: nil, subject: nil, reportedApp: nil, preview: nil),
            deadlineMillis: 2_000
        )
        await runner(core).runDue()

        let item = try #require(try await core.libraryFeed.firstPage(limit: 10, filter: LibraryFilter.companion.NONE).items.first)
        #expect(item.title == "Why Slow Mornings Matter")
        let kept = try #require(item.keptPicturePath)
        #expect(FileManager.default.fileExists(atPath: kept))
        let article = try #require(server.requests.first { $0.path.hasPrefix("/article/") })
        #expect(article.headers["cookie"] == nil)
        #expect(article.headers["referer"] == nil)
        #expect(article.headers["user-agent"] == "MeTime/9.9")
        #expect(server.requests.allSatisfy { $0.path.hasPrefix("/article/") || $0.path == "/ok/picture.jpg" })
    }

    /// The debug recorder sees lookups, so the no-network UI test (T037) can fail.
    @Test func theDebugRecorderSeesLookups() async throws {
        NetworkRecorder.install()
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        _ = try await core.capture.capture(
            payload: SharePayload(url: "\(server.base)/article/b", text: nil, subject: nil, reportedApp: nil, preview: nil),
            deadlineMillis: 2_000
        )
        await runner(core).runDue()
        #expect(NetworkRecorder.hosts == ["127.0.0.1"])
    }

    @Test func aFailingSiteLeavesTheItemSavedAndWaiting() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        _ = try await core.capture.capture(
            payload: SharePayload(url: "\(server.base)/down/a", text: nil, subject: nil, reportedApp: nil, preview: nil),
            deadlineMillis: 2_000
        )
        await runner(core).runDue()
        #expect(try await core.lookups.due(limit: 10).isEmpty, "not due again until the retry")
        let next = try #require(try await core.lookups.nextDueAt()?.int64Value)
        #expect(next > core.nowMillis())
        let item = try #require(try await core.libraryFeed.firstPage(limit: 10, filter: LibraryFilter.companion.NONE).items.first)
        #expect(item.keptPicturePath == nil)
    }

    /// Batch 3 review H1 (FR-017): offline, nothing is handed out or requested, so no attempt is used up.
    @Test func offlineNothingRunsAndNoAttemptIsUsed() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let core = try await startedCore()
        defer { core.close() }
        _ = try await core.capture.capture(
            payload: SharePayload(url: "\(server.base)/article/c", text: nil, subject: nil, reportedApp: nil, preview: nil),
            deadlineMillis: 2_000
        )
        let offline = DetailsLookupRunner(
            lookups: core.lookups,
            fetcher: URLSessionDetailsFetcher(version: "0", allowLocal: true),
            nowMillis: { core.nowMillis() },
            isOnline: { false }
        )
        #expect(await offline.runDue() == false, "it didn't run, so no retry is planned from it")
        await offline.runDue()
        #expect(server.requests.isEmpty)
        let due = try await core.lookups.due(limit: 10)
        #expect(due.map(\.attempt) == [1], "still due, as its first attempt")
    }

    /// Batch 3 re-review H1: when the connection goes mid-batch, every lookup handed out is handed
    /// back, so none loses an attempt.
    @Test func losingTheConnectionHandsBackTheWholeBatch() async throws {
        let core = try await startedCore()
        defer { core.close() }
        for index in 0..<3 {
            _ = try await core.capture.capture(
                payload: SharePayload(url: "https://example.com/\(index)", text: nil, subject: nil, reportedApp: nil, preview: nil),
                deadlineMillis: 2_000
            )
        }
        let runner = DetailsLookupRunner(
            lookups: core.lookups, fetcher: OfflineFetcher(), nowMillis: { core.nowMillis() }, isOnline: { true }
        )
        await runner.runDue()
        let due = try await core.lookups.due(limit: 10)
        #expect(due.count == 3, "all due again at once")
        #expect(due.allSatisfy { $0.attempt == 1 }, "none used up an attempt")
    }

    @Test func onlyHttpsAndLocalTestAddressesAreFetched() {
        let fetcher = URLSessionDetailsFetcher(version: "0", allowLocal: false)
        #expect(fetcher.isAllowed(URL(string: "https://example.com/a")!))
        #expect(!fetcher.isAllowed(URL(string: "http://example.com/a")!))
        #expect(!fetcher.isAllowed(URL(string: "http://127.0.0.1:8080/a")!))
        #expect(!fetcher.isAllowed(URL(string: "https://192.168.1.1/a")!))
        #expect(!fetcher.isAllowed(URL(string: "https://172.20.1.1/a")!))
        #expect(!fetcher.isAllowed(URL(string: "https://[fd00::1]/a")!))
        #expect(!fetcher.isAllowed(URL(string: "https://[::ffff:10.0.0.1]/a")!))
        #expect(!fetcher.isAllowed(URL(string: "https://127.0.0.2/a")!))
        #expect(URLSessionDetailsFetcher(version: "0", allowLocal: true).isAllowed(URL(string: "http://127.0.0.1:8080/a")!))
    }
}

/// A fetcher that's always offline.
private struct OfflineFetcher: DetailsFetching {
    func fetch(_ request: LookupRequest) async -> FetchResponse? { nil }
}
