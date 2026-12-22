@preconcurrency import MeTimeCore
import Foundation

/// Performs details lookups exactly as contracts/details-lookup.md says, and nothing else: no
/// cookies, no cache, no referrer, a neutral user agent, https-only redirects (at most five), a
/// 10-second limit and a byte cap. It makes no decisions; the core does (Constitution VIII).
final class URLSessionDetailsFetcher: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private static let maxRedirects = 5
    private let version: String
    private let allowLocal: Bool
    private let lock = NSLock()
    private var redirects: [Int: Int] = [:]
    /// Made once, under `lock`: a `lazy var` isn't safe when several loops fetch at once (stage 1 review).
    private var session: URLSession { lock.withLock { lazySession } }
    private lazy var lazySession: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCache = nil
        configuration.timeoutIntervalForRequest = 10
        configuration.timeoutIntervalForResource = 10
        configuration.protocolClasses = BuildOverrides.recordingProtocols + (configuration.protocolClasses ?? [])
        return URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }()

    init(version: String, allowLocal: Bool) {
        self.version = version
        self.allowLocal = allowLocal
    }

    /// The response, or nil when the device is offline (or the request was cancelled): the caller
    /// hands the attempt back with `skippedOffline` (FR-017, batch 3 review H1).
    func fetch(_ request: LookupRequest) async -> FetchResponse? {
        guard let urlRequest = BackgroundLookupSession.urlRequest(request, version: version),
              let url = urlRequest.url, isAllowed(url) else {
            return FetchResponseFailure(kind: .blockedRedirect)
        }
        do {
            let (bytes, response) = try await session.bytes(for: urlRequest)
            guard let http = response as? HTTPURLResponse else { return FetchResponseFailure(kind: .network) }
            if (300..<400).contains(http.statusCode) { return FetchResponseFailure(kind: .blockedRedirect) }
            let type = http.value(forHTTPHeaderField: "Content-Type")
            if (200..<300).contains(http.statusCode), !Self.wanted(type, step: request.step) {
                return FetchResponseFailure(kind: .notText)
            }
            let (data, truncated) = try await Self.read(bytes, max: request.maxBytes)
            if request.step == .keepPicture, truncated { return FetchResponseFailure(kind: .tooLarge) }
            return FetchResponseBody(
                finalUrl: http.url?.absoluteString ?? url.absoluteString,
                status: Int32(http.statusCode),
                contentType: type,
                bytes: data.toKotlinByteArray(),
                truncated: truncated,
                retryAfterSeconds: nil
            )
        } catch let error as URLError where LookupHTTP.offlineCodes.contains(error.code) {
            return nil
        } catch let error as URLError {
            return FetchResponseFailure(kind: error.code == .timedOut ? .timeout : .network)
        } catch is CancellationError {
            return nil
        } catch {
            // Another transport failure: a network failure, retried later.
            AppModel.log.info("A lookup request failed: \(String(describing: Swift.type(of: error)), privacy: .public)")
            return FetchResponseFailure(kind: .network)
        }
    }

    /// Up to `max` bytes, and whether there was more.
    private static func read(_ bytes: URLSession.AsyncBytes, max: Int64) async throws -> (Data, Bool) {
        var data = Data()
        for try await byte in bytes {
            if data.count >= max { return (data, true) }
            data.append(byte)
        }
        return (data, false)
    }

    static func wanted(_ type: String?, step: LookupStep) -> Bool { LookupHTTP.wanted(type, step: step) }

    /// https to a public host only (the core's check, batch 3 review M3); http to a local test
    /// server in debug builds.
    func isAllowed(_ url: URL) -> Bool { LookupHTTP.isAllowed(url, allowLocal: allowLocal) }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        let count = lock.withLock {
            redirects[task.taskIdentifier, default: 0] += 1
            return redirects[task.taskIdentifier] ?? 0
        }
        guard count <= Self.maxRedirects, let url = request.url, isAllowed(url) else {
            completionHandler(nil) // The redirect response itself comes back: reported as blocked.
            return
        }
        completionHandler(request)
    }
}
