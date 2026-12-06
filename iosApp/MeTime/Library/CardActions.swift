@preconcurrency import MeTimeCore
import SwiftUI

/// A tap: explains why an unavailable item can't open (FR-014), otherwise opens it (feature 004
/// FR-001), with the button trait and VoiceOver's default and named actions. A card that can do
/// neither gets none, so VoiceOver doesn't offer an action that does nothing.
struct CardTap: ViewModifier {
    let isUnavailable: Bool
    let explain: () -> Void
    let open: (() -> Void)?

    func body(content: Content) -> some View {
        if isUnavailable {
            content
                .onTapGesture(perform: explain)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { explain() }
                .accessibilityAction(named: Text(String(localized: "Why it’s unavailable"))) { explain() }
        } else if let open {
            content
                .onTapGesture(perform: open)
                .accessibilityAddTraits(.isButton)
                .accessibilityAction { open() }
                .accessibilityAction(named: Text(String(localized: "Open"))) { open() }
        } else {
            content
        }
    }
}

/// A card's menu: Mark as finished or not finished from its state (feature 004 FR-040, FR-041),
/// then Delete (feature 003, research.md R10), as context-menu items and VoiceOver actions. A state
/// from a newer version gets no mark action.
struct CardMenu: ViewModifier {
    let state: ItemState
    let onMarkFinished: ((Bool) -> Void)?
    var onMarkAllSeen: (() -> Void)?
    /// A show that needs a sign-in (feature 005 T048).
    var onSignIn: (() -> Void)?
    /// The stored sign-in was turned down: "Update sign-in…" (FR-022).
    var signInFailed = false
    /// A web link whose page announces a feed: "Follow blog or podcast" (feature 005 scenario 5.3;
    /// which it is isn't known until the feed is read).
    var onFollow: (() -> Void)?
    let onDelete: (() -> Void)?

    private var signInLabel: String {
        signInFailed ? String(localized: "Update sign-in…") : String(localized: "Sign in…")
    }

    /// true: offer "Mark as finished"; false: "Mark as not finished"; nil: neither.
    private var markFinished: Bool? {
        guard onMarkFinished != nil else { return nil }
        switch onEnum(of: state) {
        case .unplayed, .inProgress: return true
        case .finished: return false
        case .unknown: return nil
        }
    }

    private var hasMenu: Bool {
        markFinished != nil || onMarkAllSeen != nil || onSignIn != nil || onFollow != nil || onDelete != nil
    }

    func body(content: Content) -> some View {
        if hasMenu {
            content
                .contextMenu {
                    if let finish = markFinished, let onMarkFinished {
                        Button { onMarkFinished(finish) } label: {
                            finish
                                ? Label(String(localized: "Mark as finished"), systemImage: "checkmark.circle")
                                : Label(String(localized: "Mark as not finished"), systemImage: "circle")
                        }
                        .accessibilityIdentifier(finish ? "menu_mark_finished" : "menu_mark_not_finished")
                    }
                    if let onMarkAllSeen {
                        Button(action: onMarkAllSeen) {
                            Label(String(localized: "Mark all as seen"), systemImage: "eye")
                        }
                        .accessibilityIdentifier("menu_mark_all_seen")
                    }
                    if let onSignIn {
                        Button(action: onSignIn) {
                            Label(signInLabel, systemImage: "lock")
                        }
                        .accessibilityIdentifier("menu_sign_in")
                    }
                    if let onFollow {
                        Button(action: onFollow) {
                            Label(String(localized: "Follow blog or podcast"), systemImage: "dot.radiowaves.up.forward")
                        }
                        .accessibilityIdentifier("menu_follow")
                    }
                    if let onDelete {
                        Button(role: .destructive, action: onDelete) {
                            Label(String(localized: "Delete"), systemImage: "trash")
                        }
                        .accessibilityIdentifier("menu_delete")
                    }
                }
                .modifier(MenuActions(
                    markFinished: markFinished,
                    onMarkFinished: onMarkFinished,
                    onMarkAllSeen: onMarkAllSeen,
                    onSignIn: onSignIn,
                    signInLabel: signInLabel,
                    onFollow: onFollow,
                    onDelete: onDelete
                ))
        } else {
            content
        }
    }
}

/// VoiceOver: the menu's actions without a long press (FR-028, FR-040).
private struct MenuActions: ViewModifier {
    let markFinished: Bool?
    let onMarkFinished: ((Bool) -> Void)?
    let onMarkAllSeen: (() -> Void)?
    let onSignIn: (() -> Void)?
    let signInLabel: String
    let onFollow: (() -> Void)?
    let onDelete: (() -> Void)?

    func body(content: Content) -> some View {
        content
            .accessibilityActions {
                if let onMarkAllSeen {
                    Button(String(localized: "Mark all as seen"), action: onMarkAllSeen)
                }
                if let onSignIn {
                    Button(signInLabel, action: onSignIn)
                }
                if let onFollow {
                    Button(String(localized: "Follow blog or podcast"), action: onFollow)
                }
                if let finish = markFinished, let onMarkFinished {
                    Button(finish ? String(localized: "Mark as finished") : String(localized: "Mark as not finished")) {
                        onMarkFinished(finish)
                    }
                }
                if let onDelete {
                    Button(String(localized: "Delete"), action: onDelete)
                }
            }
    }
}
