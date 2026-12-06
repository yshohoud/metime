@preconcurrency import MeTimeCore
import SwiftUI
import WebKit

/// MeTime's reader for posts and show notes (feature 005 T054, research R10, FR-050, FR-051): the
/// core's sanitised page in a web view with JavaScript off, a non-persistent data store and no
/// file access. A tapped link opens the in-app browser; a summary-only post offers the full post on
/// the web (scenario 3.3). [session] is told when the reader is on screen, for the reading rules.
struct ReaderView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.scenePhase) private var scenePhase
    let page: EpisodePage
    /// Nil for show notes: nothing is recorded, and there's no "summary" of a post.
    let session: ReadingSession?
    /// The browser covers the reader: that time isn't reading here (US3 review).
    @State private var isCovered = false
    @State private var webView: UIView?

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if session != nil, !page.isFull, let web = webURL {
                    SummaryBanner { browse(web) }
                }
                ReaderWebView(html: page.html, onView: { webView = $0 }, onLink: { url in
                    if url.scheme == "mailto" {
                        UIApplication.shared.open(url)
                    } else {
                        browse(url)
                    }
                })
                .accessibilityIdentifier("reader")
            }
            .navigationTitle(page.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "Done")) { dismiss() }.accessibilityIdentifier("reader_done")
                }
                if let web = webURL {
                    ToolbarItem(placement: .primaryAction) {
                        Button(String(localized: "Open in browser"), systemImage: "safari") { browse(web) }
                            .accessibilityIdentifier("reader_open_browser")
                    }
                }
            }
        }
        .task { await report { try await $0.shown(at: Self.now) } }
        .onChange(of: scenePhase) { _, phase in
            Task {
                if phase == .active, !isCovered {
                    await report { try await $0.shown(at: Self.now) }
                } else {
                    await report { try await $0.hidden(at: Self.now) }
                }
            }
        }
    }

    /// The browser covers the reader: that time isn't reading here.
    private func browse(_ url: URL) {
        let shown = InAppBrowserPresenter.present(url, from: webView) {
            isCovered = false
            Task { await report { try await $0.shown(at: Self.now) } }
        }
        guard shown else { return }
        isCovered = true
        Task { await report { try await $0.hidden(at: Self.now) } }
    }

    private var webURL: URL? { page.webUrl.flatMap(URL.init(string:)) }

    private static var now: Int64 { Int64(Date.now.timeIntervalSince1970 * 1_000) }

    private func report(_ fact: (ReadingSession) async throws -> Void) async {
        guard let session else { return }
        do {
            try await fact(session)
        } catch {
            AppModel.log.error("Reading couldn't be recorded: \(String(describing: type(of: error)), privacy: .public)")
        }
    }
}

/// "This is a summary" with the way to the whole post (scenario 3.3).
private struct SummaryBanner: View {
    let onOpen: () -> Void

    var body: some View {
        HStack(spacing: Tokens.Spacing.s) {
            Text(String(localized: "This is a summary. Read the full post on the web."))
                .font(.subheadline)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(String(localized: "Open in browser"), action: onOpen)
                .buttonStyle(.bordered)
                .accessibilityIdentifier("reader_summary_open")
        }
        .padding(Tokens.Spacing.m)
        .background(.quaternary)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("reader_summary")
    }
}

/// The locked web view: no script, no stored data, nothing loaded but the given page and its
/// https pictures (the page's own CSP); every navigation is handed to [onLink] instead.
private struct ReaderWebView: UIViewRepresentable {
    let html: String
    let onView: @MainActor (UIView) -> Void
    let onLink: @MainActor (URL) -> Void

    func makeCoordinator() -> Coordinator { Coordinator(onLink: onLink) }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = .nonPersistent()
        configuration.defaultWebpagePreferences.allowsContentJavaScript = false
        configuration.preferences.javaScriptCanOpenWindowsAutomatically = false
        configuration.dataDetectorTypes = []
        configuration.allowsInlineMediaPlayback = false
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.navigationDelegate = context.coordinator
        view.isOpaque = false
        view.backgroundColor = .systemBackground
        view.allowsLinkPreview = false
        view.loadHTMLString(html, baseURL: nil)
        Task { @MainActor in onView(view) }
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {
        context.coordinator.onLink = onLink
    }

    @MainActor
    final class Coordinator: NSObject, WKNavigationDelegate {
        var onLink: @MainActor (URL) -> Void

        init(onLink: @escaping @MainActor (URL) -> Void) { self.onLink = onLink }

        func webView(_ webView: WKWebView, decidePolicyFor action: WKNavigationAction) async -> WKNavigationActionPolicy {
            // The page itself (loaded from a string, no base) is the only navigation allowed.
            guard let url = action.request.url, url.absoluteString != "about:blank" else { return .allow }
            if action.navigationType == .linkActivated, ["https", "http", "mailto"].contains(url.scheme?.lowercased() ?? "") {
                onLink(url)
            }
            return .cancel
        }
    }
}
