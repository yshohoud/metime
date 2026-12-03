@preconcurrency import MeTimeCore
import SwiftUI
import WebKit

/// The embed viewer's web view (contracts/embed-bridge.md). It loads only the page the core built,
/// with the page's base address as its origin (the app identification YouTube requires, research
/// R4). Messages are accepted only from the main frame on that origin; any page the player or post
/// tries to open is handed on, never loaded here; subframes and what they load are never filtered
/// (research R11). YouTube's cookies stay as YouTube sets them (default store); posts keep none.
struct EmbedWebView: UIViewRepresentable {
    let page: EmbedPage
    let html: String
    let onMessage: @MainActor (String) -> Void
    let onLeave: @MainActor (URL) -> Void
    let onCreated: @MainActor (WKWebView) -> Void

    func makeCoordinator() -> Coordinator {
        Coordinator(baseURL: URL(string: page.baseUrl), onMessage: onMessage, onLeave: onLeave)
    }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.websiteDataStore = page.keepsCookies ? .default() : .nonPersistent()
        configuration.allowsInlineMediaPlayback = true
        configuration.allowsPictureInPictureMediaPlayback = false // FR-024.
        configuration.mediaTypesRequiringUserActionForPlayback = [] // Plays only when MeTime asks, once on screen.
        configuration.preferences.isElementFullscreenEnabled = true
        configuration.userContentController.add(context.coordinator, contentWorld: .page, name: "metime")
        let view = WKWebView(frame: .zero, configuration: configuration)
        view.navigationDelegate = context.coordinator
        view.uiDelegate = context.coordinator
        view.isOpaque = false
        view.backgroundColor = .black
        view.scrollView.isScrollEnabled = page.aspectRatio == nil // A post scrolls; a player doesn't.
        view.loadHTMLString(html, baseURL: URL(string: page.baseUrl))
        onCreated(view)
        return view
    }

    func updateUIView(_ view: WKWebView, context: Context) {}

    static func dismantleUIView(_ view: WKWebView, coordinator: Coordinator) {
        view.configuration.userContentController.removeScriptMessageHandler(forName: "metime", contentWorld: .page)
        view.loadHTMLString("", baseURL: nil)
    }

    @MainActor
    final class Coordinator: NSObject, WKScriptMessageHandler, WKNavigationDelegate, WKUIDelegate {
        private let baseURL: URL?
        private let onMessage: @MainActor (String) -> Void
        private let onLeave: @MainActor (URL) -> Void

        init(baseURL: URL?, onMessage: @escaping @MainActor (String) -> Void, onLeave: @escaping @MainActor (URL) -> Void) {
            self.baseURL = baseURL
            self.onMessage = onMessage
            self.onLeave = onLeave
        }

        /// Only the page's own main frame speaks for it (FR-052).
        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            let origin = message.frameInfo.securityOrigin
            guard message.frameInfo.isMainFrame, origin.protocol == "https", origin.host == baseURL?.host(),
                  let text = message.body as? String else { return }
            onMessage(text)
        }

        func webView(
            _ webView: WKWebView, decidePolicyFor action: WKNavigationAction
        ) async -> WKNavigationActionPolicy {
            // Never filter the player's own frames (ads, YouTube terms, research R11).
            guard action.targetFrame?.isMainFrame ?? true else { return .allow }
            guard let url = action.request.url else { return .cancel }
            if isPage(url) || url.absoluteString == "about:blank" { return .allow }
            // Another app's link only on a tap: content mustn't open apps by itself (batch 3 review).
            let web = ["https", "http"].contains(url.scheme?.lowercased() ?? "")
            if !web && action.navigationType != .linkActivated { return .cancel }
            onLeave(url)
            return .cancel
        }

        /// The page itself: the same scheme and host, with an empty or root path.
        private func isPage(_ url: URL) -> Bool {
            url.scheme == baseURL?.scheme && url.host() == baseURL?.host() && ["", "/"].contains(url.path())
        }

        /// New windows (`target=_blank`) are handed on like any other page.
        func webView(
            _ webView: WKWebView, createWebViewWith configuration: WKWebViewConfiguration,
            for action: WKNavigationAction, windowFeatures: WKWindowFeatures
        ) -> WKWebView? {
            if let url = action.request.url { onLeave(url) }
            return nil
        }
    }
}
