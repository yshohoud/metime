import SwiftUI

/// The Settings area (T085, FR-016): Privacy, Storage, Your data and About, in that order. Only
/// settings for shipped features appear (FR-017).
struct SettingsView: View {
    var lowStorage: Binding<Bool> = .constant(false)
    @Environment(AppModel.self) private var app
    @State private var model = SettingsModel()
    @State private var export: ExportKind?
    @State private var erasing = false

    var body: some View {
        NavigationStack {
            Form {
                PrivacySection(model: model)
                StorageSection(model: model)
                YourDataSection(onExport: { export = .library }, onErase: { erasing = true })
                AboutSection()
                #if DEBUG
                DebugMenuEntry()
                #endif
            }
            .navigationTitle(String(localized: "Settings"))
            .lowStorageBanner(lowStorage)
            .sheet(item: $export) { kind in
                ExportSheet(kind: kind) { export = nil }
            }
            .eraseConfirmation(isPresented: $erasing) {
                Task { await app.eraseAll() }
            }
            .sheet(item: $model.disclosure) { kind in
                PrivacyDisclosureSheet(kind: kind) { confirmedAt in
                    model.disclosure = nil
                    Task {
                        switch kind {
                        case .crashReports: await model.setCrashReports(true, consentedAt: confirmedAt, core: app.core)
                        case .usageDiagnostics: await model.setUsageDiagnostics(true, consentedAt: confirmedAt, core: app.core)
                        }
                    }
                } onCancel: {
                    model.disclosure = nil
                }
            }
            .task(id: ObjectIdentifier(app.core)) { await model.observeSettings(of: app.core) }
            .task(id: ObjectIdentifier(app.core)) { await model.countStorage(of: app.core) }
        }
        .accessibilityIdentifier("empty_settings")
    }
}
