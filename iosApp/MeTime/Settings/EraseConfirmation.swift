import SwiftUI

/// Two deliberate steps before erasing (T099, FR-022): first what will be deleted (and that the
/// user's own folders aren't touched), then a final confirmation.
struct EraseConfirmation: ViewModifier {
    @Binding var isPresented: Bool
    let onErase: () -> Void
    @State private var confirming = false

    func body(content: Content) -> some View {
        content
            .alert(String(localized: "Erase all data?"), isPresented: $isPresented) {
                Button(String(localized: "Cancel"), role: .cancel) {}
                Button(String(localized: "Continue")) { confirming = true }
                    .accessibilityIdentifier("button_erase_continue")
            } message: {
                Text(String(localized: """
                This permanently deletes from this device: every saved item with its notes, your playlists, your viewing \
                history and insights, your settings, and the backups and repair copies Me Time keeps.

                Files in your own folders aren’t touched. If you want a copy, export your library first.
                """))
            }
            .confirmationDialog(
                String(localized: "Erase everything now?"),
                isPresented: $confirming,
                titleVisibility: .visible
            ) {
                Button(String(localized: "Erase"), role: .destructive, action: onErase)
                    .accessibilityIdentifier("button_erase_confirm")
                Button(String(localized: "Cancel"), role: .cancel) {}
            } message: {
                Text(String(localized: "This can’t be undone."))
            }
    }
}

extension View {
    func eraseConfirmation(isPresented: Binding<Bool>, onErase: @escaping () -> Void) -> some View {
        modifier(EraseConfirmation(isPresented: isPresented, onErase: onErase))
    }
}
