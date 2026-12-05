import SwiftUI

/// Honest startup messages (T050, FR-010, Constitution XI). "Export what can be read" and
/// "Contact support" are added by US4 (T100) and US3.
struct LowStorageBanner: View {
    let onDismiss: () -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: 12) {
            Image(systemName: "externaldrive.badge.exclamationmark")
                .accessibilityHidden(true)
            Text("Your device is almost out of storage. Saving new items may fail until you free up some space.")
                .font(.subheadline)
                // Grows to fit at any text size instead of being cut off.
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
            // Primary text colour, so the button meets WCAG AA on the tinted banner (T139).
            Button(String(localized: "Dismiss"), action: onDismiss)
                .font(.subheadline.bold())
                .foregroundStyle(.primary)
                // At least 44 × 44 points to tap.
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(.rect)
        }
        .padding(12)
        .foregroundStyle(palette.onSurface)
        // Opaque, so its text keeps AA contrast over the tinted empty-state backdrop.
        .background {
            RoundedRectangle(cornerRadius: 14).fill(palette.surface)
            RoundedRectangle(cornerRadius: 14).fill(.orange.opacity(0.18))
        }
        .padding(.horizontal)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("banner_low_storage")
    }
}

struct RepairProgressView: View {
    let processed: Int
    let total: Int?

    private var progressText: Text {
        guard let total, total > 0 else { return Text("In progress") }
        return Text(Double(min(processed, total)) / Double(total), format: .percent.precision(.fractionLength(0)))
    }

    var body: some View {
        FullScreenMessage(
            identifier: "screen_repairing",
            title: String(localized: "Repairing your library…"),
            message: String(
                localized: """
                Your library was damaged. Me Time is recovering everything it can. \
                This takes no more than 30 seconds.
                """
            )
        ) {
            Group {
                if let total, total > 0 {
                    ProgressView(value: Double(min(processed, total)), total: Double(total))
                } else {
                    ProgressView()
                }
            }
            // Read as one element: "Repair progress, 30%".
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text("Repair progress"))
            .accessibilityValue(progressText)
        }
    }
}

struct MigrationFailedView: View {
    @State private var salvaging: ExportKind?

    var body: some View {
        FullScreenMessage(
            identifier: "screen_migration_failed",
            title: String(localized: "Your library couldn’t be updated"),
            message: String(
                localized: """
                Me Time couldn’t update your library to work with this version. Your saved items are safe and haven’t been \
                changed. A future update can try again.
                """
            )
        ) {
            // "Export what can be read" (T100, FR-010).
            PrimaryButton(title: String(localized: "Export what can be read")) { salvaging = .salvage }
                .accessibilityIdentifier("button_salvage_export")
        }
        .sheet(item: $salvaging) { kind in
            ExportSheet(kind: kind) { salvaging = nil }
        }
    }
}

struct UnexpectedErrorView: View {
    let onTryAgain: () -> Void

    var body: some View {
        FullScreenMessage(
            identifier: "screen_unexpected_error",
            title: String(localized: "Me Time couldn’t start"),
            message: String(
                localized: """
                Something went wrong while opening your library. Your data hasn’t been deleted. \
                Try opening Me Time again.
                """
            )
        ) {
            TryAgainButton(action: onTryAgain)
        }
    }
}

/// The library needs a repair but the device is too full (T132). Nothing was changed.
struct RepairNeedsSpaceView: View {
    let neededBytes: Int64
    let onTryAgain: () -> Void

    var body: some View {
        let size = ByteCountFormatter.string(fromByteCount: neededBytes, countStyle: .file)
        FullScreenMessage(
            identifier: "screen_repair_needs_space",
            title: String(localized: "Me Time needs more space"),
            message: String(
                localized: """
                Your library needs a repair, but your device doesn’t have enough free space for it. Free up at \
                least \(size), then tap Try again. Your library hasn’t been changed.
                """
            )
        ) {
            TryAgainButton(action: onTryAgain)
        }
    }
}

private struct TryAgainButton: View {
    let action: () -> Void

    var body: some View {
        PrimaryButton(title: String(localized: "Try again"), action: action)
            .accessibilityIdentifier("button_try_again")
    }
}

/// A prominent button whose label uses on-primary: white is too light on the dark theme's lighter
/// primary (WCAG AA, found by the contrast audit).
private struct PrimaryButton: View {
    let title: String
    let action: () -> Void
    @Environment(\.palette) private var palette

    var body: some View {
        Button(action: action) {
            Text(title).foregroundStyle(palette.onPrimary)
        }
        .buttonStyle(.borderedProminent)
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
    func recoveredAlert(_ notice: Binding<StartupNotice?>, onExport: @escaping () -> Void) -> some View {
        let content = notice.wrappedValue.map(RecoveredAlertContent.init)
        return alert(
            content?.title ?? "",
            isPresented: Binding(get: { notice.wrappedValue != nil }, set: { if !$0 { notice.wrappedValue = nil } }),
            presenting: content
        ) { _ in
            Button(String(localized: "OK"), role: .cancel) { notice.wrappedValue = nil }
            // "Export what can be read" from the kept copy (T100, FR-010).
            Button(String(localized: "Export what can be read")) {
                notice.wrappedValue = nil
                onExport()
            }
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
        case let .recovered(items, playlists, notes, skipped, lost):
            title = String(localized: "We repaired your library")
            let counts = String(
                localized: """
                Your library was damaged, so Me Time repaired it. Recovered: \(Count.items(items)), \(Count.playlists(playlists)) \
                and \(Count.notes(notes)). Some items may be missing. A copy of the damaged library was kept.
                """
            )
            let skippedText = skipped > 0 ? " " + String(localized: "\(skipped) couldn’t be recovered.") : ""
            // Content lost in numbers that couldn't be counted is named (T133).
            let lostText = lost.map { " " + $0.message }.joined()
            message = counts + skippedText + lostText
        default:
            title = String(localized: "We started a fresh library")
            message = String(
                localized: """
                Your library was damaged and couldn’t be repaired, so Me Time started a new, empty one. A copy of the damaged \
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

extension LostKind {
    var message: String {
        switch self {
        case .items: String(localized: "Some of your saved items couldn’t be recovered.")
        case .notes: String(localized: "Some of your notes couldn’t be recovered.")
        case .playlists: String(localized: "Some of your playlists couldn’t be recovered.")
        case .history: String(localized: "Some of your viewing history couldn’t be recovered.")
        }
    }
}
