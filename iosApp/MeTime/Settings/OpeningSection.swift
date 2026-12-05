import SwiftUI

/// Opening items (feature 004, FR-055): on by default, each item opens in its
/// source app when that app is installed, and in MeTime otherwise.
struct OpeningSection: View {
    let model: SettingsModel
    @Environment(AppModel.self) private var app

    var body: some View {
        Section {
            Toggle(isOn: Binding(
                get: { model.openInSourceApp },
                set: { enabled in Task { await model.setOpenInSourceApp(enabled, core: app.core) } }
            )) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(String(localized: "Open items in their apps"))
                    Text(String(localized: """
                    Open YouTube, Facebook, Spotify and other items in their own app when it's installed, \
                    instead of in Me Time. Me Time can't keep your place or time spent in another app.
                    """))
                    .font(.footnote)
                    .foregroundStyle(.readableSecondary)
                }
            }
            .accessibilityIdentifier("switch_open_in_source_app")
        } header: {
            SectionHeader(String(localized: "Opening items"))
        }
    }
}
