import SwiftUI

/// Headline, explanation and next step for an area with no content (FR-005). Restyled in US2.
struct EmptyStateView: View {
    let identifier: String
    let headline: String
    let message: String
    let nextStep: String

    var body: some View {
        ScrollView {
            VStack(spacing: 16) {
                Text(headline)
                    .font(.largeTitle.bold())
                    .accessibilityAddTraits(.isHeader)
                Text(message)
                    .font(.body)
                Text(nextStep)
                    .font(.headline)
                    .foregroundStyle(.tint)
            }
            .multilineTextAlignment(.center)
            .padding(.horizontal, 24)
            .padding(.vertical, 48)
            .frame(maxWidth: 640)
            .frame(maxWidth: .infinity)
        }
        .accessibilityIdentifier(identifier)
    }
}
