import UIKit

/// "Open in <app>" in the in-app browser's share sheet (FR-012, research R2): SFSafariViewController
/// can't show MeTime's own buttons, so the option goes in its share options.
/// UIKit creates, performs and finishes activities on the main thread, so sending one to a
/// main-actor task is safe.
final class OpenInAppActivity: UIActivity, @unchecked Sendable {
    private let name: String
    private let open: @MainActor () async -> Bool
    private let failed: @MainActor () -> Void

    init(name: String, open: @escaping @MainActor () async -> Bool, failed: @escaping @MainActor () -> Void) {
        self.name = name
        self.open = open
        self.failed = failed
    }

    override var activityType: UIActivity.ActivityType? { UIActivity.ActivityType("app.metime.open-in-app") }
    override var activityTitle: String? { String(localized: "Open in \(name)") }
    override var activityImage: UIImage? { UIImage(systemName: "arrow.up.forward.app") }
    override static var activityCategory: UIActivity.Category { .action }
    override func canPerform(withActivityItems activityItems: [Any]) -> Bool { true }

    override func perform() {
        Task { @MainActor [open, failed] in
            let opened = await open()
            if !opened { failed() }
            self.activityDidFinish(opened)
        }
    }
}

/// "Open in browser" (FR-006): hands the page currently shown, which the share sheet passes in,
/// to the system, which opens it in the user's default browser.
final class OpenInBrowserActivity: UIActivity, @unchecked Sendable {
    private var page: URL?
    private let open: @MainActor (URL) async -> Bool

    init(open: @escaping @MainActor (URL) async -> Bool) {
        self.open = open
    }

    override var activityType: UIActivity.ActivityType? { UIActivity.ActivityType("app.metime.open-in-browser") }
    override var activityTitle: String? { String(localized: "Open in browser") }
    override var activityImage: UIImage? { UIImage(systemName: "safari") }
    override static var activityCategory: UIActivity.Category { .action }

    override func canPerform(withActivityItems activityItems: [Any]) -> Bool {
        activityItems.contains { Self.webAddress($0) != nil }
    }

    override func prepare(withActivityItems activityItems: [Any]) {
        page = activityItems.lazy.compactMap { Self.webAddress($0) }.first
    }

    override func perform() {
        guard let page else {
            activityDidFinish(false)
            return
        }
        Task { @MainActor [open] in
            self.activityDidFinish(await open(page))
        }
    }

    /// Only web addresses are handed on (FR-003).
    static func webAddress(_ item: Any) -> URL? {
        guard let url = item as? URL, let scheme = url.scheme?.lowercased(), scheme == "https" || scheme == "http" else {
            return nil
        }
        return url
    }
}
