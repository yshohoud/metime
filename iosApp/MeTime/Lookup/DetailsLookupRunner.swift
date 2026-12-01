@preconcurrency import MeTimeCore
import BackgroundTasks
import Foundation

/// Runs due details lookups in the app (research.md R7): each lookup's steps in order, with the
/// system link preview for step 3, then plans a background refresh for the next retry. One run at
/// a time. Logs counts and types only (FR-021).
/// Makes a lookup's request; nil when the device is offline.
protocol DetailsFetching: Sendable {
    func fetch(_ request: LookupRequest) async -> FetchResponse?
}

extension URLSessionDetailsFetcher: DetailsFetching {}

@MainActor
final class DetailsLookupRunner {
    private let lookups: DetailsLookupService
    private let fetcher: DetailsFetching
    private let nowMillis: () -> Int64
    private let isOnline: @MainActor () -> Bool
    private let submitRefresh: (BGAppRefreshTaskRequest) throws -> Void
    private var running = false

    init(
        lookups: DetailsLookupService,
        fetcher: DetailsFetching,
        nowMillis: @escaping () -> Int64,
        isOnline: @escaping @MainActor () -> Bool = { ConnectionMonitor.shared.isOnline },
        submitRefresh: @escaping (BGAppRefreshTaskRequest) throws -> Void = { try BGTaskScheduler.shared.submit($0) }
    ) {
        self.submitRefresh = submitRefresh
        self.lookups = lookups
        self.fetcher = fetcher
        self.nowMillis = nowMillis
        self.isOnline = isOnline
    }

    /// Runs everything due now; a run already in progress picks up what's new. Returns false when
    /// it didn't run (offline, or another run is going), so callers don't plan a retry from it.
    @discardableResult
    func runDue() async -> Bool {
        // Offline: nothing is handed out, so no attempt is used up; the connection monitor runs
        // them when it returns (FR-017, batch 3 review H1).
        guard !running, isOnline() else { return false }
        running = true
        defer { running = false }
        var seen = Set<String>()
        do {
            while !Task.isCancelled {
                // A lookup still due after running (the library closed meanwhile) waits for the next run.
                let due = try await lookups.due(limit: 10).filter { seen.insert("\($0.itemId)/\($0.step)").inserted }
                if due.isEmpty { break }
                for (index, request) in due.enumerated() {
                    if try await run(from: request) { continue }
                    // The connection went: the rest of this batch, already handed out, are handed
                    // back too, so none of them loses an attempt (batch 3 re-review H1).
                    for unrun in due.dropFirst(index + 1) { try await lookups.skippedOffline(request: unrun) }
                    return false
                }
            }
            try await scheduleRefresh()
        } catch {
            AppModel.log.error("Running lookups failed: \(String(describing: type(of: error)), privacy: .public)")
        }
        return true
    }

    /// Runs one lookup's steps from `first` until the core says there's nothing more to do.
    /// Returns false when the connection went (the step is handed back; the run stops).
    @discardableResult
    func run(from first: LookupRequest) async throws -> Bool {
        var request: LookupRequest? = first
        while let current = request {
            let response: FetchResponse? =
                if current.step == .systemLinkPreview {
                    await SystemLinkPreview.fetch(current.url)
                } else {
                    await fetcher.fetch(current)
                }
            guard let response, !Task.isCancelled else {
                try await lookups.skippedOffline(request: current)
                return false
            }
            request = try await lookups.complete(request: current, response: response).next
        }
        return true
    }

    /// Asks iOS to wake MeTime for the next retry (best effort, research.md R7).
    func scheduleRefresh() async throws {
        guard let next = try await lookups.nextDueAt()?.int64Value else { return }
        let request = BGAppRefreshTaskRequest(identifier: SharedNames.refreshTask)
        request.earliestBeginDate = Date(timeIntervalSince1970: Double(max(next, nowMillis())) / 1_000)
        do {
            try submitRefresh(request)
        } catch let error as BGTaskScheduler.Error {
            // Not permitted in the simulator or with Background App Refresh off: lookups run when the app opens.
            AppModel.log.info("Background refresh not scheduled: \(error.code.rawValue, privacy: .public)")
        }
    }
}
