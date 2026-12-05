import SwiftUI

/// The Settings area (T085, FR-016): Opening items (feature 004), Storage, Your data, About and
/// Privacy, in that order. Only
/// settings for shipped features appear (FR-017).
struct SettingsView: View {
    var lowStorage: Binding<Bool>

    init(lowStorage: Binding<Bool> = .constant(false), model: SettingsModel = SettingsModel(), followsCore: Bool = true) {
        self.lowStorage = lowStorage
        _model = State(initialValue: model)
        self.followsCore = followsCore
    }
    @Environment(AppModel.self) private var app
    @State private var model: SettingsModel
    /// Off in snapshot tests, which show fixed values.
    private let followsCore: Bool
    @State private var export: ExportKind?
    @State private var erasing = false

    var body: some View {
        NavigationStack {
            Form {
                OpeningSection(model: model)
                StorageSection(model: model)
                YourDataSection(onExport: { export = .library }, onErase: { erasing = true })
                AboutSection()
                // Last, as the project owner decided (spec FR-016, 2026-11-29).
                PrivacySection(model: model)
                #if DEBUG
                DebugMenuEntry()
                #endif
            }
            .navigationTitle(String(localized: "Settings"))
            .lowStorageBanner(lowStorage)
            .alert(String(localized: "Setting not saved"), isPresented: $model.saveFailed) {
                Button(String(localized: "OK"), role: .cancel) {}
            } message: {
                Text(String(localized: "Me Time couldn’t save this setting. Free up some space on your device and try again."))
            }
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
            .task(id: ObjectIdentifier(app.core)) {
                guard followsCore else { return }
                await model.observeSettings(of: app.core)
            }
            .task(id: ObjectIdentifier(app.core)) {
                guard followsCore else { return }
                await model.countStorage(of: app.core)
            }
        }
        .accessibilityIdentifier("empty_settings")
    }
}
