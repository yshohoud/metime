@preconcurrency import MeTimeCore
import Foundation

/// Feature 003: saving from other apps. Applies shares the extension saved, runs details lookups
/// and keeps shown pictures (research.md R7, R11; FR-015b).
extension AppModel {
    /// The shortest wait before a planned foreground run of lookups, in seconds.
    static let minimumLookupWait: Double = 30

    /// Runs the lookups that are due (app start, coming back, background refresh, research.md R7),
    /// then plans the next run for while MeTime stays open: a retry runs when it's due, not only
    /// when the user next returns (batch 4 review).
    func runDueLookups() async {
        await start()
        var ran = false
        await BackgroundWork.run("Look up details") { [weak self] in
            ran = await self?.lookupRunner?.runDue() ?? false
        }.value
        // Only after a run that ran: offline the connection monitor starts the next one, and a run
        // already going plans its own (batch 5 review: otherwise this would spin).
        if ran { await planNextLookupRun() }
    }

    private func planNextLookupRun() async {
        nextLookupRun?.cancel()
        guard core.isLibraryOpen, ConnectionMonitor.shared.isOnline else { return }
        let next: Int64?
        do {
            next = try await core.lookups.nextDueAt()?.int64Value
        } catch {
            AppModel.log.error("Planning lookups failed: \(String(describing: type(of: error)), privacy: .public)")
            return
        }
        guard let next else { return }
        // At least 30 s apart, whatever the queue says.
        let wait = max(Double(next - core.nowMillis()) / 1_000, Self.minimumLookupWait)
        nextLookupRun = Task { [weak self] in
            do {
                try await Task.sleep(for: .seconds(wait))
            } catch {
                return // Replaced by a newer plan, or the app is closing.
            }
            await self?.runDueLookups()
        }
    }

    /// A first lookup the Share Extension started in the background finished (research.md R7).
    func completeBackgroundLookup(_ request: LookupRequest, _ response: FetchResponse) async {
        await start()
        guard core.isLibraryOpen else { return }
        let lookups = core.lookups
        await BackgroundWork.run("Finish a lookup") { [weak self] in
            do {
                if let next = try await lookups.complete(request: request, response: response).next {
                    try await self?.lookupRunner?.run(from: next)
                }
                try await self?.lookupRunner?.scheduleRefresh()
            } catch {
                AppModel.log.error("A background lookup failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }.value
    }

    /// A first lookup the Share Extension started couldn't connect: handed back, so the attempt
    /// isn't counted, and run when the connection returns (FR-017, batch 3 re-review).
    func skipBackgroundLookup(_ request: LookupRequest) async {
        await start()
        guard core.isLibraryOpen else { return }
        let lookups = core.lookups
        await BackgroundWork.run("Hand back a lookup") {
            do {
                try await lookups.skippedOffline(request: request)
            } catch {
                AppModel.log.error("Handing back a lookup failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }.value
    }

    /// The Share Extension saved something (or the app came back): apply waiting shares and look up details.
    func libraryChangedElsewhere() async {
        await start()
        guard core.isLibraryOpen else { return }
        let core = core
        await BackgroundWork.run("Apply shares") {
            do {
                // Applies waiting shares and has the open Library read again (T074, R11).
                try await core.libraryChangedElsewhere()
            } catch {
                AppModel.log.error("Applying shares failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }.value
        await runDueLookups()
    }

    /// Keeps the picture just shown for an item whose picture isn't kept yet (FR-015b), from the
    /// picture cache, so nothing is downloaded again.
    func keepShownPicture(_ item: FeedItem) {
        guard let address = item.pictureAddress, let request = Pictures.request(address),
              keepRequested.insert(item.id).inserted, core.isLibraryOpen else { return }
        guard let data = pictures.cache.cachedData(for: request) else { return }
        let lookups = core.lookups
        let id = item.id
        Task {
            do {
                try await lookups.keepShownPicture(itemId: id, encoded: data.toKotlinByteArray())
            } catch {
                AppModel.log.error("Keeping a picture failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    /// The extension posts a Darwin notification after saving (research.md R11).
    /// Registered once per process: a second model (a restart) uses the same handler, which always
    /// reaches the current model.
    func observeLibraryChangedElsewhere() {
        guard !Self.observingLibraryChanges else { return }
        Self.observingLibraryChanges = true
        SharedNames.observeLibraryChanged { await AppModel.current?.libraryChangedElsewhere() }
    }
}
