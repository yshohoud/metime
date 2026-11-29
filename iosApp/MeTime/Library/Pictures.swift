import Foundation
import Nuke
import os

/// The Library's picture pipeline (feature 002 research.md R5, FR-009, FR-009a, FR-018). One per
/// core session: `AppModel` invalidates it and empties its cache before erasing, so no download
/// lands in the cache afterwards.
///
/// Requests go only to each item's own picture address (the core hands out https addresses, plus
/// local test addresses in debug builds), with no cookies, referrer or identifiers, and are limited
/// to 5 MB. Pictures are decoded as thumbnails at card size, never full size.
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
        session.httpAdditionalHeaders = ["User-Agent": "MeTime"]
        var configuration = ImagePipeline.Configuration()
        configuration.dataLoader = BuildOverrides.pictureLoader(wrapping: SizeLimitedLoader(DataLoader(configuration: session)))
        do {
            let cache = try DataCache(path: cacheDirectory)
            cache.sizeLimit = cacheBytes
            configuration.dataCache = cache
        } catch {
            // Pictures still load; they just aren't kept for offline use this session.
            AppModel.log.error("Picture cache unavailable: \(String(describing: type(of: error)), privacy: .public)")
        }
        return ImagePipeline(configuration: configuration)
    }

    /// Stops every download and empties the cache, before an erase deletes the folder (FR-009a).
    static func shutDown(_ pipeline: ImagePipeline) {
        pipeline.invalidate()
        pipeline.cache.removeAll()
        (pipeline.configuration.dataCache as? DataCache)?.flush()
    }

    static func request(_ address: String) -> ImageRequest? {
        guard let url = URL(string: address) else { return nil }
        return ImageRequest(url: url, userInfo: [.thumbnailKey: ImageRequest.ThumbnailOptions(maxPixelSize: maxDecodedPixels)])
    }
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
        state.task = task
        return task
    }

    private final class LimitState: @unchecked Sendable {
        private let lock = NSLock()
        private var received: Int64 = 0
        private var finished = false
        private var running: (any Cancellable)?

        var task: (any Cancellable)? {
            get { lock.withLock { running } }
            set { lock.withLock { running = newValue } }
        }

        func cancel() { task?.cancel() }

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
    }
}
