@preconcurrency import MeTimeCore
import SwiftUI

/// "Add item" (feature 005 T032, FR-010–FR-014, FR-072): a field for any link, progress while MeTime
/// reads it, then the link saved, the show, the feeds a page announces to choose from, or a plain
/// message saying what went wrong and what to try.
struct AddShowSheet: View {
    @Environment(AppModel.self) private var app
    @Environment(\.dismiss) private var dismiss
    /// The show added, or already there: the Library opens it.
    let onShow: (String) -> Void
    /// The link was saved to the Library, or (true) was already there.
    var onSaved: (Bool) -> Void = { _ in }
    /// "Follow blog or podcast" on a web link: its page's feed, read as the sheet opens (scenario 5.3).
    var initialAddress: String?
    @State private var address = ""
    @State private var adding = false
    /// The add in progress; closing the sheet cancels it (US1 review).
    @State private var task: Task<Void, Never>?
    @State private var found: [FoundFeed] = []
    /// Asked to pick a feed or sign in: the link itself can be saved instead.
    @State private var offersLink = false
    @State private var message: String?
    /// "This feed needs a sign-in": set up front, or when the feed asked (scenarios 2.1, 2.2).
    @State private var needsSignIn = false
    @State private var signInHost: String?
    /// What asked for the sign-in: the page, or a feed it announced, maybe on another host.
    @State private var signInAddress: String?
    @State private var username = ""
    @State private var password = ""
    @FocusState private var focused: Bool

    /// "Follow blog or podcast": the page's feed is wanted, never the page.
    private var following: Bool { initialAddress != nil }

    /// An address, nothing in progress, and both sign-in fields when a sign-in is asked for.
    private var canAdd: Bool {
        !adding && !address.trimmingCharacters(in: .whitespaces).isEmpty
            && !(needsSignIn && (username.isEmpty || password.isEmpty))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField(String(localized: "Link"), text: $address)
                        .keyboardType(.URL)
                        .textContentType(.URL)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .submitLabel(.go)
                        .focused($focused)
                        .onSubmit { if canAdd { add(address) } }
                        // What the last address offered or asked for no longer applies.
                        .onChange(of: address) { _, _ in
                            found = []
                            offersLink = false
                            message = nil
                            if signInHost != nil {
                                signInHost = nil
                                signInAddress = nil
                                needsSignIn = false
                            }
                        }
                        .accessibilityIdentifier("add_show_address")
                } footer: {
                    Text(
                        following
                            ? String(localized: "Paste a podcast's feed address, or a blog's website.")
                            : String(localized: """
                                Paste a link to a post, video, article or anything else. \
                                To follow a podcast or blog, paste its feed or website.
                                """)
                    )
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
                            Button { follow(feed) } label: {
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
                if offersLink {
                    Button(String(localized: "Save this link instead")) { saveLink() }
                        .disabled(adding || address.trimmingCharacters(in: .whitespaces).isEmpty)
                        .accessibilityIdentifier("add_save_link")
                }
            }
            // No swipe away with a password typed: iOS would offer to save it (R5, US2 review).
            .interactiveDismissDisabled(!password.isEmpty)
            .navigationTitle(following ? String(localized: "Follow blog or podcast") : String(localized: "Add item"))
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

    /// The sign-in as typed. Kotlin's `Credentials` can't cross into the async call, so each makes its own.
    private struct TypedSignIn: Sendable {
        let username: String
        let password: String

        var credentials: Credentials { Credentials(username: username, password: password) }
    }

    private var signIn: TypedSignIn? {
        needsSignIn && !username.isEmpty ? TypedSignIn(username: username, password: password) : nil
    }

    private func add(_ text: String) {
        let core = app.core
        let signIn = signIn
        let following = following
        let asked = signInAddress
        let host = signInHost
        start {
            // The password typed is for what asked, never for the page that led there.
            if let signIn, let asked, let host {
                return try await core.shows.follow(
                    feed: FoundFeed(title: nil, url: asked), credentials: signIn.credentials, givenFor: host
                )
            }
            return following
                ? try await core.shows.add(address: text, credentials: signIn?.credentials)
                : try await core.addLink.add(text: text, credentials: signIn?.credentials)
        }
    }

    /// A feed the user picked: followed, whatever its address looks like.
    private func follow(_ feed: FoundFeed) {
        let core = app.core
        let signIn = signIn
        let givenFor = signInHost ?? address
        let url = feed.url
        start {
            try await core.shows.follow(
                feed: FoundFeed(title: nil, url: url), credentials: signIn?.credentials, givenFor: givenFor
            )
        }
    }

    private func saveLink() {
        let core = app.core
        let text = address
        start { try await core.addLink.saveLink(text: text) }
    }

    private func start(_ operation: @escaping @MainActor () async throws -> AddResult) {
        guard !adding else { return }
        adding = true
        message = nil
        task = Task {
            defer { adding = false }
            let result: AddResult
            do {
                result = try await operation()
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
            case .linkSaved(let saved):
                password = ""
                dismiss()
                onSaved(saved.alreadySaved)
            case .chooseFeed(let choose):
                found = choose.feeds
                offersLink = !following
            case .needsSignIn(let asked):
                offersLink = !following
                signInHost = asked.host
                signInAddress = asked.address
                needsSignIn = true
                // Typed for another host, if at all.
                password = ""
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
        case .notWebAddress: String(localized: "That doesn't look like a web address. It should look like example.com/page.")
        case .storage: String(localized: "Couldn't save it. Your device may be out of space.")
        case .gone: String(localized: "There's nothing at this address any more.")
        }
    }
}
