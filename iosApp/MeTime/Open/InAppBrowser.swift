import SafariServices
import SwiftUI

/// The platform's in-app browser (FR-011, research R2): SFSafariViewController, which keeps the
/// page's script out of MeTime and its sign-ins away from MeTime. "Open in browser" and "Open in
/// <app>" are in its share options; its own toolbar button opens Safari.
struct InAppBrowser: UIViewControllerRepresentable {
    let url: URL
    /// Extra share-sheet actions for the page currently shown.
    let activities: @MainActor (URL) -> [UIActivity]
    let onDone: @MainActor () -> Void

    func makeCoordinator() -> Coordinator { Coordinator(activities: activities, onDone: onDone) }

    func makeUIViewController(context: Context) -> SFSafariViewController {
        let configuration = SFSafariViewController.Configuration()
        configuration.entersReaderIfAvailable = false
        let browser = SFSafariViewController(url: url, configuration: configuration)
        browser.dismissButtonStyle = .close
        browser.delegate = context.coordinator
        return browser
    }

    func updateUIViewController(_ controller: SFSafariViewController, context: Context) {}

    @MainActor
    final class Coordinator: NSObject, @preconcurrency SFSafariViewControllerDelegate {
        let activities: @MainActor (URL) -> [UIActivity]
        let onDone: @MainActor () -> Void

        init(activities: @escaping @MainActor (URL) -> [UIActivity], onDone: @escaping @MainActor () -> Void) {
            self.activities = activities
            self.onDone = onDone
        }

        func safariViewController(_ controller: SFSafariViewController, activityItemsFor url: URL, title: String?) -> [UIActivity] {
            activities(url)
        }

        func safariViewControllerDidFinish(_ controller: SFSafariViewController) {
            onDone()
        }
    }
}
