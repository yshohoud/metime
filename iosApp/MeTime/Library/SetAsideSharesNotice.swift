@preconcurrency import MeTimeCore
import SwiftUI

/// Shares that couldn't be saved and were set aside (T076a, invariant 6): the user is told, once,
/// with what to do. The shares are kept for export or support. Checked each time the Library shows.
struct SetAsideSharesNotice: ViewModifier {
    @Environment(AppModel.self) private var app
    /// Set-aside shares the user hasn't been told about yet.
    @State private var unseen = 0

    func body(content: Content) -> some View {
        content
            .safeAreaInset(edge: .top) {
                if unseen > 0 {
                    SetAsideSharesBanner(count: unseen) {
                        let seen = Int32(unseen)
                        unseen = 0
                        let capture = app.core.capture
                        Task {
                            do {
                                try await capture.acknowledgeSetAside(seen: seen)
                            } catch {
                                AppModel.log.error("Recording the notice failed: \(String(describing: type(of: error)), privacy: .public)")
                            }
                        }
                    }
                }
            }
            .task {
                do {
                    unseen = Int(try await app.core.capture.unseenSetAside())
                    if unseen > 0 {
                        // Announced when it appears, as Android's live region does (invariant 18).
                        UIAccessibility.post(
                            notification: .announcement,
                            argument: String(localized: "\(unseen) shares couldn't be saved. Please share them again.")
                        )
                    }
                } catch {
                    AppModel.log.error("Reading set-aside shares failed: \(String(describing: type(of: error)), privacy: .public)")
                }
            }
    }
}

extension View {
    func setAsideSharesNotice() -> some View { modifier(SetAsideSharesNotice()) }
}

struct SetAsideSharesBanner: View {
    let count: Int
    let onDismiss: () -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: "info.circle")
                .accessibilityHidden(true)
            Text("\(count) shares couldn't be saved. Please share them again.")
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(String(localized: "Dismiss"), action: onDismiss)
                .font(.subheadline.bold())
                .foregroundStyle(.primary)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(.rect)
        }
        .padding(12)
        .foregroundStyle(palette.onSurface)
        .background {
            RoundedRectangle(cornerRadius: 14).fill(palette.surface)
            RoundedRectangle(cornerRadius: 14).fill(.blue.opacity(0.14))
        }
        .padding(.horizontal)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("banner_set_aside_shares")
    }
}
