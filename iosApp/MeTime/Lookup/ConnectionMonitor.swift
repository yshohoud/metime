import Foundation
import Network

/// Whether the device has a connection (research.md R7, FR-017): lookups don't run without one,
/// and run as soon as it returns, so being offline never uses up an attempt.
@MainActor
final class ConnectionMonitor {
    static let shared = ConnectionMonitor()

    /// Offline until the first path update says otherwise, so a run at launch can't hand out
    /// lookups before the state is known (batch 3 re-review H1).
    private(set) var isOnline = false
    private var monitor: NWPathMonitor?
    private var onReturn: (@MainActor () -> Void)?

    /// Starts watching; `onReturn` runs each time the connection comes back (and on the first
    /// update when there's a connection).
    func start(onReturn: @escaping @MainActor () -> Void) {
        guard monitor == nil else { return }
        self.onReturn = onReturn
        let monitor = NWPathMonitor()
        monitor.pathUpdateHandler = { [weak self] path in
            let online = path.status == .satisfied
            Task { @MainActor in self?.pathChanged(online: online) }
        }
        monitor.start(queue: DispatchQueue(label: "app.metime.connection"))
        self.monitor = monitor
    }

    /// A new path state; also how tests simulate the connection going and coming back.
    func pathChanged(online: Bool) {
        let returned = online && !isOnline
        isOnline = online
        if returned { onReturn?() }
    }

    /// For tests: a monitor that isn't watching the system, driven by `pathChanged`.
    init(onReturn: (@MainActor () -> Void)? = nil) {
        self.onReturn = onReturn
    }
}
