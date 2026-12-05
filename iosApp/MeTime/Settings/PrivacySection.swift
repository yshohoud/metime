import SwiftUI

/// Which disclosure is showing.
enum Disclosure: String, Identifiable {
    case crashReports, usageDiagnostics
    var id: String { rawValue }
}

/// Crash reports and usage diagnostics (T083, FR-016): both on by default (Constitution III v2.0),
/// explained in the section footer. Off is instant; turning one back on first explains what is
/// sent, to whom and why, and only a confirmation turns it on.
struct PrivacySection: View {
    let model: SettingsModel
    @Environment(AppModel.self) private var app

    var body: some View {
        Section {
            toggle(
                title: String(localized: "Crash reports"),
                summary: String(localized: "Send details when Me Time crashes, so it can be fixed."),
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
            // Both are on by default, so what they send, to whom and why is explained right here (FR-016).
            // A row, not the section footer: footers don't grow with Dynamic Type.
            VStack(alignment: .leading, spacing: 6) {
                Text(String(localized: """
                Crash reports and usage diagnostics are on to help us find and fix problems. They go to Sentry, \
                with your device model, system version, app version and a random ID for this install.
                """))
                Text(String(localized: """
                They never include your library, titles, links, notes, file names or anything that identifies you. \
                Turn either off at any time: sending stops at once and anything not yet sent is deleted.
                """))
            }
            .font(.footnote)
            .foregroundStyle(.readableSecondary)
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("text_privacy_explanation")
            // Feature 004 (FR-026; YouTube Developer Policies III.A): always reachable.
            VStack(alignment: .leading, spacing: 6) {
                Text(String(localized: "Me Time uses YouTube API Services to play YouTube videos."))
                    .font(.footnote)
                    .foregroundStyle(.readableSecondary)
                if let terms = URL(string: "https://www.youtube.com/t/terms") {
                    Link(String(localized: "YouTube Terms of Service"), destination: terms)
                        .accessibilityIdentifier("link_youtube_terms")
                }
                if let privacy = URL(string: "https://policies.google.com/privacy") {
                    Link(String(localized: "Google Privacy Policy"), destination: privacy)
                        .accessibilityIdentifier("link_google_privacy")
                }
            }
        } header: {
            SectionHeader(String(localized: "Privacy"))
        }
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
