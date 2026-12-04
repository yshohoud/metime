@preconcurrency import MeTimeCore
import SwiftUI

/// Feature 003 US6 (FR-028–FR-031, research.md R10): after a delete, a small capsule at the bottom
/// offers Undo for 6 s (longer while VoiceOver runs). The delete is also registered with the
/// window's UndoManager, so shake-to-undo works too.
struct UndoCapsule: View {
    let title: String
    let onUndo: () -> Void
    @Environment(\.dynamicTypeSize) private var typeSize

    /// A pill, or at accessibility sizes, where the text wraps to several lines, a rounded
    /// rectangle so every line stays on the glass (review).
    private var shape: AnyShape {
        typeSize.isAccessibilitySize ? AnyShape(.rect(cornerRadius: 24)) : AnyShape(.capsule)
    }

    var body: some View {
        HStack(spacing: Tokens.Spacing.m) {
            // No line limit, so nothing is clipped at large text sizes; a long title is shortened instead.
            Text("Deleted \u{201C}\(Self.shortened(title))\u{201D}")
                .font(.subheadline)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            // Primary, not the accent colour: over glass on a bright card the tint fell below
            // AA contrast (iPad audit); bold sets it apart from the message.
            Button(String(localized: "Undo"), action: onUndo)
                .font(.subheadline.bold())
                .foregroundStyle(.primary)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(.rect)
                .accessibilityIdentifier("undo_delete")
        }
        .padding(.horizontal, Tokens.Spacing.m)
        .padding(.vertical, Tokens.Spacing.xs)
        .glassEffect(.regular, in: shape)
        .padding(.horizontal)
        .padding(.bottom, Tokens.Spacing.s)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("undo_capsule")
    }

    /// How long the capsule stays: 6 s, longer while VoiceOver runs so there's time to reach it.
    /// Debug builds may lengthen it for UI tests (`-metime-undo-seconds`).
    static var seconds: Double { BuildOverrides.undoSeconds ?? (UIAccessibility.isVoiceOverRunning ? 15 : 6) }

    static let maxTitleLength = 40

    /// [title] cut to [maxTitleLength] characters, with an ellipsis when it was longer.
    static func shortened(_ title: String) -> String {
        guard title.count > maxTitleLength else { return title }
        return title.prefix(maxTitleLength - 1).trimmingCharacters(in: .whitespaces) + "\u{2026}"
    }
}

/// What the Library shows after deleting an item, and how to undo it.
@MainActor
@Observable
final class DeleteUndo {
    struct Offer: Equatable {
        let itemId: String
        let title: String
        let serial: Int
    }

    private(set) var offer: Offer?
    private(set) var failure: String?
    private var serial = 0
    private let items: LibraryItems

    init(items: LibraryItems) {
        self.items = items
    }

    /// Deletes the item, offers Undo and registers it with [undoManager] (FR-028, FR-029).
    func delete(_ item: FeedItem, undoManager: UndoManager?) async {
        let result: DeleteResult
        do {
            result = try await items.delete(itemId: item.id)
        } catch {
            AppModel.log.error("Deleting an item failed: \(String(describing: type(of: error)), privacy: .public)")
            failure = String(localized: "Couldn't delete this item. Try again.")
            return
        }
        switch onEnum(of: result) {
        case .deleted:
            serial += 1
            let offer = Offer(itemId: item.id, title: CardText.title(item), serial: serial)
            self.offer = offer
            UIAccessibility.post(notification: .announcement, argument: String(localized: "Deleted. Undo is available."))
            undoManager?.registerUndo(withTarget: self) { undo in
                Task { @MainActor in await undo.undo(offer) }
            }
            undoManager?.setActionName(String(localized: "Delete"))
            let seconds = UndoCapsule.seconds
            Task { @MainActor [weak self, weak undoManager] in
                do {
                    try await Task.sleep(for: .seconds(seconds))
                } catch {
                    return // Cancelled: nothing to hide.
                }
                guard let self, self.offer == offer else { return }
                // The offer has ended: the delete is final, for shake-to-undo too (FR-030).
                self.offer = nil
                undoManager?.removeAllActions(withTarget: self)
            }
        case .notFound:
            break // Already gone (deleted elsewhere).
        case .failed(let failed):
            failure = failed.reason == .outOfSpace
                ? String(localized: "Couldn't delete: your device is out of storage. Free up some space and try again.")
                : String(localized: "Couldn't delete this item. Try again.")
        }
    }

    /// Brings the offered item back (FR-029).
    func undo(_ offer: Offer) async {
        if self.offer == offer { self.offer = nil }
        do {
            if case .failed = onEnum(of: try await items.undoDelete(itemId: offer.itemId)) {
                failure = String(localized: "Couldn't bring the item back. Try again.")
            }
        } catch {
            AppModel.log.error("Undoing a delete failed: \(String(describing: type(of: error)), privacy: .public)")
            failure = String(localized: "Couldn't bring the item back. Try again.")
        }
    }

    func clearFailure() { failure = nil }
}
