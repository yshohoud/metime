import SwiftUI

/// Which disclosure is showing.
enum Disclosure: String, Identifiable {
    case crashReports, usageDiagnostics
    var id: String { rawValue }
}

/// Crash reports and usage diagnostics (T083, FR-016): both off by default; turning one on first
/// explains what is sent, to whom and why, and only a confirmation turns it on. Off is instant.
struct PrivacySection: View {
    let model: SettingsModel
    @Environment(AppModel.self) private var app

    var body: some View {
        Section {
            toggle(
                title: String(localized: "Crash reports"),
                summary: String(localized: "Send details when MeTime crashes, so it can be fixed."),
                identifier: "switch_crash_reports",
                isOn: model.crashReports
            ) { turnOn in
                if turnOn {
                    model.disclosure = .crashReports
                } else {
                    Task { await model.setCrashReports(false, consentedAt: nil, core: app.core) }
                }
            }
            toggle(
                title: String(localized: "Usage diagnostics"),
                summary: String(localized: "Send technical health data: handled errors and how long launch and screens take."),
                identifier: "switch_usage_diagnostics",
                isOn: model.usageDiagnostics
            ) { turnOn in
                if turnOn {
                    model.disclosure = .usageDiagnostics
                } else {
                    Task { await model.setUsageDiagnostics(false, consentedAt: nil, core: app.core) }
                }
            }
        } header: { SectionHeader(String(localized: "Privacy")) }
    }

    private func toggle(
        title: String,
        summary: String,
        identifier: String,
        isOn: Bool,
        onChange: @escaping (Bool) -> Void
    ) -> some View {
        // The toggle shows the saved value; a change asks first (on) or saves (off).
        Toggle(isOn: Binding(get: { isOn }, set: onChange)) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(summary).font(.footnote).foregroundStyle(.readableSecondary)
            }
        }
        .accessibilityIdentifier(identifier)
    }
}
