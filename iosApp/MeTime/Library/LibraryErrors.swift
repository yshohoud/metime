import SwiftUI

/// Nothing could be read: say so plainly, with Try again (research.md R11, Constitution XI). The
/// library itself isn't touched.
struct FeedErrorScreen: View {
    let retry: () -> Void

    var body: some View {
        VStack(spacing: Tokens.Spacing.m) {
            Text(String(localized: "Your library couldn’t be loaded"))
                .font(.title2.weight(.semibold))
            Text(String(localized: "Your saved items are safe. Try again, and if it keeps happening, restart Me Time."))
                .font(.body)
            Button(String(localized: "Try again"), action: retry)
                .buttonStyle(.borderedProminent)
                .accessibilityIdentifier("button_feed_retry")
        }
        .multilineTextAlignment(.center)
        .frame(maxWidth: Tokens.Layout.readableWidth)
        .padding(Tokens.Spacing.l)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("screen_feed_error")
    }
}

/// Part of the library couldn't be read: keep what's shown, say so at the top, offer Try again.
struct FeedErrorBanner: View {
    let retry: () -> Void

    var body: some View {
        HStack(spacing: Tokens.Spacing.s) {
            Text(String(localized: "Some of your library couldn’t be loaded."))
                .font(.subheadline)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(String(localized: "Try again"), action: retry)
                .accessibilityIdentifier("button_feed_retry")
        }
        .padding(.horizontal, Tokens.Spacing.m)
        .padding(.vertical, Tokens.Spacing.xs)
        .background(.regularMaterial)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("banner_feed_error")
    }
}
