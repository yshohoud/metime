@preconcurrency import MeTimeCore
import SwiftUI

/// "Add podcast or blog" (feature 005 T032, FR-010–FR-014, FR-072): an address field, progress while
/// MeTime reads it, then the show, the feeds a page announces to choose from, or a plain message
/// saying what went wrong and what to try.
struct AddShowSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    /// The show added, or already there: the Library opens it.
    let onShow: (String) -> Void
    /// "Follow blog or podcast" on a web link: its page's feed, read as the sheet opens (scenario 5.3).
    var initialAddress: String?
    @State private var address = ""
    @State private var adding = false
    /// The add in progress; closing the sheet cancels it (US1 review).
    @State private var task: Task<Void, Never>?
    @State private var found: [FoundFeed] = []
    @State private var message: String?
    /// "This feed needs a sign-in": set up front, or when the feed asked (scenarios 2.1, 2.2).
    @State private var needsSignIn = false
    @State private var signInHost: String?
    @State private var username = ""
    @State private var password = ""
    @FocusState private var focused: Bool

    /// An address, nothing in progress, and both sign-in fields when a sign-in is asked for.
    private var canAdd: Bool {
        !adding && !address.trimmingCharacters(in: .whitespaces).isEmpty
            && !(needsSignIn && (username.isEmpty || password.isEmpty))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(String(localized: "Feed or website address"), text: $address)
                        .keyboardType(.URL)
                        .textContentType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.go)
                        .focused($focused)
                        .onSubmit { if canAdd { add(address) } }
                        .accessibilityIdentifier("add_show_address")
                } footer: {
                    Text(String(localized: "Paste a podcast's feed address, or a blog's website."))
                }
                Section {
                    Toggle(String(localized: "This feed needs a sign-in"), isOn: $needsSignIn)
                        .accessibilityIdentifier("add_show_needs_sign_in")
                        // Hidden fields mustn't take a password with them (Save Password, R5).
                        .onChange(of: needsSignIn) { _, isOn in if !isOn { password = "" } }
                    if needsSignIn { SignInFields(username: $username, password: $password) }
                } footer: {
                    if needsSignIn {
                        Text(
                            signInHost.map { host in
                                String(localized: "\(host) asks for a username and password. They're kept only on this device.")
                            }
                                ?? String(localized: "Kept only on this device, and sent only to the feed's own site.")
                        )
                    }
                }
                if adding {
                    HStack {
                        ProgressView()
                        Text(String(localized: "Reading the address…")).foregroundStyle(.secondary)
                    }
                }
                if let message {
                    Section { Text(message).accessibilityIdentifier("add_show_message") }
                }
                if !found.isEmpty {
                    Section(String(localized: "This page offers more than one feed")) {
                        ForEach(found, id: \.url) { feed in
                            Button { add(feed.url) } label: {
                                VStack(alignment: .leading) {
                                    Text(feed.title ?? feed.url)
                                    if feed.title != nil {
                                        Text(feed.url).font(.caption).foregroundStyle(.secondary)
                                    }
                                }
                            }
                            .disabled(adding)
                        }
                    }
                }
            }
            // No swipe away with a password typed: iOS would offer to save it (R5, US2 review).
            .interactiveDismissDisabled(!password.isEmpty)
            .navigationTitle(String(localized: "Add podcast or blog"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(String(localized: "Cancel")) {
                        password = ""
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button(String(localized: "Add")) { add(address) }
                        .disabled(!canAdd)
                        .accessibilityIdentifier("add_show_confirm")
                }
            }
            .onAppear {
                if let initialAddress, address.isEmpty {
                    address = initialAddress
                    add(initialAddress)
                } else {
                    focused = true
                }
            }
            .onDisappear { task?.cancel() }
        }
    }

    private func add(_ text: String) {
        guard !adding else { return }
        adding = true
        message = nil
        task = Task {
            defer { adding = false }
            let result: AddResult
            do {
                let credentials = needsSignIn && !username.isEmpty ? Credentials(username: username, password: password) : nil
                result = try await app.core.shows.add(address: text, credentials: credentials)
            } catch is CancellationError {
                return
            } catch {
                AppModel.log.error("Adding a show failed: \(String(describing: type(of: error)), privacy: .public)")
                message = String(localized: "Couldn't add it. Try again.")
                return
            }
            // Cancelled meanwhile: whatever was saved stays in the Library, but nothing opens.
            guard !Task.isCancelled else { return }
            switch onEnum(of: result) {
            case .added(let added): finish(added.itemId)
            case .alreadyThere(let there): finish(there.itemId)
            case .chooseFeed(let choose): found = choose.feeds
            case .needsSignIn(let asked):
                signInHost = asked.host
                needsSignIn = true
                message = String(localized: "This feed needs a sign-in. Enter the username and password for \(asked.host).")
            case .failed(let failed): message = Self.text(failed.reason)
            }
        }
    }

    private func finish(_ itemId: String) {
        // Emptied first: iOS offers to save a password still in a field as the form closes, and
        // this one stays on this device only (research R5).
        password = ""
        dismiss()
        onShow(itemId)
    }

    static func text(_ reason: AddFailure) -> String {
        switch reason {
        case .notAFeed:
            String(localized: "There's no podcast or blog feed at this address. Check it, or try the site's home page.")
        case .insecure: String(localized: "This address isn't secure (https), so MeTime can't use it.")
        case .offline: String(localized: "You're offline. Try again when you're connected.")
        case .serverError: String(localized: "The site didn't answer properly. Try again later.")
        case .tooLarge: String(localized: "This feed is too large for MeTime to read.")
        case .signInFailed: String(localized: "The username or password wasn't accepted.")
        case .notWebAddress: String(localized: "That doesn't look like a web address. It should look like example.com/feed.")
        case .storage: String(localized: "Couldn't save the show. Your device may be out of space.")
        case .gone: String(localized: "There's nothing at this address any more.")
        }
    }
}
