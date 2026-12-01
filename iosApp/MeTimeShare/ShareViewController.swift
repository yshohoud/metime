import SwiftUI
import UIKit

/// MeTime's Share Extension (feature 003, contracts/share-entry.md): saves what was shared with no
/// further step, shows a brief confirmation and returns the user to the app they were in.
final class ShareViewController: UIViewController {
    /// How long a confirmation stays; problems stay long enough to read, longer with VoiceOver.
    private static let savedSeconds: Double = 0.8
    private static let problemSeconds: Double = 6
    private static let voiceOverProblemSeconds: Double = 10

    private var message: ShareModel.Message?
    private var host: UIHostingController<ConfirmationCard>?
    private var finished = false
    private var closing: Task<Void, Never>?

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .clear
        let host = UIHostingController(rootView: ConfirmationCard(message: nil, onDismiss: { [weak self] in self?.finish() }))
        host.view.backgroundColor = .clear
        addChild(host)
        host.view.frame = view.bounds
        host.view.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        view.addSubview(host.view)
        host.didMove(toParent: self)
        self.host = host

        let items = (extensionContext?.inputItems as? [NSExtensionItem]) ?? []
        let appGroup = SharedNames.appGroupId
        let version = Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "0"
        Task { @MainActor in
            let payload = await ShareModel.payload(from: items)
            let model = ShareModel(core: ShareModel.makeCore(appGroup: appGroup), appGroup: appGroup, version: version)
            let message = await model.save(payload)
            closing = Task { await model.finishSaving() }
            show(message)
        }
    }

    private func show(_ message: ShareModel.Message) {
        self.message = message
        host?.rootView = ConfirmationCard(message: message, onDismiss: { [weak self] in self?.finish() })
        UIAccessibility.post(notification: .announcement, argument: message.text)
        let seconds =
            if !message.isProblem {
                Self.savedSeconds
            } else if UIAccessibility.isVoiceOverRunning {
                Self.voiceOverProblemSeconds
            } else {
                Self.problemSeconds
            }
        Task { @MainActor [weak self] in
            do {
                try await Task.sleep(for: .seconds(seconds))
            } catch {
                return // Cancelled: the extension is already closing.
            }
            self?.finish()
        }
    }

    private func finish() {
        // Not before the save has finished: closing early could stop it midway.
        guard !finished, message != nil else { return }
        finished = true
        let closing = closing
        // The card goes at once; the extension waits out of sight while its library work ends.
        UIView.animate(withDuration: 0.2) { self.view.alpha = 0 }
        Task { @MainActor [weak self] in
            // The library is let go before iOS may suspend the extension (0xdead10cc).
            await closing?.value
            self?.extensionContext?.completeRequest(returningItems: nil)
        }
    }
}
