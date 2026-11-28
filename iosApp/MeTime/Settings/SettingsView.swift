import SwiftUI

/// The Settings area. Its sections (Privacy, Storage, Your data, About) arrive with US3 (T085).
struct SettingsView: View {
    var body: some View {
        NavigationStack {
            Form {
                #if DEBUG
                DebugMenuEntry()
                #endif
            }
            .navigationTitle(String(localized: "Settings"))
        }
        .accessibilityIdentifier("empty_settings")
    }
}
