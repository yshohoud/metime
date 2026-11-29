import SwiftUI

/// Export and erase (T084, FR-016 Your data). The flows themselves are US4.
struct YourDataSection: View {
    var onExport: () -> Void = {}
    var onErase: () -> Void = {}

    var body: some View {
        Section {
            Button(action: onExport) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "Export library"))
                    Text(String(localized: "Save everything to one file you can keep or share."))
                        .font(.footnote).foregroundStyle(.readableSecondary)
                }
            }
            .accessibilityIdentifier("row_export")
            // No destructive role: it would tint the subtitle red and below AA. The title is red.
            Button(action: onErase) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "Erase all data")).foregroundStyle(.readableDestructive)
                    Text(String(localized: "Delete your library and settings from this device."))
                        .font(.footnote).foregroundStyle(.readableSecondary)
                }
            }
            .accessibilityIdentifier("row_erase")
        } header: { SectionHeader(String(localized: "Your data")) }
    }
}
