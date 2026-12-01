#if DEBUG
import Foundation

/// Debug builds only: counts every URL request the app makes, for the no-network test (T076,
/// SC-008). It records and lets the request continue; it never changes or blocks traffic.
///
/// A registered URLProtocol sees requests from the shared session and from sessions whose
/// configuration lists it, not every custom session. The app's own clients are the diagnostics SDK
/// (the test checks it never started) and the Library's picture session, which lists this class
/// when it's installed (`BuildOverrides.recordingProtocols`).
final class NetworkRecorder: URLProtocol {
    nonisolated(unsafe) private static var recorded = 0
    nonisolated(unsafe) private static var installed = false
    /// Hosts only (never full addresses), for the feature 003 no-network test (T037).
    nonisolated(unsafe) private static var recordedHosts = Set<String>()
    private static let lock = NSLock()

    static var count: Int { lock.withLock { recorded } }
    static var isInstalled: Bool { lock.withLock { installed } }
    static var hosts: [String] { lock.withLock { recordedHosts.sorted() } }

    static func install() {
        lock.withLock { installed = true }
        URLProtocol.registerClass(NetworkRecorder.self)
    }

    override static func canInit(with request: URLRequest) -> Bool {
        lock.withLock {
            recorded += 1
            if let host = request.url?.host() { recordedHosts.insert(host) }
        }
        return false
    }
}
#endif
