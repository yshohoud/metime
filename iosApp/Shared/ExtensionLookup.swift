@preconcurrency import MeTimeCore
import Foundation

/// The Share Extension's own end of its background download (batch 3 re-review). A quick answer
/// arrives while the extension is still open, and iOS delivers it here rather than to the app; it's
/// checked and kept through the extension's `CaptureCore`. Once the extension has gone, iOS wakes
/// the app for it instead.
final class ExtensionLookup: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    private let core: CaptureCore
    private let request: LookupRequest
    private let lock = NSLock()
    private var handled = false
    /// Set once the extension stops waiting: a later answer is left for the app (the lease runs out).
    private var closed = false
    private let (done, signal) = AsyncStream<Void>.makeStream()

    init(core: CaptureCore, request: LookupRequest) {
        self.core = core
        self.request = request
    }

    /// Waits until the answer is kept, at most `seconds`.
    func wait(seconds: Double) async {
        let timeout = Task { [signal] in
            try await Task.sleep(for: .seconds(seconds))
            signal.finish()
        }
        for await _ in done { break }
        timeout.cancel()
        // An answer still running is let finish (closeAndWait waits for the library thread); one
        // that hasn't started yet is ignored, so nothing reopens the library after it's closed.
        lock.withLock { closed = true }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        // The file is deleted when this method returns: read it now, within the request's limit.
        let response = LookupHTTP.response(for: request, task: downloadTask, file: location)
        finish { [core, request] in
            try await core.completeLookup(request: request, response: response)
            SharedNames.postLibraryChanged() // An open Library shows what was found.
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let error else { return } // A finished download was handled above.
        LookupHTTP.logFailure(error, "extension")
        if LookupHTTP.isOffline(error) {
            finish { [core, request] in try await core.skippedOffline(request: request) }
        } else {
            let kind: FetchFailure = (error as? URLError)?.code == .timedOut ? .timeout : .network
            finish { [core, request] in
                try await core.completeLookup(request: request, response: FetchResponseFailure(kind: kind))
            }
        }
    }

    private func finish(_ work: @escaping @Sendable () async throws -> Void) {
        let first = lock.withLock {
            defer { handled = true }
            return !handled && !closed
        }
        guard first else { return }
        Task { [signal] in
            do {
                try await work()
            } catch {
                LookupHTTP.log.error("The first lookup couldn't be kept: \(String(describing: type(of: error)), privacy: .public)")
            }
            signal.yield()
            signal.finish()
        }
    }
}
