import SwiftUI

/// Honest startup messages (T050, FR-010, Constitution XI). "Export what can be read" and
/// "Contact support" are added by US4 (T100) and US3.
struct LowStorageBanner: View {
    let onDismiss: () -> Void

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: "externaldrive.badge.exclamationmark")
                .accessibilityHidden(true)
            Text("Your device is almost out of storage. Saving new items may fail until you free up some space.")
                .font(.subheadline)
                .frame(maxWidth: .infinity, alignment: .leading)
            Button(String(localized: "Dismiss"), action: onDismiss)
                .font(.subheadline.bold())
        }
        .padding(12)
        .background(.orange.opacity(0.18), in: .rect(cornerRadius: 14))
        .padding(.horizontal)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("banner_low_storage")
    }
}

struct RepairProgressView: View {
    let processed: Int
    let total: Int?

    var body: some View {
        FullScreenMessage(
            identifier: "screen_repairing",
            title: String(localized: "Repairing your library…"),
            message: String(
                localized: """
                Your library was damaged. MeTime is recovering everything it can. \
                This takes no more than 30 seconds.
                """
            )
        ) {
            if let total, total > 0 {
                ProgressView(value: Double(min(processed, total)), total: Double(total))
            } else {
                ProgressView()
            }
        }
    }
}

struct MigrationFailedView: View {
    var body: some View {
        FullScreenMessage(
            identifier: "screen_migration_failed",
            title: String(localized: "Your library couldn’t be updated"),
            message: String(
                localized: """
                MeTime couldn’t update your library to work with this version. Your saved items are safe and haven’t been \
                changed. A future update can try again.
                """
            )
        )
    }
}

struct UnexpectedErrorView: View {
    var body: some View {
        FullScreenMessage(
            identifier: "screen_unexpected_error",
            title: String(localized: "MeTime couldn’t start"),
            message: String(
                localized: """
                Something went wrong while opening your library. Your data hasn’t been deleted. \
                Try opening MeTime again.
                """
            )
        )
    }
}

private struct FullScreenMessage<Extra: View>: View {
    let identifier: String
    let title: String
    let message: String
    @ViewBuilder var extra: () -> Extra

    init(
        identifier: String,
        title: String,
        message: String,
        @ViewBuilder extra: @escaping () -> Extra = { EmptyView() }
    ) {
        self.identifier = identifier
        self.title = title
        self.message = message
        self.extra = extra
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text(title)
                    .font(.largeTitle.bold())
                    .accessibilityAddTraits(.isHeader)
                Text(message)
                    .font(.body)
                extra()
            }
            .padding(24)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .defaultScrollAnchor(.center)
        .accessibilityIdentifier(identifier)
    }
}

extension View {
    /// The "library repaired" or "started fresh" alert (FR-010).
    func recoveredAlert(_ notice: Binding<StartupNotice?>) -> some View {
        let content = notice.wrappedValue.map(RecoveredAlertContent.init)
        return alert(
            content?.title ?? "",
            isPresented: Binding(get: { notice.wrappedValue != nil }, set: { if !$0 { notice.wrappedValue = nil } }),
            presenting: content
        ) { _ in
            Button(String(localized: "OK"), role: .cancel) { notice.wrappedValue = nil }
        } message: { content in
            Text(content.message)
        }
    }
}

private struct RecoveredAlertContent {
    let title: String
    let message: String

    init(_ notice: StartupNotice) {
        switch notice {
        case let .recovered(items, playlists, notes, skipped):
            title = String(localized: "We repaired your library")
            let counts = String(
                localized: """
                Your library was damaged, so MeTime repaired it. Recovered: \(Count.items(items)), \(Count.playlists(playlists)) \
                and \(Count.notes(notes)). Some items may be missing. A copy of the damaged library was kept.
                """
            )
            message = skipped > 0 ? counts + " " + String(localized: "\(skipped) couldn’t be recovered.") : counts
        default:
            title = String(localized: "We started a fresh library")
            message = String(
                localized: """
                Your library was damaged and couldn’t be repaired, so MeTime started a new, empty one. A copy of the damaged \
                library was kept.
                """
            )
        }
    }
}

/// Count phrases. English singular/plural for the first release; translations add plural variants.
enum Count {
    static func items(_ count: Int) -> String {
        count == 1 ? String(localized: "1 item") : String(localized: "\(count) items")
    }

    static func playlists(_ count: Int) -> String {
        count == 1 ? String(localized: "1 playlist") : String(localized: "\(count) playlists")
    }

    static func notes(_ count: Int) -> String {
        count == 1 ? String(localized: "1 note") : String(localized: "\(count) notes")
    }
}
