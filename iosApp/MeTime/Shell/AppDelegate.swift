import UIKit

/// The parts of app life SwiftUI doesn't cover (feature 003, research.md R7): background downloads
/// finishing while MeTime wasn't running, and background refresh for lookups.
final class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        BackgroundLookups.registerRefreshTask()
        // Known before any background wake-up is handled, so a slow site isn't taken for being offline.
        ConnectionMonitor.shared.start { Task { await AppModel.current?.runDueLookups() } }
        return true
    }

    func application(
        _ application: UIApplication,
        handleEventsForBackgroundURLSession identifier: String,
        completionHandler: @escaping () -> Void
    ) {
        BackgroundLookups.shared.handleEvents(identifier: identifier, completion: completionHandler)
    }
}
