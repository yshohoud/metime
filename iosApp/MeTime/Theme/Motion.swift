import SwiftUI

/// Meaningful entrance motion that respects Reduce Motion (FR-015c, research.md R10).
private struct Entrance: ViewModifier {
    let index: Int
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var shown = false

    func body(content: Content) -> some View {
        content
            .opacity(reduceMotion || shown ? 1 : 0)
            .offset(y: reduceMotion || shown ? 0 : 16)
            .onAppear {
                guard !reduceMotion else { return }
                withAnimation(.spring(duration: Tokens.Motion.long, bounce: 0.3)
                    .delay(Double(index) * Tokens.Motion.entranceStagger)) {
                    shown = true
                }
            }
    }
}

extension View {
    /// Rises and fades in, staggered by `index`. With Reduce Motion on, the view is simply there.
    func entrance(_ index: Int) -> some View {
        modifier(Entrance(index: index))
    }
}
