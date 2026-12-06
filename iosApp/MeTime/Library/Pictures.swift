import Foundation
import Nuke
import os

/// The Library's picture pipeline (feature 002 research.md R5, FR-009, FR-009a, FR-018). One per
/// core session: `AppModel` stops it before the core closes and also empties its cache before an
/// erase, so no download lands in the cache afterwards.
///
/// Requests go only to each item's own picture address (the core hands out https addresses, plus
/// test addresses in debug builds), with no cookies, referrer, identifiers or resume validators,
/// and are limited to 5 MB. Pictures are decoded as thumbnails at card size, never full size.
enum Pictures {
    static let cacheBytes = 100 * 1_024 * 1_024
    static let maxResponseBytes: Int64 = 5 * 1_024 * 1_024
    /// Largest side a picture is decoded at: a card on the widest tablet, in pixels.
    static let maxDecodedPixels: Float = 1_200

    static func pipeline(cacheDirectory: URL) -> ImagePipeline {
        let session = URLSessionConfiguration.ephemeral
        session.httpCookieStorage = nil
        session.httpShouldSetCookies = false
        session.urlCache = nil
        // A neutral language too: the user's language list would help tell devices apart.
        session.httpAdditionalHeaders = ["User-Agent": "MeTime", "Accept-Language": "*"]
        // Debug builds count these requests too, for the no-network tests (SC-005, SC-008).
        session.protocolClasses = BuildOverrides.recordingProtocols + (session.protocolClasses ?? [])
        var configuration = ImagePipeline.Configuration()
        let loader = DataLoader(configuration: session)
        loader.delegate = PublicRedirectsOnly()
        configuration.dataLoader = BuildOverrides.pictureLoader(wrapping: SizeLimitedLoader(loader))
        // Resuming would send the server's ETag back (If-Range): an identifier (FR-018).
        configuration.isResumableDataEnabled = false
        do {
            let cache = try DataCache(path: cacheDirectory)
            cache.sizeLimit = cacheBytes
            configuration.dataCache = ClosableDataCache(cache)
        } catch {
            // Pictures still load; they just aren't kept for offline use this session.
            AppModel.log.error("Picture cache unavailable: \(String(describing: type(of: error)), privacy: .public)")
        }
        return ImagePipeline(configuration: configuration)
    }

    /// Stops every download and refuses further cache writes; the cache itself is kept (restart).
    static func stop(_ pipeline: ImagePipeline) {
        (pipeline.configuration.dataCache as? ClosableDataCache)?.close()
        pipeline.invalidate()
    }

    /// Stops the pipeline and empties its cache, off the main actor, before an erase (FR-009a).
    static func stopAndClear(_ pipeline: ImagePipeline) async {
        stop(pipeline)
        pipeline.cache.removeAll(caches: .memory)
        guard let cache = pipeline.configuration.dataCache as? ClosableDataCache else { return }
        await Task.detached(priority: .userInitiated) { cache.removeAllAndFlush() }.value
    }

    static func request(_ address: String) -> ImageRequest? {
        guard let url = URL(string: address) else { return nil }
        var request = ImageRequest(url: url)
        request.thumbnail = ImageRequest.ThumbnailOptions(maxPixelSize: maxDecodedPixels)
        return request
    }
}

/// Redirects only to https on a public host: never the user's own network (private, loopback,
/// link-local, `.local`; CLEANUP feature 002). Debug builds also reach the tests' local server.
final class PublicRedirectsOnly: NSObject, URLSessionTaskDelegate {
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping @Sendable (URLRequest?) -> Void
    ) {
        let allowed = request.url.map { LookupHTTP.isAllowed($0, allowLocal: BuildOverrides.lookupAllowsLocalAddresses) } ?? false
        completionHandler(allowed ? request : nil)
    }
}

/// The disk cache, with a switch that refuses writes once the session stops: a download that
/// finishes while Erase runs can't put a picture back (FR-009a).
final class ClosableDataCache: DataCaching, @unchecked Sendable {
    private let base: DataCache
    private let lock = NSLock()
    private var closed = false

    init(_ base: DataCache) { self.base = base }

    func close() { lock.withLock { closed = true } }

    private var isOpen: Bool { lock.withLock { !closed } }

    func cachedData(for key: String) -> Data? { isOpen ? base.cachedData(for: key) : nil }

    func containsData(for key: String) -> Bool { isOpen && base.containsData(for: key) }

    func storeData(_ data: Data, for key: String) {
        // Held while writing, so a write never lands after close() returns.
        lock.withLock { if !closed { base.storeData(data, for: key) } }
    }

    func removeData(for key: String) { base.removeData(for: key) }

    func removeAll() { base.removeAll() }

    /// Empties the cache and waits until the files are gone (blocking: call off the main actor).
    func removeAllAndFlush() {
        base.removeAll()
        base.flush()
    }

    /// Writes staged changes now (tests).
    func flush() { base.flush() }
}

/// Refuses responses over `Pictures.maxResponseBytes`, declared or not.
final class SizeLimitedLoader: DataLoading, @unchecked Sendable {
    private let base: DataLoading

    init(_ base: DataLoading) { self.base = base }

    func loadData(
        with request: URLRequest,
        didReceiveData: @escaping @Sendable (Data, URLResponse) -> Void,
        completion: @escaping @Sendable (Error?) -> Void
    ) -> any Cancellable {
        let state = LimitState()
        let task = base.loadData(
            with: request,
            didReceiveData: { data, response in
                guard state.add(Int64(data.count), declared: response.expectedContentLength) else {
                    if state.finish() {
                        state.cancel()
                        completion(URLError(.dataLengthExceedsMaximum))
                    }
                    return
                }
                didReceiveData(data, response)
            },
            completion: { error in
                if state.finish() { completion(error) }
            }
        )
        state.attach(task)
        return task
    }

    private final class LimitState: @unchecked Sendable {
        private let lock = NSLock()
        private var received: Int64 = 0
        private var finished = false
        private var cancelRequested = false
        private var task: (any Cancellable)?

        func add(_ count: Int64, declared: Int64) -> Bool {
            lock.withLock {
                received += count
                return declared <= Pictures.maxResponseBytes && received <= Pictures.maxResponseBytes
            }
        }

        /// True the first time it's called, so completion runs once.
        func finish() -> Bool {
            lock.withLock {
                if finished { return false }
                finished = true
                return true
            }
        }

        /// Cancels the transfer, now or as soon as it's known.
        func cancel() {
            let current: (any Cancellable)? = lock.withLock {
                cancelRequested = true
                return task
            }
            current?.cancel()
        }

        /// The transfer, which may arrive after the first data (and a cancel) already did.
        func attach(_ task: any Cancellable) {
            let cancelNow: Bool = lock.withLock {
                self.task = task
                return cancelRequested
            }
            if cancelNow { task.cancel() }
        }
    }
}
