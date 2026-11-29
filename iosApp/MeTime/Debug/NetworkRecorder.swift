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
    private static let lock = NSLock()

    static var count: Int { lock.withLock { recorded } }
    static var isInstalled: Bool { lock.withLock { installed } }

    static func install() {
        lock.withLock { installed = true }
        URLProtocol.registerClass(NetworkRecorder.self)
    }

    override static func canInit(with request: URLRequest) -> Bool {
        lock.withLock { recorded += 1 }
        return false
    }
}
#endif
