import UIKit

/// Something that can keep the app running briefly after it leaves the screen.
@MainActor
protocol BackgroundTaskRunner {
    func begin(_ name: String, expiration: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier
    func end(_ identifier: UIBackgroundTaskIdentifier)
}

extension UIApplication: BackgroundTaskRunner {
    func begin(_ name: String, expiration: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier {
        beginBackgroundTask(withName: name) { MainActor.assumeIsolated { expiration() } }
    }

    func end(_ identifier: UIBackgroundTaskIdentifier) {
        endBackgroundTask(identifier)
    }
}

/// Library work that may run as the app leaves the screen (recording the area, applying shares,
/// lookups) runs inside a background task, so it finishes before the app is suspended. The library
/// is in the App Group container, and iOS ends an app suspended mid-write there (0xdead10cc;
/// CLEANUP.md, feature 003 T019).
@MainActor
enum BackgroundWork {
    static var runner: BackgroundTaskRunner = UIApplication.shared

    /// Runs `operation` inside a background task and ends the task when it finishes. When background
    /// time runs out the task is ended at once, as iOS requires, and `operation` is cancelled if
    /// `cancelOnExpiry`. Cancelling doesn't interrupt a library write already running: keep such
    /// writes short.
    static func run(
        _ name: String,
        cancelOnExpiry: Bool = true,
        _ operation: @escaping @MainActor () async -> Void
    ) -> Task<Void, Never> {
        var identifier = UIBackgroundTaskIdentifier.invalid
        var task: Task<Void, Never>?
        let finish = {
            if identifier != .invalid {
                runner.end(identifier)
                identifier = .invalid
            }
        }
        identifier = runner.begin(name) {
            if cancelOnExpiry { task?.cancel() }
            finish()
        }
        let work = Task { @MainActor in
            await operation()
            finish()
        }
        task = work
        return work
    }
}
