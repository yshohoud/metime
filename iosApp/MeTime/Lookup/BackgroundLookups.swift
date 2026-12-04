@preconcurrency import MeTimeCore
import BackgroundTasks
import Foundation

/// Receives the first lookup the Share Extension started as a background download (research.md
/// R7): iOS wakes MeTime when it finishes, the response is checked against the request's size and
/// type, and handed to the core. Also runs due lookups from background refresh.
final class BackgroundLookups: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    static let shared = BackgroundLookups()

    private let lock = NSLock()
    /// Sessions iOS woke the app for, by identifier, with their completion handler and the
    /// responses still being handed to the core.
    private var sessions: [String: URLSession] = [:]
    private var finishedEvents: [String: () -> Void] = [:]
    private var eventsDelivered: Set<String> = []
    private var pending: [String: Int] = [:]

    /// iOS woke the app for an extension's background session (`identifier`): reconnect to it, and
    /// call `completion` once its events are delivered and their responses are with the core.
    func handleEvents(identifier: String, completion: @escaping () -> Void) {
        guard let appGroup = SharedNames.appGroupId, BackgroundLookupSession.isLookupSession(identifier) else {
            completion()
            return
        }
        lock.withLock {
            finishedEvents[identifier] = completion
            if sessions[identifier] == nil {
                sessions[identifier] = URLSession(
                    configuration: BackgroundLookupSession.configuration(appGroup: appGroup, identifier: identifier),
                    delegate: self,
                    delegateQueue: nil
                )
            }
        }
    }

    /// Registers the background refresh task; must run before the app finishes launching.
    static func registerRefreshTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: SharedNames.refreshTask, using: nil) { task in
            // BGTask isn't Sendable; it's only completed once, from the main actor.
            let refresh = RefreshTask(task: task)
            let work = Task { @MainActor in
                await AppModel.current?.runDueLookups()
                refresh.task.setTaskCompleted(success: true)
            }
            task.expirationHandler = { work.cancel() }
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        let request: LookupRequest?
        do {
            request = try BackgroundLookupSession.Description.decode(downloadTask.taskDescription)?.request()
        } catch {
            AppModel.log.error("A background lookup couldn't be read: \(String(describing: Swift.type(of: error)), privacy: .public)")
            return
        }
        guard let request else { return }
        // The file is deleted when this method returns: read it now, within the request's limit.
        let response = LookupHTTP.response(for: request, task: downloadTask, file: location)
        hand(response, for: request, session: session)
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return }
        let request: LookupRequest?
        do {
            request = try BackgroundLookupSession.Description.decode(task.taskDescription)?.request()
        } catch {
            AppModel.log.error("A background lookup couldn't be read: \(String(describing: Swift.type(of: error)), privacy: .public)")
            return
        }
        guard let request else { return }
        LookupHTTP.logFailure(error, "app")
        // No connection (or it timed out while offline): handed back, so the attempt isn't counted
        // (batch 3 re-review); anything else is a network failure.
        let offlineCode = LookupHTTP.isOffline(error)
        let timedOut = (error as? URLError)?.code == .timedOut
        hand(FetchResponseFailure(kind: timedOut ? .timeout : .network), for: request, session: session) {
            offlineCode || (timedOut && !ConnectionMonitor.shared.isOnline)
        }
    }

    /// Hands a response to the core; iOS is told the events are handled only after it's done
    /// (batch 3 review M5), so the app isn't suspended mid-write.
    /// When `handBack` says the download couldn't connect, the attempt is handed back instead.
    private func hand(
        _ response: FetchResponse,
        for request: LookupRequest,
        session: URLSession,
        handBack: @escaping @MainActor @Sendable () -> Bool = { false }
    ) {
        let identifier = session.configuration.identifier ?? ""
        lock.withLock { pending[identifier, default: 0] += 1 }
        Task { @MainActor in
            if handBack() {
                await AppModel.current?.skipBackgroundLookup(request)
            } else {
                await AppModel.current?.completeBackgroundLookup(request, response)
            }
            self.finished(identifier, delivered: false)
        }
    }

    func urlSessionDidFinishEvents(forBackgroundURLSession session: URLSession) {
        finished(session.configuration.identifier ?? "", delivered: true)
    }

    /// Calls the session's completion handler once its events are delivered and nothing is pending.
    private func finished(_ identifier: String, delivered: Bool) {
        let completion: (() -> Void)? = lock.withLock {
            if delivered {
                eventsDelivered.insert(identifier)
            } else {
                pending[identifier, default: 1] -= 1
            }
            guard eventsDelivered.contains(identifier), pending[identifier, default: 0] <= 0 else { return nil }
            eventsDelivered.remove(identifier)
            pending[identifier] = nil
            sessions[identifier]?.finishTasksAndInvalidate()
            sessions[identifier] = nil
            return finishedEvents.removeValue(forKey: identifier)
        }
        if let completion { DispatchQueue.main.async { completion() } }
    }
}

private struct RefreshTask: @unchecked Sendable {
    let task: BGTask
}
