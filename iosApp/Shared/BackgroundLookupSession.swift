@preconcurrency import MeTimeCore
import Foundation

/// The first details lookup after a share, downloaded by iOS after the extension has closed
/// (research.md R7, contracts/details-lookup.md). The app is woken when it finishes and passes the
/// response to the core. Same privacy rules as every lookup: no cookies, no cache, no referrer.
enum BackgroundLookupSession {
    /// What a download task carries so the app can hand its response back to the core.
    struct Description: Codable {
        let itemId: String
        let step: String
        let url: String
        let maxBytes: Int64
        let accept: String
        let attempt: Int32

        init(_ request: LookupRequest) {
            itemId = request.itemId
            step = "\(request.step)"
            url = request.url
            maxBytes = request.maxBytes
            accept = request.accept
            attempt = request.attempt
        }

        func request() -> LookupRequest? {
            guard let step = LookupStep.allCases.first(where: { "\($0)" == step }) else { return nil }
            return LookupRequest(
                itemId: itemId, step: step, url: url, maxBytes: maxBytes, accept: accept, attempt: attempt,
                foundTitle: false, foundPicture: false, foundAnything: false, sawRetryableFailure: false
            )
        }

        func encoded() throws -> String {
            String(decoding: try JSONEncoder().encode(self), as: UTF8.self)
        }

        /// Nil for a description this version can't read (a task from another version); other errors propagate.
        static func decode(_ text: String?) throws -> Description? {
            guard let data = text?.data(using: .utf8) else { return nil }
            do {
                return try JSONDecoder().decode(Description.self, from: data)
            } catch is DecodingError {
                return nil
            }
        }
    }

    /// Only one process can use a background session, so each extension launch gets its own
    /// identifier under this prefix and the app reconnects to whichever iOS names (batch 3 review H2).
    static func isLookupSession(_ identifier: String) -> Bool {
        identifier.hasPrefix(SharedNames.backgroundSession + ".")
    }

    static func configuration(appGroup: String, identifier: String) -> URLSessionConfiguration {
        let configuration = URLSessionConfiguration.background(withIdentifier: identifier)
        configuration.sharedContainerIdentifier = appGroup
        configuration.httpCookieStorage = nil
        configuration.httpShouldSetCookies = false
        configuration.urlCache = nil
        configuration.sessionSendsLaunchEvents = true
        configuration.isDiscretionary = false
        configuration.timeoutIntervalForResource = 60
        return configuration
    }

    static func urlRequest(_ request: LookupRequest, version: String) -> URLRequest? {
        guard let url = URL(string: request.url) else { return nil }
        var urlRequest = URLRequest(url: url)
        urlRequest.setValue("MeTime/\(version)", forHTTPHeaderField: "User-Agent")
        urlRequest.setValue(request.accept, forHTTPHeaderField: "Accept")
        urlRequest.setValue(acceptLanguage, forHTTPHeaderField: "Accept-Language")
        urlRequest.httpShouldHandleCookies = false
        urlRequest.timeoutInterval = 10
        return urlRequest
    }

    static var acceptLanguage: String {
        (Locale.preferredLanguages.first ?? "en") + ",*;q=0.5"
    }

    /// Starts the download in the shared background session (from the extension).
    static func start(_ request: LookupRequest, appGroup: String, version: String, delegate: URLSessionDelegate? = nil) throws {
        guard let urlRequest = urlRequest(request, version: version) else { return }
        let description = try Description(request).encoded()
        let identifier = "\(SharedNames.backgroundSession).\(UUID().uuidString)"
        let session = URLSession(
            configuration: configuration(appGroup: appGroup, identifier: identifier), delegate: delegate, delegateQueue: nil
        )
        let task = session.downloadTask(with: urlRequest)
        task.taskDescription = description
        task.countOfBytesClientExpectsToReceive = request.maxBytes
        task.resume()
        session.finishTasksAndInvalidate()
    }
}
