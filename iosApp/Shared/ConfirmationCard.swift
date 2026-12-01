import SwiftUI

/// What the Share Extension shows (FR-006a): a compact card at the bottom, no buttons, closing by
/// itself. Announced to VoiceOver; fades instead of sliding with Reduce Motion.
struct ConfirmationCard: View {
    let message: ShareModel.Message?
    let onDismiss: () -> Void

    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    var body: some View {
        ZStack(alignment: .bottom) {
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture(perform: onDismiss)
                .accessibilityHidden(true)
            if let message {
                HStack(spacing: 12) {
                    Image(systemName: message.isProblem ? "exclamationmark.circle" : "checkmark.circle.fill")
                        .font(.title2)
                        .accessibilityHidden(true)
                    Text(message.text)
                        .font(.body.weight(.semibold))
                        .fixedSize(horizontal: false, vertical: true)
                }
                .padding(.horizontal, 20)
                .padding(.vertical, 16)
                .frame(maxWidth: 560)
                .glassEffect(in: .rect(cornerRadius: 24))
                .padding(16)
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier("share_confirmation")
                .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(reduceMotion ? .easeInOut(duration: 0.2) : .spring(duration: 0.35), value: message)
    }
}
