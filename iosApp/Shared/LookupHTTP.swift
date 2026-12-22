@preconcurrency import MeTimeCore
import Foundation
import os

/// What every lookup response must pass, in the app and in the Share Extension
/// (contracts/details-lookup.md): https to public hosts, the wanted content types, the size cap.
enum LookupHTTP {
    static let log = Logger(subsystem: "com.shohoud.metime", category: "lookup")

    /// Debug builds: lookups may reach a local test server over http too (feature 003).
    static var allowsLocalAddresses: Bool {
        #if DEBUG
        true
        #else
        false
        #endif
    }

    /// Logs why a background lookup failed: the error's domain and code only, never the address.
    static func logFailure(_ error: Error, _ origin: StaticString) {
        let error = error as NSError
        log.error("A background lookup failed (\(origin, privacy: .public)): \(error.domain, privacy: .public) \(error.code, privacy: .public)")
    }

    static func isOffline(_ error: Error) -> Bool {
        (error as? URLError).map { offlineCodes.contains($0.code) } ?? false
    }

    /// Failures that mean "no connection now" (or the app ran out of time), not a problem with the site.
    static let offlineCodes: Set<URLError.Code> = [
        .notConnectedToInternet, .networkConnectionLost, .dataNotAllowed, .internationalRoamingOff, .cancelled,
        .callIsActive, .backgroundSessionWasDisconnected
    ]

    static func wanted(_ type: String?, step: LookupStep) -> Bool {
        guard let type = type?.lowercased() else { return step != .keepPicture }
        if step == .keepPicture { return type.hasPrefix("image/") }
        return type.hasPrefix("text/") || type.contains("json") || type.contains("xml")
    }

    /// https to a public host only (the core's check, batch 3 review M3); http to a local test
    /// server in debug builds.
    static func isAllowed(_ url: URL, allowLocal: Bool) -> Bool {
        let host = url.host(percentEncoded: false)?.lowercased() ?? ""
        if allowLocal, ["localhost", "127.0.0.1", "::1"].contains(host) { return true }
        return url.scheme?.lowercased() == "https" && LinkNormalizer.shared.isPublicHost(host: host)
    }

    static func response(for request: LookupRequest, task: URLSessionTask, file: URL) -> FetchResponse {
        guard let http = task.response as? HTTPURLResponse else { return FetchResponseFailure(kind: .network) }
        // Background sessions follow redirects without asking: the final address is checked here
        // instead (batch 3 review M3; the redirect count can't be limited, a documented platform limit).
        let allowLocal = allowsLocalAddresses
        if let final = http.url, !isAllowed(final, allowLocal: allowLocal) {
            return FetchResponseFailure(kind: .blockedRedirect)
        }
        if (300..<400).contains(http.statusCode) { return FetchResponseFailure(kind: .blockedRedirect) }
        let type = http.value(forHTTPHeaderField: "Content-Type")
        if (200..<300).contains(http.statusCode), !wanted(type, step: request.step) {
            return FetchResponseFailure(kind: .notText)
        }
        do {
            let size = try file.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
            // Background downloads can't be capped while they run: an oversized one is deleted unread.
            if Int64(size) > request.maxBytes { return FetchResponseFailure(kind: .tooLarge) }
            let data = try Data(contentsOf: file)
            return FetchResponseBody(
                finalUrl: http.url?.absoluteString ?? request.url,
                status: Int32(http.statusCode),
                contentType: type,
                bytes: data.toKotlinByteArray(),
                truncated: false,
                retryAfterSeconds: nil
            )
        } catch let error as CocoaError {
            log.error("A background lookup's file couldn't be read: \(error.code.rawValue, privacy: .public)")
            return FetchResponseFailure(kind: .network)
        } catch {
            let kind = String(describing: Swift.type(of: error))
            log.error("A background lookup's file couldn't be read: \(kind, privacy: .public)")
            return FetchResponseFailure(kind: .network)
        }
    }
}
