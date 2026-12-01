import SwiftUI

struct LibraryEmptyState: View {
    var body: some View {
        EmptyStateView(
            identifier: "empty_library",
            illustration: "Illustration-library",
            headline: String(localized: "Your me time starts here"),
            message: String(localized: "Save videos, podcasts and articles for later by sharing them to MeTime from any app."),
            nextStep: String(localized: "In another app, tap Share, then choose MeTime."),
            tip: String(localized: """
                Tip: To keep MeTime at the front of the share list, scroll the apps to the end, \
                tap More, then Edit, and add MeTime to Favorites.
                """)
        )
    }
}
