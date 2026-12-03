import SwiftUI

/// An area with no content (FR-005, FR-015a, FR-015d): illustration, large expressive headline,
/// explanation and a palette-tinted next step, with a staggered entrance that is off
/// under Reduce Motion. The tab bar and sidebar keep their Liquid Glass materials.
struct EmptyStateView: View {
    let identifier: String
    let illustration: String
    let headline: String
    let message: String
    let nextStep: String
    /// A smaller line under the next step, for example how to keep MeTime handy in the share sheet.
    var tip: String?

    @Environment(\.palette) private var palette

    var body: some View {
        ScrollView {
            VStack(spacing: Tokens.Spacing.m) {
                Image(illustration)
                    .resizable()
                    .scaledToFit()
                    .frame(maxWidth: Tokens.Layout.illustrationSize, maxHeight: Tokens.Layout.illustrationSize)
                    .foregroundStyle(palette.primary)
                    .accessibilityHidden(true)
                    .entrance(0)
                Text(headline)
                    .font(.meTimeDisplay)
                    .foregroundStyle(.primary)
                    .accessibilityAddTraits(.isHeader)
                    .entrance(1)
                Text(message)
                    .font(.meTimeBody)
                    .foregroundStyle(.primary)
                    .entrance(2)
                Text(nextStep)
                    .font(.meTimeTitle)
                    .foregroundStyle(palette.onContainer)
                    .padding(.horizontal, Tokens.Spacing.l)
                    .padding(.vertical, Tokens.Spacing.s)
                    .background(palette.container, in: .rect(cornerRadius: Tokens.Radius.l))
                    .entrance(3)
                if let tip {
                    Text(tip)
                        .font(.footnote)
                        // Primary, not secondary: secondary footnote text falls just short of the
                        // contrast audit on the system background.
                        .foregroundStyle(.primary)
                        .entrance(4)
                }
            }
            .multilineTextAlignment(.center)
            .padding(.horizontal, Tokens.Spacing.l)
            .padding(.vertical, Tokens.Spacing.xxl)
            .frame(maxWidth: Tokens.Layout.readableWidth)
            .frame(maxWidth: .infinity)
        }
        // The system background, as native iOS screens use. Xcode's contrast audit misjudges text over
        // tinted or blurred backdrops, so the palette shows in the illustration and next step instead.
        .accessibilityIdentifier(identifier)
    }
}
