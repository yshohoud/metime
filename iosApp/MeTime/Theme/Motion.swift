import SwiftUI

/// Meaningful entrance motion that respects Reduce Motion (FR-015c, research.md R10).
struct Entrance: ViewModifier {
    let index: Int
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @Environment(\.entranceMotionEnabled) private var enabled
    @State private var shown = false

    private var reduceMotion: Bool { Entrance.isStill(reduceMotion: systemReduceMotion, enabled: enabled) }

    /// With Reduce Motion on (or entrance motion disabled), content is simply there: no fade, no rise.
    static func isStill(reduceMotion: Bool, enabled: Bool) -> Bool { reduceMotion || !enabled }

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

extension EnvironmentValues {
    /// Off in snapshot tests, which capture a single frame.
    @Entry var entranceMotionEnabled = true
}
