@preconcurrency import MeTimeCore
import Observation
import SwiftUI

/// Opens items (feature 004, contracts/open-api.md): asks the core how, shows the viewer, and
/// tells the item's session when the viewer is shown, hidden and closed. One per Library window.
@MainActor
@Observable
final class OpenCoordinator {
    /// The viewer on screen.
    struct Presented: Identifiable {
        let id = UUID()
        let session: ViewingSession
        let url: URL
        let app: ExternalApp?
        /// Set when the item plays in the embed viewer rather than the in-app browser (feature 004 US2).
        let embed: ViewerPlanEmbedded?
    }

    /// Any way the viewer goes (Done, swiped away, the window closing) closes its session.
    var presented: Presented? {
        didSet {
            if let old = oldValue, old.id != presented?.id {
                Self.displayed.remove(old.session.itemId)
                closed(old)
            }
            if let presented { Self.displayed.insert(presented.session.itemId) }
        }
    }
    /// Items a viewer shows in any window (iPad), so a Reopened session is shown only where none is.
    private static var displayed: Set<String> = []
    /// A show's screen to push (feature 005): its card opens the show, not a viewer.
    var openedShow: String?
    /// A web link's announced feed to follow (feature 005 scenario 5.3): the add sheet opens with it.
    var followFeed: FollowFeed?
    /// The show opened from its card's "Sign in…": its screen opens with the sign-in sheet.
    @ObservationIgnored private var signInFor: String?

    func openShow(_ itemId: String, signIn: Bool = false) {
        signInFor = signIn ? itemId : nil
        openedShow = itemId
    }

    /// Whether [itemId]'s screen should start with signing in; asked once.
    func takeSignIn(_ itemId: String) -> Bool {
        defer { signInFor = nil }
        return signInFor == itemId
    }
    /// Something to tell the user after a tap that didn't open a viewer, or a failed change.
    private(set) var message: String?
    private let core: AppCore
    private var opening = false

    init(core: AppCore) {
        self.core = core
    }

    /// The window went away with its viewer still up (SwiftUI may not dismiss it first): close its session.
    isolated deinit {
        guard let presented else { return }
        Self.displayed.remove(presented.session.itemId)
        closed(presented)
    }

    func clearMessage() { message = nil }

    /// The user tapped [item]'s card (FR-001). A second tap while one is opening does nothing.
    func open(_ item: FeedItem) async {
        guard !opening, presented == nil else { return }
        opening = true
        defer { opening = false }
        let result: OpenResult
        do {
            result = try await core.opener.open(itemId: item.id, at: core.nowMillis())
        } catch {
            AppModel.log.error("Opening an item failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't open the item. Try again.")
            return
        }
        switch onEnum(of: result) {
        case .opened(let opened): await show(opened.session)
        // Another window shows it (iPad): one viewer per opening (edge case "Opening twice quickly"). If
        // none does (a window went away without closing its viewer), this window shows it (review, as Android).
        case .reopened(let reopened):
            if Self.displayed.contains(item.id) {
                message = String(localized: "This item is already open.")
            } else {
                await show(reopened.session)
            }
        case .notOpenable(let refused): message = Self.reason(refused.reason)
        case .failed(let failed):
            message = failed.reason == .outOfSpace
                ? String(localized: "Couldn't open the item: your device is out of space.")
                : String(localized: "Couldn't open the item. Try again.")
        case .notFound: break // Deleted meanwhile; the card is already gone.
        case .show(let show): openedShow = show.itemId
        }
    }

    /// "Mark all as seen" on a show's card (feature 005, FR-004).
    func markAllSeen(_ item: FeedItem) async {
        do {
            let result = try await core.shows.markAllSeen(itemId: item.id)
            if result is ChangeResultFailed { message = String(localized: "Couldn't change the item. Try again.") }
        } catch {
            AppModel.log.error("Marking a show seen failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't change the item. Try again.")
        }
    }

    /// The viewer went away.
    private func closed(_ presented: Presented) {
        let session = presented.session
        let now = core.nowMillis()
        Task { await Self.report { try await session.close(at: now) } }
    }

    /// The app left or came back to the foreground while a viewer was showing.
    func scenePhaseChanged(_ phase: ScenePhase) {
        guard let session = presented?.session else { return }
        let now = core.nowMillis()
        switch phase {
        case .active: Task { await Self.report { try await session.shown(at: now) } }
        case .inactive, .background: Task { await Self.report { try await session.hidden(at: now) } }
        @unknown default: break
        }
    }

    /// Mark as finished (true) or not finished (false), from the card's menu (FR-040).
    func markFinished(_ item: FeedItem, _ finished: Bool) async {
        let result: ChangeResult
        do {
            result = finished
                ? try await core.items.markFinished(itemId: item.id)
                : try await core.items.markNotFinished(itemId: item.id)
        } catch {
            AppModel.log.error("Marking an item failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't change the item. Try again.")
            return
        }
        if case .failed = onEnum(of: result) { message = String(localized: "Couldn't change the item. Try again.") }
    }

    /// The share sheet's extra actions for the page shown: "Open in browser", and "Open in <app>"
    /// when that app is installed (FR-006, FR-012).
    func activities(for presented: Presented, page: URL) -> [UIActivity] {
        let installed = presented.app.map(ExternalApps.isInstalled) ?? false
        var activities: [UIActivity] = []
        // iOS hands a link an installed app claims to that app, with no way to force a browser. On
        // such a page "Open in browser" would open the app, so it's left out there and the viewer's
        // own "Open in Safari" button stays (research R2, a platform limit).
        let claimed = SourceProfiles.shared.apps.contains { $0.claims(url: page.absoluteString) && ExternalApps.isInstalled($0) }
        if !claimed {
            activities.append(OpenInBrowserActivity { page in await UIApplication.shared.open(page) })
        }
        if let app = presented.app, installed, let address = presented.session.appAddress() {
            activities.insert(
                OpenInAppActivity(
                    name: app.name,
                    open: { await ExternalApps.open(address) },
                    failed: { [weak self] in
                        self?.message = String(localized: "Couldn't open it in the app. It may have been uninstalled.")
                    }
                ),
                at: 0
            )
        }
        return activities
    }

    private func show(_ session: ViewingSession) async {
        let target: (url: String, app: ExternalApp?)
        var embedded: ViewerPlanEmbedded?
        switch onEnum(of: session.plan) {
        case .inAppBrowser(let browser): target = (browser.url, browser.app)
        case .embedded(let embed):
            target = (embed.url, embed.app)
            embedded = embed
        case .notOpenable: return
        }
        if core.settings.current.value.openInSourceApp, await openInSourceApp(session, app: target.app) { return }
        guard let url = URL(string: target.url) else {
            // Opened but can't be shown: nothing stays open.
            await Self.report { try await session.close(at: core.nowMillis()) }
            message = String(localized: "Couldn't open the item. Try again.")
            return
        }
        presented = Presented(session: session, url: url, app: target.app, embed: embedded)
        await Self.report { try await session.shown(at: core.nowMillis()) }
    }

    /// "Open items in their apps" is on (FR-055): the item opens in its source app, at the player's
    /// place where the app takes one, and its session closes at once (MeTime can't see time spent in
    /// another app). False, so it opens in MeTime as usual, when the item has no app, the app isn't
    /// installed, or it wouldn't open.
    private func openInSourceApp(_ session: ViewingSession, app: ExternalApp?) async -> Bool {
        guard let app, ExternalApps.isInstalled(app), let address = session.appAddress() else { return false }
        guard await ExternalApps.open(address) else { return false }
        await Self.report { try await session.close(at: core.nowMillis()) }
        return true
    }

    /// A viewer report that fails is logged by kind; it never stops the viewer (contracts/open-api.md).
    private static func report(_ call: () async throws -> Void) async {
        do {
            try await call()
        } catch {
            AppModel.log.error("A viewer report failed: \(String(describing: type(of: error)), privacy: .public)")
        }
    }

    /// A page the embed tried to open goes where its source wants links to go (research R11, FR-031).
    func leave(_ url: URL, from presented: Presented) {
        guard let embed = presented.embed else { return }
        // Other links (an app's own, a store's) go to the system, never cancelled (R11).
        guard ["https", "http"].contains(url.scheme?.lowercased() ?? "") else {
            Task { await UIApplication.shared.open(url) }
            return
        }
        switch embed.page.linkTarget {
        case .sourceAppOrBrowser:
            Task {
                let installed = presented.app.map(ExternalApps.isInstalled) ?? false
                let opened = installed ? await ExternalApps.open(url.absoluteString) : false
                if !opened { await UIApplication.shared.open(url) }
            }
        case .inAppBrowser:
            break // The embed viewer opens these in MeTime's browser itself (EmbedViewer.leave).
        }
    }

    /// FR-025: the app when installed, otherwise its site; from the video's current place.
    func openInApp(_ presented: Presented) {
        let address = presented.session.appAddress() ?? presented.url.absoluteString
        Task {
            let installed = presented.app.map(ExternalApps.isInstalled) ?? false
            let opened = installed ? await ExternalApps.open(address) : false
            if !opened, let url = URL(string: address) { await UIApplication.shared.open(url) }
        }
    }

    private static func reason(_ reason: NotOpenableReason) -> String {
        switch reason {
        case .notAWebAddress: String(localized: "This item's address isn't a web address, so Me Time can't open it.")
        case .localFileNotSupportedYet: String(localized: "Files from your folders can't be opened yet.")
        case .unavailable: String(localized: "This item is unavailable")
        }
    }
}

/// A feed to follow from a saved page, as a sheet item.
struct FollowFeed: Identifiable, Equatable {
    let address: String
    var id: String { address }
}
