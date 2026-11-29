#if DEBUG
import Foundation

/// Debug builds only: counts every URL request the app makes, for the no-network test (T076,
/// SC-008). It records and lets the request continue; it never changes or blocks traffic.
///
/// A registered URLProtocol sees requests from the shared session and from sessions whose
/// configuration lists it, not every custom session. The test therefore also checks that the
/// diagnostics SDK, the app's only network client, never started.
final class NetworkRecorder: URLProtocol {
    nonisolated(unsafe) private static var recorded = 0
    private static let lock = NSLock()

    static var count: Int { lock.withLock { recorded } }

    static func install() {
        URLProtocol.registerClass(NetworkRecorder.self)
        // Sessions built from the default configurations pick it up too.
        URLSessionConfiguration.default.protocolClasses?.insert(NetworkRecorder.self, at: 0)
    }

    override static func canInit(with request: URLRequest) -> Bool {
        lock.withLock { recorded += 1 }
        return false
    }
}
#endif
