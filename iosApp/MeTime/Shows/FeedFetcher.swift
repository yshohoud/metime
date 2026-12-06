@preconcurrency import MeTimeCore
import Foundation

/// Performs the feed requests the core plans (contracts/feed-fetch.md F1–F3, F8), exactly as
/// planned and nothing else: https only (http to a local test server in debug builds), at most five
/// redirects that stay https and public, no cookies, cache or referrer, 30 s, a byte cap. The
/// `Authorization` header goes only to the host the core named. It decides nothing (Constitution VIII).
final class FeedFetcher: NSObject, URLSessionDataDelegate, @unchecked Sendable {
    static let maxRedirects = 5
    private let version: String
    private let allowLocal: Bool
    private let lock = NSLock()
    private var tasks: [Int: Transfer] = [:]
    /// Made once, under `lock`: a `lazy var` isn't safe when several loops fetch at once (stage 1 review).
    private var session: URLSession { lock.withLock { lazySession } }
    private lazy var lazySession: URLSession = {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCache = nil
        configuration.requestCachePolicy = .reloadIgnoringLocalCacheData
        configuration.timeoutIntervalForRequest = 30
        configuration.timeoutIntervalForResource = 30
        configuration.protocolClasses = extraProtocols + BuildOverrides.recordingProtocols + (configuration.protocolClasses ?? [])
        return URLSession(configuration: configuration, delegate: self, delegateQueue: nil)
    }()
    private let extraProtocols: [AnyClass]

    /// `extraProtocols` lets tests answer requests in-process.
    init(version: String, allowLocal: Bool = LookupHTTP.allowsLocalAddresses, extraProtocols: [AnyClass] = []) {
        self.version = version
        self.allowLocal = allowLocal
        self.extraProtocols = extraProtocols
    }

    private final class Transfer {
        let max: Int64
        let fetch: FeedFetch
        var data = Data()
        var truncated = false
        var redirects = 0
        var permanent = true
        var continuation: CheckedContinuation<FeedResponse, Never>?

        init(fetch: FeedFetch, continuation: CheckedContinuation<FeedResponse, Never>) {
            self.fetch = fetch
            self.max = fetch.maxBytes
            self.continuation = continuation
        }
    }

    /// The answer to hand back to `FeedChecks.complete`; `FeedResponseOffline` when there's no connection.
    func fetch(_ fetch: FeedFetch) async -> FeedResponse {
        guard let request = request(for: fetch) else { return FeedResponseFailure(kind: .insecure) }
        let task = session.dataTask(with: request)
        return await withTaskCancellationHandler {
            await withCheckedContinuation { continuation in
                lock.withLock { tasks[task.taskIdentifier] = Transfer(fetch: fetch, continuation: continuation) }
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    /// The request as contracts/feed-fetch.md "How" says; nil when the address isn't allowed.
    func request(for fetch: FeedFetch) -> URLRequest? {
        guard let url = URL(string: fetch.url), isAllowed(url) else { return nil }
        var request = URLRequest(url: url)
        request.httpShouldHandleCookies = false
        request.cachePolicy = .reloadIgnoringLocalCacheData
        // contracts/feed-fetch.md: 30 s for a feed, 10 s for Apple's lookup (F3).
        request.timeoutInterval = fetch.purpose == .appleLookup ? 10 : 30
        request.setValue("MeTime/\(version)", forHTTPHeaderField: "User-Agent")
        request.setValue(fetch.accept, forHTTPHeaderField: "Accept")
        request.setValue(Self.acceptLanguage, forHTTPHeaderField: "Accept-Language")
        if let etag = fetch.ifNoneMatch { request.setValue(etag, forHTTPHeaderField: "If-None-Match") }
        if let date = fetch.ifModifiedSince { request.setValue(date, forHTTPHeaderField: "If-Modified-Since") }
        if let authorization = fetch.authorization, Self.sameHost(url, fetch.authorizationHost) {
            request.setValue(authorization, forHTTPHeaderField: "Authorization")
        }
        return request
    }

    static var acceptLanguage: String {
        Locale.preferredLanguages.prefix(3).enumerated().map { index, language in
            index == 0 ? language : "\(language);q=\(String(format: "%.1f", 1.0 - Double(index) * 0.2))"
        }.joined(separator: ", ")
    }

    /// Whether [url] is on the host and port credentials were kept for ([host] is an origin:
    /// "a.com", or "a.com:8443" off https's own port). Never another port (invariant 23, US6 review).
    static func sameHost(_ url: URL, _ host: String?) -> Bool {
        guard let host, let urlHost = url.host(percentEncoded: false)?.lowercased() else { return false }
        let defaultPort = url.scheme?.lowercased() == "https" ? 443 : 80
        let origin = url.port.flatMap { $0 == defaultPort ? nil : "\(urlHost):\($0)" } ?? urlHost
        return origin == host.lowercased()
    }

    func isAllowed(_ url: URL) -> Bool { LookupHTTP.isAllowed(url, allowLocal: allowLocal) }

    private func transfer(_ task: URLSessionTask) -> Transfer? { lock.withLock { tasks[task.taskIdentifier] } }

    // MARK: URLSessionDataDelegate

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        guard let transfer = transfer(task) else { return completionHandler(nil) }
        let allowed: URLRequest? = lock.withLock {
            transfer.redirects += 1
            if ![301, 308].contains(response.statusCode) { transfer.permanent = false }
            guard transfer.redirects <= Self.maxRedirects, let url = request.url, isAllowed(url) else { return nil }
            var next = request
            next.setValue(nil, forHTTPHeaderField: "Referer")
            // Credentials never follow a redirect to another host (research R5).
            if !Self.sameHost(url, transfer.fetch.authorizationHost) {
                next.setValue(nil, forHTTPHeaderField: "Authorization")
            }
            return next
        }
        completionHandler(allowed) // nil: the redirect response itself comes back, reported as blocked.
    }

    func urlSession(_ session: URLSession, dataTask: URLSessionDataTask, didReceive data: Data) {
        guard let transfer = transfer(dataTask) else { return }
        let full: Bool = lock.withLock {
            let room = transfer.max - Int64(transfer.data.count)
            if Int64(data.count) > room {
                transfer.data.append(data.prefix(Int(max(0, room))))
                transfer.truncated = true
                return true
            }
            transfer.data.append(data)
            return false
        }
        if full { dataTask.cancel() } // Read to the cap, then closed (contracts/feed-fetch.md).
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        guard let transfer = lock.withLock({ tasks.removeValue(forKey: task.taskIdentifier) }) else { return }
        let response = answer(task: task, transfer: transfer, error: error)
        transfer.continuation?.resume(returning: response)
        transfer.continuation = nil
    }

    private func answer(task: URLSessionTask, transfer: Transfer, error: Error?) -> FeedResponse {
        if let error, !transfer.truncated {
            guard let error = error as? URLError else { return FeedResponseFailure(kind: .network) }
            if LookupHTTP.offlineCodes.contains(error.code) { return FeedResponseOffline.shared }
            switch error.code {
            case .timedOut: return FeedResponseFailure(kind: .timeout)
            case .appTransportSecurityRequiresSecureConnection, .secureConnectionFailed, .serverCertificateUntrusted,
                 .serverCertificateHasBadDate, .serverCertificateNotYetValid, .serverCertificateHasUnknownRoot:
                return FeedResponseFailure(kind: .insecure)
            default: return FeedResponseFailure(kind: .network)
            }
        }
        guard let http = task.response as? HTTPURLResponse else { return FeedResponseFailure(kind: .network) }
        if (300..<400).contains(http.statusCode), http.statusCode != 304 {
            return FeedResponseFailure(kind: .blockedRedirect)
        }
        let finalURL = http.url ?? task.originalRequest?.url
        if let finalURL, !isAllowed(finalURL) { return FeedResponseFailure(kind: .blockedRedirect) }
        let challenges = (http.value(forHTTPHeaderField: "WWW-Authenticate") ?? "")
            .components(separatedBy: "\n").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        return FeedResponseBody(
            finalUrl: finalURL?.absoluteString ?? transfer.fetch.url,
            status: Int32(http.statusCode),
            contentType: http.value(forHTTPHeaderField: "Content-Type"),
            etag: http.value(forHTTPHeaderField: "ETag"),
            lastModified: http.value(forHTTPHeaderField: "Last-Modified"),
            wwwAuthenticate: challenges,
            permanentRedirect: transfer.redirects > 0 && transfer.permanent,
            bytes: transfer.data.toKotlinByteArray(),
            truncated: transfer.truncated
        )
    }
}
