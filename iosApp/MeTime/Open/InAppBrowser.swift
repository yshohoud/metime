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

/// The in-app browser presented by UIKit over whatever is on top (a sheet included). Inside a
/// SwiftUI sheet, SFSafariViewController's own dismissal plus the sheet's state change would close
/// the sheet under it too (feature 005 US3).
@MainActor
enum InAppBrowserPresenter {
    /// Ends once, however the browser closes (its button, a swipe); kept alive by the browser.
    private final class Delegate: NSObject, @preconcurrency SFSafariViewControllerDelegate,
        @preconcurrency UIAdaptivePresentationControllerDelegate {
        private var onDone: (@MainActor () -> Void)?
        init(onDone: @escaping @MainActor () -> Void) { self.onDone = onDone }

        func finish() {
            let done = onDone
            onDone = nil
            done?()
        }

        func safariViewControllerDidFinish(_ controller: SFSafariViewController) { finish() }

        func presentationControllerDidDismiss(_ presentationController: UIPresentationController) { finish() }

        /// A sheet in landscape on iPhone too: what's under it stays on screen.
        func adaptivePresentationStyle(
            for controller: UIPresentationController,
            traitCollection: UITraitCollection
        ) -> UIModalPresentationStyle { .none }
    }

    private static var delegateKey: UInt8 = 0

    /// Shows [url] over [anchor]'s window (else the key window); [onDone] runs once when it closes.
    /// Returns false when nothing could be shown (no window, another presentation under way, not http(s)).
    @discardableResult
    static func present(_ url: URL, from anchor: UIView? = nil, onDone: @escaping @MainActor () -> Void = {}) -> Bool {
        guard ["http", "https"].contains(url.scheme?.lowercased() ?? "") else { return false }
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        let window = anchor?.window ?? scenes.filter { $0.activationState == .foregroundActive }
            .flatMap(\.windows).first { $0.isKeyWindow }
        guard var top = window?.rootViewController else { return false }
        while let presented = top.presentedViewController, !presented.isBeingDismissed { top = presented }
        guard !top.isBeingPresented, top.transitionCoordinator == nil else { return false }
        let configuration = SFSafariViewController.Configuration()
        configuration.entersReaderIfAvailable = false
        let browser = SFSafariViewController(url: url, configuration: configuration)
        browser.dismissButtonStyle = .close
        browser.modalPresentationStyle = .pageSheet
        let delegate = Delegate(onDone: onDone)
        browser.delegate = delegate
        browser.presentationController?.delegate = delegate
        objc_setAssociatedObject(browser, &delegateKey, delegate, .OBJC_ASSOCIATION_RETAIN_NONATOMIC)
        top.present(browser, animated: true)
        return true
    }
}
