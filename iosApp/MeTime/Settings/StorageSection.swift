import SwiftUI

/// Total storage MeTime uses (T084, FR-016 Storage). Running totals show while it counts.
struct StorageSection: View {
    let model: SettingsModel

    var body: some View {
        Section {
            LabeledContent(String(localized: "Used by Me Time")) {
                if let bytes = model.storageBytes {
                    Text(ByteCountFormatter.string(fromByteCount: bytes, countStyle: .file))
                } else {
                    Text(String(localized: "Counting…"))
                }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("row_storage")
        } header: { SectionHeader(String(localized: "Storage")) }
    }
}
