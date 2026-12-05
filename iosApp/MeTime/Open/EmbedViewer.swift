@preconcurrency import MeTimeCore
import SwiftUI
import WebKit

/// The embed viewer (feature 004 US2, contracts/embed-bridge.md): MeTime's own controls in one row at
/// the top, then the page the core built at full width below them, never under them (YouTube terms, R11).
/// The notice and can't-play messages take the player's place instead of covering it. Playback
/// starts only once the viewer is on screen; leaving the foreground pauses it and coming back
/// doesn't resume it (FR-024).
struct EmbedViewer: View {
    let plan: ViewerPlanEmbedded
    let session: ViewingSession
    let core: AppCore
    let onClose: () -> Void
    let onLeave: @MainActor (URL) -> Void
    let onOpenInApp: () -> Void
    let onOpenInBrowser: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.palette) private var palette
    @State private var noticePending: Bool
    @State private var cantShow: ViewerUpdateCantShow?
    @State private var finished = false
    @State private var started = false
    @State private var webView: WKWebView?
    @State private var html: String
    @State private var reload = 0
    @State private var markFailed = false
    /// A page open in MeTime's in-app browser over the viewer (links in a post, FR-031; a post to sign in for, FR-032).
    @State private var browsing: BrowsedPage?

    init(
        plan: ViewerPlanEmbedded, session: ViewingSession, core: AppCore, onClose: @escaping () -> Void,
        onLeave: @escaping @MainActor (URL) -> Void, onOpenInApp: @escaping () -> Void, onOpenInBrowser: @escaping () -> Void
    ) {
        self.plan = plan
        self.session = session
        self.core = core
        self.onClose = onClose
        self.onLeave = onLeave
        self.onOpenInApp = onOpenInApp
        self.onOpenInBrowser = onOpenInBrowser
        _noticePending = State(initialValue: plan.page.notice != nil && core.settings.current.value.youtubeNoticeAcceptedAt == nil)
        _html = State(initialValue: plan.page.html)
    }

    var body: some View {
        GeometryReader { window in content(window.size) }
    }

    private func content(_ window: CGSize) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.s) {
            controls
            if noticePending, let notice = plan.page.notice {
                ScrollView { EmbedNoticeView(notice: notice) { Task { await acceptNotice() } } }
            } else if !plan.tracksPlayback {
                // A post fills the rest of the screen and scrolls inside (tester's report, 2026-12-02).
                if let cantShow { cantShowView(cantShow) }
                playerView.frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: Tokens.Spacing.m) {
                        player(in: window)
                        if let cantShow { cantShowView(cantShow) }
                    }
                }
            }
        }
        .padding(.top, Tokens.Spacing.s)
        .background(Color(uiColor: .systemBackground))
        .sheet(item: $browsing) { page in
            InAppBrowser(url: page.url, activities: { _ in [] }, onDone: { browsing = nil }).ignoresSafeArea()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase != .active {
                webView?.pauseAllMediaPlayback {} // Also media MeTime's page can't reach (a post's video).
                webView?.evaluateJavaScript("window.metimePlayer && window.metimePlayer.pause()") { _, error in
                    if let error { AppModel.log.error("Pausing failed: \(String(describing: type(of: error)), privacy: .public)") }
                }
            }
        }
    }

    /// The page's shape, fitting the screen: at most 3/4 of its height, so more than half of it is
    /// visible when it starts (YouTube autoplay rule), and at least 200 × 200 points (YouTube RMF).
    /// A web view has no size of its own, so it gets one.
    private func player(in window: CGSize) -> some View {
        let ratio = CGFloat(plan.page.aspectRatio?.floatValue ?? 16 / 9)
        // A post (no shape) gets the full width and 3/4 of the screen, and scrolls inside.
        let post = plan.page.aspectRatio == nil
        let height = max(min(post ? window.height * 0.75 : window.width / ratio, window.height * 0.75), 200)
        let width = post ? window.width : min(max(height * ratio, 200), window.width)
        return playerView
            .frame(width: width, height: height)
            .frame(maxWidth: .infinity)
    }

    private var playerView: some View {
        EmbedWebView(
            page: plan.page,
            html: BuildOverrides.testEmbedHtml ?? html,
            onMessage: { message in Task { await handle(message) } },
            onLeave: { url in leave(url) },
            onCreated: { view in Task { @MainActor in webView = view } }
        )
        .id(reload)
        .background(Color.black)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("viewer_player")
    }

    /// MeTime's actions in one row at the top, above the player and never over it: close, then "Mark as
    /// finished", "Open in <app>" (a clearly labelled action of the source's, YouTube Developer Policies
    /// III.C.2) and "Open in browser"; on a narrow screen the two "Open in" choices share a menu.
    private var controls: some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.xs) {
            HStack(spacing: Tokens.Spacing.s) {
                Button(action: onClose) { Image(systemName: "xmark").font(.title2) }
                    .accessibilityLabel(String(localized: "Close"))
                    .accessibilityIdentifier("viewer_close")
                // All in one row when they fit; otherwise the "Open in" choices share one menu, so no
                // button is ever cut off at the screen's edge.
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: Tokens.Spacing.s) {
                        finishButton
                        openButtons
                    }
                    HStack(spacing: Tokens.Spacing.s) {
                        finishButton
                        Menu {
                            openButtons
                        } label: {
                            Text(String(localized: "Open in…"))
                        }
                        .accessibilityIdentifier("viewer_open_menu")
                    }
                }
                .buttonStyle(.bordered)
                // Primary text colour, so the labels meet WCAG AA on the tinted button background.
                .foregroundStyle(.primary)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, Tokens.Spacing.m)
            if markFailed {
                Text(String(localized: "Couldn't change the item. Try again."))
                    .padding(.horizontal, Tokens.Spacing.m)
                    .accessibilityIdentifier("viewer_mark_failed")
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("viewer_controls")
    }

    @ViewBuilder private var finishButton: some View {
        if finished {
            Label(String(localized: "Finished"), systemImage: "checkmark.circle.fill")
                .accessibilityIdentifier("viewer_finished")
        } else {
            Button(String(localized: "Mark as finished")) { Task { await markFinished() } }
                .accessibilityIdentifier("viewer_mark_finished")
        }
    }

    @ViewBuilder private var openButtons: some View {
        if let app = plan.app {
            Button(String(localized: "Open in \(app.name)"), action: onOpenInApp)
                .accessibilityIdentifier("viewer_open_in_app")
        }
        Button(String(localized: "Open in browser"), action: openInBrowser)
            .accessibilityIdentifier("viewer_open_in_browser")
    }

    /// Links in a post open in MeTime's browser over the viewer (FR-031); others as the coordinator says.
    private func leave(_ url: URL) {
        if plan.page.linkTarget == .inAppBrowser, ["https", "http"].contains(url.scheme?.lowercased() ?? "") {
            browse(url)
        } else {
            onLeave(url)
        }
    }

    private func openInAppBrowser() {
        if let url = URL(string: plan.url) { browse(url) }
    }

    /// iOS hands a link an installed app claims to that app, with no way to force a browser: for
    /// such a link MeTime's browser opens, whose own Safari button opens Safari (research R2).
    private func openInBrowser() {
        if let app = plan.app, app.claims(url: plan.url), ExternalApps.isInstalled(app), let url = URL(string: plan.url) {
            browse(url)
        } else {
            onOpenInBrowser()
        }
    }

    /// MeTime's browser over the viewer; a playing video or post stops first (batch 4 review).
    private func browse(_ url: URL) {
        webView?.pauseAllMediaPlayback {}
        browsing = BrowsedPage(url: url)
    }

    /// FR-007: what went wrong, then the fallbacks in the core's order.
    private func cantShowView(_ problem: ViewerUpdateCantShow) -> some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.s) {
            Text(problem.kind == .network
                 ? String(localized: "This needs a connection. Check your connection and try again.")
                 : String(localized: "This can't be shown here."))
            // What the top row already offers isn't repeated here.
            ForEach(problem.fallbacks.filter { $0 != .openInApp && $0 != .openInBrowser }, id: \.self) { fallback in
                switch fallback {
                case .tryAgain: Button(String(localized: "Try again")) { Task { await tryAgain() } }
                case .openInAppBrowser:
                    Button(String(localized: "Open in Me Time's browser"), action: openInAppBrowser)
                        .accessibilityIdentifier("viewer_open_in_app_browser")
                case .openInApp, .openInBrowser: EmptyView()
                }
            }
        }
        .buttonStyle(.bordered)
        .foregroundStyle(.primary)
        .padding(.horizontal, Tokens.Spacing.m)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("viewer_cant_show")
    }

    private func handle(_ message: String) async {
        let update: ViewerUpdate
        do {
            update = try await session.playerMessage(json: message, at: core.nowMillis())
        } catch {
            AppModel.log.error("A player message failed: \(String(describing: type(of: error)), privacy: .public)")
            return
        }
        switch onEnum(of: update) {
        case .cantShow(let problem): cantShow = problem
        case .finished: finished = true
        // Start once, now that the viewer is on screen and the player fits it (YouTube autoplay rule, R11).
        case .ready:
            cantShow = nil // Loaded after all (a slow connection, batch 4 review).
            if !started, scenePhase == .active {
                started = true
                webView?.evaluateJavaScript("window.metimePlayer && window.metimePlayer.play()") { _, error in
                    guard let error else { return }
                    AppModel.log.error("Starting playback failed: \(String(describing: type(of: error)), privacy: .public)")
                }
            }
        case .none: break
        }
    }

    private func acceptNotice() async {
        do {
            let now = KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: core.nowMillis())
            try await core.settings.acceptYouTubeNotice(at: now)
        } catch {
            AppModel.log.error("Saving the notice failed: \(String(describing: type(of: error)), privacy: .public)")
        }
        noticePending = false
    }

    /// Through the session, so nothing it saves later undoes it; a failure is said (invariant 12).
    private func markFinished() async {
        do {
            let result = try await session.markFinished(at: core.nowMillis())
            switch onEnum(of: result) {
            case .changed, .unchanged: finished = true
            case .failed: markFailed = true
            case .notFound: break // Deleted meanwhile, or the app restarted.
            }
        } catch {
            AppModel.log.error("Marking finished failed: \(String(describing: type(of: error)), privacy: .public)")
            markFailed = true
        }
    }

    /// Loads the player again from where it was, never from the opening place (batch 3 review).
    private func tryAgain() async {
        cantShow = nil
        do {
            if let page = try await session.reloadPage() { html = page.html }
        } catch {
            AppModel.log.error("Reloading failed: \(String(describing: type(of: error)), privacy: .public)")
        }
        started = false
        reload += 1
    }
}

/// FR-026: said once before the first video, in the player's place, never over it.
struct EmbedNoticeView: View {
    let notice: EmbedNotice
    let onContinue: () -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.s) {
            Text(String(localized: "Videos play through \(notice.service)")).font(.title2.bold())
            Text(String(localized: """
            Me Time plays these videos with \(notice.service)'s player, which loads from \(notice.service) and \
            follows its terms. By continuing you agree to \(notice.service)'s Terms of Service.
            """))
            if let terms = URL(string: notice.termsUrl) {
                Link(String(localized: "\(notice.service) Terms of Service"), destination: terms)
                    .accessibilityIdentifier("notice_terms")
            }
            if let privacy = URL(string: notice.privacyUrl) {
                Link(String(localized: "Google Privacy Policy"), destination: privacy)
                    .accessibilityIdentifier("notice_privacy")
            }
            Button(action: onContinue) {
                Text(String(localized: "Continue")).foregroundStyle(palette.onPrimary)
            }
                .buttonStyle(.borderedProminent)
                .tint(palette.primary)
                .accessibilityIdentifier("notice_continue")
        }
        .padding(.horizontal, Tokens.Spacing.m)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("viewer_notice")
    }
}

/// A page shown in the in-app browser over the viewer.
struct BrowsedPage: Identifiable {
    let id = UUID()
    let url: URL
}
