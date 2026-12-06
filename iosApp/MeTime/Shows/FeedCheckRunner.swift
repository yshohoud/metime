@preconcurrency import MeTimeCore
import Foundation

/// Makes one feed request; never throws (failures are answers the core understands).
protocol FeedFetching: Sendable {
    func fetch(_ fetch: FeedFetch) async -> FeedResponse
}

extension FeedFetcher: FeedFetching {}

/// Drives the core's feed checks while MeTime is open (contracts/shows-api.md `FeedChecks`,
/// research R11): up to four loops of next → fetch → complete. Offline, a request isn't made and
/// the core is told so, which changes nothing it knows. Never runs in the background.
@MainActor
final class FeedCheckRunner {
    static let loops = 4
    private let checks: FeedChecks
    private let fetcher: FeedFetching
    private let isOnline: @MainActor () -> Bool
    private var tasks: [Task<Void, Never>] = []

    init(checks: FeedChecks, fetcher: FeedFetching, isOnline: @escaping @MainActor () -> Bool = { ConnectionMonitor.shared.isOnline }) {
        self.checks = checks
        self.fetcher = fetcher
        self.isOnline = isOnline
    }

    /// A started runner for `core`, or nil where the app doesn't offer shows yet (research R15).
    static func started(for core: AppCore, version: String) -> FeedCheckRunner? {
        guard core.supportsShows else { return nil }
        let runner = FeedCheckRunner(checks: core.feedChecks, fetcher: FeedFetcher(version: version))
        runner.start()
        return runner
    }

    func start() {
        guard tasks.isEmpty else { return }
        tasks = (0..<Self.loops).map { _ in Task { [weak self] in await self?.loop() } }
    }

    func stop() {
        tasks.forEach { $0.cancel() }
        tasks = []
    }

    private func loop() async {
        while !Task.isCancelled {
            do {
                guard var fetch = try await checks.next() else { return }
                // A check's follow-up (its one sign-in retry, research R5) is sent at once.
                while true {
                    let response: FeedResponse = isOnline() ? await fetcher.fetch(fetch) : FeedResponseOffline.shared
                    let outcome = try await checks.complete(fetch: fetch, response: response)
                    AppModel.log.info("feed check: \(outcome.outcome.raw, privacy: .public)")
                    guard let next = outcome.next else { break }
                    fetch = next
                }
            } catch is CancellationError {
                return
            } catch let error as NSError {
                // A library error (closed or damaged): logged by type only, then the loop waits a
                // moment so a persistent failure can't spin (Constitution XI, X).
                AppModel.log.error("Feed check failed: \(error.domain, privacy: .public) \(error.code, privacy: .public)")
                do {
                    try await Task.sleep(for: .seconds(2))
                } catch {
                    return // Cancelled: the runner stopped.
                }
            }
        }
    }
}
