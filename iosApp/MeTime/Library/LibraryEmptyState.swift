import SwiftUI

struct LibraryEmptyState: View {
    var body: some View {
        EmptyStateView(
            identifier: "empty_library",
            illustration: "Illustration-library",
            headline: String(localized: "Your me time starts here"),
            message: String(localized: "Save videos, podcasts and articles for later by sharing them to Me Time from any app."),
            nextStep: String(localized: "In another app, tap Share, then choose Me Time."),
            tip: String(localized: """
                Tip: To keep Me Time at the front of the share list, scroll the apps to the end, \
                tap More, then Edit, and add Me Time to Favorites.
                """)
        )
    }
}
