import SwiftUI

struct InsightsEmptyState: View {
    var body: some View {
        EmptyStateView(
            identifier: "empty_insights",
            illustration: "Illustration-insights",
            headline: String(localized: "See how you spend your me time"),
            message: String(
                localized: """
                As you enjoy what you’ve saved, Me Time will show which topics, formats and apps you love most. \
                It all stays on your device.
                """
            ),
            nextStep: String(localized: "Start by saving something you’d like to enjoy later.")
        )
    }
}
