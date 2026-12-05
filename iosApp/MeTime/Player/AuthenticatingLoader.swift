@preconcurrency import AVFoundation
import Foundation

/// Answers a private episode file's sign-in challenge (feature 005 T047, research R5, R9): only for
/// the feed's own host, only over https, and only after the server asked. A file on any other host
/// (a CDN after a redirect) never gets the credentials.
final class AuthenticatingLoader: NSObject, AVAssetResourceLoaderDelegate, @unchecked Sendable {
    private let host: String
    private let port: Int
    private let credential: URLCredential
    let queue = DispatchQueue(label: "AuthenticatingLoader")

    /// [host] may carry a port ("example.com:8443"); without one, https's 443.
    init(host: String, username: String, password: String) {
        let parts = host.lowercased().split(separator: ":", maxSplits: 1)
        self.host = parts.first.map(String.init) ?? ""
        port = parts.count > 1 ? Int(parts[1]) ?? 443 : 443
        // Not kept by the system: a changed or removed sign-in takes effect at once (US2 review).
        credential = URLCredential(user: username, password: password, persistence: .none)
    }

    /// Whether [space] is the feed's own host over https, asking for a username and password.
    func accepts(_ space: URLProtectionSpace) -> Bool {
        let methods = [NSURLAuthenticationMethodHTTPBasic, NSURLAuthenticationMethodHTTPDigest, NSURLAuthenticationMethodDefault]
        // Debug builds: the UI tests' loopback server is http (LookupHTTP's rule); never in release.
        let loopback = LookupHTTP.allowsLocalAddresses && ["127.0.0.1", "localhost"].contains(space.host.lowercased())
        let secure = space.protocol?.lowercased() == "https" || loopback
        let samePort = space.port == port || loopback
        return space.host.lowercased() == host && samePort && secure && methods.contains(space.authenticationMethod)
    }

    func resourceLoader(
        _ resourceLoader: AVAssetResourceLoader,
        shouldWaitForResponseTo authenticationChallenge: URLAuthenticationChallenge
    ) -> Bool {
        // Anything else (server trust, another host, a proxy) gets the system's own handling, with
        // no credential from us (US2 review).
        guard accepts(authenticationChallenge.protectionSpace) else { return false }
        let sender = authenticationChallenge.sender
        // Each range request may be challenged; a failure count means the credentials were turned down.
        if authenticationChallenge.previousFailureCount > 0 {
            sender?.cancel(authenticationChallenge)
        } else {
            sender?.use(credential, for: authenticationChallenge)
        }
        return true
    }
}
