import SwiftUI

/// Explains what is sent, to whom (Sentry) and why, before a privacy setting turns on (T083, User
/// Story 3 scenario 2). `onConfirm` gets the confirmation time, stored as the consent time.
struct PrivacyDisclosureSheet: View {
    let kind: Disclosure
    let onConfirm: (Date) -> Void
    let onCancel: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                Text(message)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding()
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "Cancel"), action: onCancel)
                        .accessibilityIdentifier("button_disclosure_cancel")
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "Turn on")) { onConfirm(Date()) }
                        .accessibilityIdentifier("button_disclosure_confirm")
                }
            }
        }
        .accessibilityIdentifier("dialog_disclosure")
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled()
    }

    private var title: String {
        switch kind {
        case .crashReports: String(localized: "Turn on crash reports?")
        case .usageDiagnostics: String(localized: "Turn on usage diagnostics?")
        }
    }

    private var message: String {
        switch kind {
        case .crashReports:
            String(localized: """
            When Me Time crashes, it will send a crash report to Sentry, the service we use to find and fix problems.

            A report contains what the app was doing when it crashed, your device model, system version and app \
            version, and a random ID for this install.

            It never contains your library, titles, links, notes, file names or anything that identifies you. You \
            can turn this off at any time, and unsent reports are deleted.
            """)
        case .usageDiagnostics:
            String(localized: """
            Me Time will send technical health data to Sentry, the service we use to find and fix problems: errors \
            the app recovered from, and how long launch and screens take to load.

            It also sends your device model, system version and app version, and a random ID for this install.

            It never contains which features you use, your library, titles, links, notes, file names or anything \
            that identifies you. You can turn this off at any time, and unsent data is deleted.
            """)
        }
    }
}
