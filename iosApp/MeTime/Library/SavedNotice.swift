import SwiftUI

/// What the Library says after "Add item" saved a link (feature 005 FR-012).
struct SavedNotice: Equatable {
    let alreadySaved: Bool
    /// Each save is its own notice, so a second one shows for its full time.
    private let id = UUID()

    init(alreadySaved: Bool) {
        self.alreadySaved = alreadySaved
    }

    /// The same words as after a share.
    var text: String {
        alreadySaved ? String(localized: "Item was already in Me Time") : String(localized: "Saved to Me Time")
    }
}

/// A small capsule at the bottom that goes by itself, and is announced by VoiceOver.
struct SavedNoticeCapsule: View {
    private static let seconds: Double = 4

    let notice: SavedNotice
    let onEnd: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    private var shape: AnyShape {
        typeSize.isAccessibilitySize ? AnyShape(.rect(cornerRadius: 24)) : AnyShape(.capsule)
    }

    var body: some View {
        Text(notice.text)
            .font(.subheadline)
            .fixedSize(horizontal: false, vertical: true)
            .padding(.horizontal, Tokens.Spacing.m)
            .padding(.vertical, Tokens.Spacing.s)
            .glassEffect(.regular, in: shape)
            .padding(.horizontal)
            .padding(.bottom, Tokens.Spacing.s)
            .accessibilityIdentifier("saved_notice")
            .task(id: notice) {
                // High: VoiceOver is reading the screen again as the sheet closes.
                var announcement = AttributedString(notice.text)
                announcement.accessibilitySpeechAnnouncementPriority = .high
                AccessibilityNotification.Announcement(announcement).post()
                do {
                    try await Task.sleep(for: .seconds(Self.seconds))
                } catch {
                    return // Replaced by a newer notice, or the Library left the screen.
                }
                onEnd()
            }
    }
}
