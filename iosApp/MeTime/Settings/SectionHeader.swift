import SwiftUI

/// A Settings section title in the primary text colour: the Form's default secondary grey falls
/// just short of WCAG AA on the grouped background (found by the contrast audit).
struct SectionHeader: View {
    let title: String

    init(_ title: String) {
        self.title = title
    }

    var body: some View {
        Text(title)
            .font(.subheadline.weight(.semibold))
            // The label colour itself: inside a Form header, `.primary` is dimmed to the header style.
            .foregroundStyle(Color(uiColor: .label))
            .accessibilityAddTraits(.isHeader)
    }
}
