@preconcurrency import MeTimeCore
import SwiftUI

/// Signing in to a private feed (feature 005 T048, scenarios 2.3–2.5, FR-020–FR-022): the host it's
/// for is named, the password is never shown, and the feed is checked with it at once. It's kept
/// only on this device.
struct SignInSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    let itemId: String
    let host: String
    @State private var username = ""
    @State private var password = ""
    @State private var signingIn = false
    @State private var message: String?
    @State private var task: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    SignInFields(username: $username, password: $password)
                } header: {
                    Text(String(localized: "Sign in to \(host)"))
                } footer: {
                    Text(String(localized: "Kept only on this device, and sent only to \(host)."))
                }
                if signingIn {
                    HStack {
                        ProgressView()
                        Text(String(localized: "Checking…")).foregroundStyle(.secondary)
                    }
                }
                if let message {
                    Section { Text(message).accessibilityIdentifier("sign_in_message") }
                }
            }
            // A swipe would close the form with the password still in it, and iOS would offer to
            // save it to Passwords; it stays on this device only (research R5, US2 review).
            .interactiveDismissDisabled(!password.isEmpty)
            .onDisappear { task?.cancel() }
            .navigationTitle(String(localized: "Sign in"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "Cancel")) { close() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "Sign in")) {
                        // Set at once: a second tap before the task starts does nothing.
                        signingIn = true
                        task = Task { await signIn() }
                    }
                        .disabled(signingIn || username.isEmpty || password.isEmpty)
                        .accessibilityIdentifier("sign_in_confirm")
                }
            }
        }
    }

    /// Emptied first: iOS offers to save a password still in a field as the form closes, and this
    /// one stays on this device only (research R5).
    private func close() {
        // Cancelling after Cancel: the user isn't signed in behind their back (US2 review).
        task?.cancel()
        password = ""
        dismiss()
    }

    private func signIn() async {
        message = nil
        defer { signingIn = false }
        let result: SignInResult
        do {
            result = try await app.core.shows.signIn(itemId: itemId, credentials: Credentials(username: username, password: password))
            try Task.checkCancellation()
        } catch is CancellationError {
            return
        } catch {
            AppModel.log.error("Sign-in failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't sign in. Try again.")
            return
        }
        switch onEnum(of: result) {
        case .ok: close()
        case .rejected: message = AddShowSheet.text(.signInFailed)
        case .failed(let failed): message = AddShowSheet.text(failed.reason)
        }
    }
}

/// A username and a password field. The password is a secure field, never shown in full. No AutoFill
/// content types: iOS would offer to save the password to iCloud Keychain, and it stays on this
/// device only (research R5).
struct SignInFields: View {
    @Binding var username: String
    @Binding var password: String

    var body: some View {
        TextField(String(localized: "Username"), text: $username)
            .textInputAutocapitalization(.never)
            .autocorrectionDisabled()
            .accessibilityIdentifier("sign_in_username")
        SecureField(String(localized: "Password"), text: $password)
            .accessibilityIdentifier("sign_in_password")
    }
}
