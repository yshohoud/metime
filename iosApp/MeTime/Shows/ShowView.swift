@preconcurrency import MeTimeCore
import SwiftUI

/// A podcast's or blog's screen (feature 005 T033, FR-030–FR-033): its header, then its episodes
/// newest first, a page at a time, straight from the library (FR-031). Opening it asks the core for
/// a check; pulling down asks again. Changes from a check show as they're saved.
struct ShowView: View {
    @Environment(AppModel.self) private var app
    let itemId: String
    @State private var show: Show?
    @State private var episodes: [Episode] = []
    @State private var nextOffset: Int32?
    /// Bumped by every reload, so a page read before it isn't added after it (T076 review).
    @State private var generation = 0
    @State private var loaded = false
    @State private var status: CheckStatus = CheckStatusIdle.shared
    @State private var message: String?
    @State private var showsFullDescription = false
    /// Snapshots: the show and episodes are given, and nothing is read from the core.
    private let isPreview: Bool
    /// The sign-in sheet (scenarios 2.3–2.5).
    @State private var signingIn = false
    @State private var confirmsRemove = false
    /// A post, or an episode's notes, in the reader (US3).
    @State private var reading: ReaderTarget?
    /// The reader being shown: its session closes when the sheet goes (US3 review).
    @State private var readingNow: ReaderTarget?
    @State private var opening = false
    /// Opened from the card's "Sign in…": the sheet comes up once the show is read (US2 review),
    /// by whichever reload's result stands.
    @State private var opensSignIn: Bool

    init(itemId: String, signIn: Bool = false) {
        self.itemId = itemId
        isPreview = false
        _opensSignIn = State(initialValue: signIn)
    }

    /// A fixed show for the snapshot tests (T040).
    init(preview show: Show, episodes: [Episode]) {
        itemId = show.itemId
        _show = State(initialValue: show)
        _episodes = State(initialValue: episodes)
        _loaded = State(initialValue: true)
        isPreview = true
        _opensSignIn = State(initialValue: false)
    }

    var body: some View {
        List {
            if let show {
                ShowHeader(show: show, status: status, expanded: $showsFullDescription)
                    .listRowSeparator(.hidden)
                if show.needsSignIn { SignInBanner(show: show) { signingIn = true }.listRowSeparator(.hidden) }
                Section {
                    ForEach(episodes, id: \.id) { episode in
                        EpisodeRow(
                            episode: episode,
                            isBlog: show.type == .blog,
                            onPlay: { play(episode, isBlog: show.type == .blog) },
                            onFinished: { finished in Task { await setFinished(episode, finished) } },
                            onNotes: episode.isPlayable && show.type != .blog && episode.hasContent
                                ? { Task { await showNotes(episode) } } : nil
                        )
                        .task { if episode.id == episodes.last?.id { await loadMore() } }
                    }
                } footer: {
                    if show.olderNotKept && nextOffset == nil {
                        Text(String(localized: "Older episodes aren't kept. MeTime keeps the newest 1,000."))
                            .accessibilityIdentifier("older_not_kept")
                    }
                }
            } else if loaded {
                ContentUnavailableView(
                    String(localized: "This show is no longer in your library"),
                    systemImage: "tray"
                )
            } else {
                ProgressView().frame(maxWidth: .infinity)
            }
        }
        .listStyle(.plain)
        .navigationTitle(show?.title ?? "")
        .navigationBarTitleDisplayMode(.inline)
        .refreshable {
            let asked = app.core.nowMillis()
            app.core.feedChecks.refresh(itemId: itemId)
            await waitForCheck(since: asked)
        }
        .task(id: itemId) {
            if isPreview { return }
            app.core.feedChecks.showOpened(itemId: itemId)
            await reload()
            for await _ in app.core.shows.changes(itemId: itemId) { await reload() }
        }
        .task(id: itemId) {
            if isPreview { return }
            for await next in app.core.feedChecks.status(itemId: itemId) {
                status = next
                // A check may change the show itself (a sign-in failed), not only its episodes.
                if next is CheckStatusDone { await reload() }
            }
        }
        .alert(
            message ?? "",
            isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })
        ) {
            Button(String(localized: "OK"), role: .cancel) { message = nil }
        }
        .toolbar { if let show, !isPreview { signInMenu(show) } }
        .confirmationDialog(
            String(localized: "Remove the sign-in?"),
            isPresented: $confirmsRemove,
            titleVisibility: .visible
        ) {
            Button(String(localized: "Remove sign-in"), role: .destructive) { Task { await removeSignIn() } }
        } message: {
            Text(String(localized: "MeTime forgets the username and password, and stops updating this show."))
        }
        .sheet(item: $reading, onDismiss: closeReading) { target in
            ReaderView(page: target.page, session: target.session)
                .onAppear { readingNow = target }
        }
        .sheet(isPresented: $signingIn) {
            if let show { SignInSheet(itemId: show.itemId, host: show.feedHost) }
        }
        .accessibilityIdentifier("show_screen")
    }

    /// The show's sign-in settings: change it, or remove it (FR-022).
    @ToolbarContentBuilder
    private func signInMenu(_ show: Show) -> some ToolbarContent {
        ToolbarItem(placement: .primaryAction) {
            Menu(String(localized: "Show settings"), systemImage: "ellipsis.circle") {
                Button(show.hasCredentials ? String(localized: "Change sign-in…") : String(localized: "Sign in…")) {
                    signingIn = true
                }
                if show.hasCredentials {
                    Button(String(localized: "Remove sign-in"), role: .destructive) { confirmsRemove = true }
                }
            }
            .accessibilityIdentifier("show_settings")
        }
    }

    private func removeSignIn() async {
        do {
            let result = try await app.core.shows.removeSignIn(itemId: itemId)
            if result is ChangeResultFailed { message = String(localized: "Couldn't remove the sign-in. Try again.") }
            await reload()
        } catch {
            AppModel.log.error("Removing a sign-in failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't remove the sign-in. Try again.")
        }
    }

    /// Reads the show and as many episodes as are on screen again, so the place in the list stays.
    private func reload() async {
        generation += 1
        let reloaded = generation
        do {
            let read = try await app.core.shows.show(itemId: itemId)
            var fresh: [Episode] = []
            var offset: Int32? = 0
            let wanted = max(episodes.count, Int(Shows.companion.EPISODE_PAGE))
            while let from = offset, fresh.count < wanted {
                let page = try await app.core.shows.episodes(itemId: itemId, offset: from, limit: Shows.companion.EPISODE_PAGE)
                fresh += page.episodes
                offset = page.nextOffset?.int32Value
            }
            // A newer reload's list stands.
            if reloaded == generation {
                show = read
                if opensSignIn {
                    opensSignIn = false
                    if read?.needsSignIn == true { signingIn = true }
                }
                episodes = ShowChecks.unique(fresh)
                nextOffset = offset
            }
        } catch {
            AppModel.log.error("Show screen read failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't read this show. Try again.")
        }
        loaded = true
    }

    private func loadMore() async {
        guard let from = nextOffset else { return }
        let before = generation
        nextOffset = nil
        do {
            let page = try await app.core.shows.episodes(itemId: itemId, offset: from, limit: Shows.companion.EPISODE_PAGE)
            // A reload ran meanwhile (a check added episodes): its list stands, offsets have moved.
            guard before == generation else { return }
            episodes = ShowChecks.unique(episodes + page.episodes)
            nextOffset = page.nextOffset?.int32Value
        } catch {
            AppModel.log.error("Show screen page failed: \(String(describing: type(of: error)), privacy: .public)")
            nextOffset = from
        }
    }

    /// Pull to refresh ends when the check asked for at [since] does (or after 30 s).
    private func waitForCheck(since asked: Int64) async {
        await ShowChecks.wait(for: app.core.feedChecks.status(itemId: itemId), since: asked)
    }

    private func play(_ episode: Episode, isBlog: Bool) {
        if episode.isPlayable, !isBlog {
            Task { await app.player.play(episodeId: episode.id, core: app.core) }
        } else {
            Task { await open(episode) }
        }
    }

    /// A post in the reader, or a file-less episode at its page (FR-050).
    private func open(_ episode: Episode) async {
        // A second tap while the first opens does nothing (feature 004's "opening twice" case).
        guard !opening, reading == nil else { return }
        opening = true
        defer { opening = false }
        do {
            switch onEnum(of: try await app.core.shows.openEpisode(episodeId: episode.id)) {
            case .reader(let reader): reading = ReaderTarget(page: reader.page, session: reader.session)
            case .browser(let browser):
                if let url = URL(string: browser.url) { InAppBrowserPresenter.present(url) }
            case .notOpenable: message = AudioPlayerController.text(.noFile)
            case .notFound: await reload()
            }
        } catch {
            AppModel.log.error("Opening an episode failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't open this. Try again.")
        }
    }

    /// The reader sheet went (Done, a swipe): its reading ends.
    private func closeReading() {
        guard let session = readingNow?.session else { return }
        readingNow = nil
        let closedAt = Int64(Date.now.timeIntervalSince1970 * 1_000)
        Task {
            do {
                try await session.close(at: closedAt)
            } catch {
                AppModel.log.error("Reading couldn't be closed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    /// A podcast episode's notes, in the reader without recording reading (T055).
    private func showNotes(_ episode: Episode) async {
        do {
            if let page = try await app.core.shows.page(episodeId: episode.id) {
                reading = ReaderTarget(page: page, session: nil)
            }
        } catch {
            AppModel.log.error("Reading notes failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't open this. Try again.")
        }
    }

    private func setFinished(_ episode: Episode, _ finished: Bool) async {
        // The playing episode is finished through the player, so its session doesn't write over it (US1 review).
        if finished, app.player.isLoaded(episodeId: episode.id) {
            app.player.markFinished()
            return
        }
        do {
            let result = try await app.core.shows.setEpisodeFinished(episodeId: episode.id, finished: finished)
            if result is ChangeResultFailed { message = String(localized: "Couldn't change the episode. Try again.") }
        } catch {
            AppModel.log.error("Marking an episode failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't change the episode. Try again.")
        }
    }
}

/// What the reader shows: a page, and the reading it records (none for notes).
struct ReaderTarget: Identifiable {
    let page: EpisodePage
    let session: ReadingSession?
    let id = UUID()
}

/// "Sign-in failed" or "needs a sign-in", with the way to fix it (scenario 2.4, FR-022).
private struct SignInBanner: View {
    let show: Show
    let onSignIn: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.xs) {
            Label(
                show.hasCredentials ? String(localized: "Sign-in failed") : String(localized: "This show needs a sign-in"),
                systemImage: "lock"
            )
            .font(.headline)
            Text(
                show.hasCredentials
                    ? String(localized: "\(show.feedHost) didn't accept the username and password. They may have changed.")
                    : String(localized: "\(show.feedHost) asks for a username and password.")
            )
            .font(.subheadline)
            .foregroundStyle(.secondary)
            Button(show.hasCredentials ? String(localized: "Update sign-in") : String(localized: "Sign in"), action: onSignIn)
                .buttonStyle(.borderedProminent)
                .accessibilityIdentifier("show_sign_in")
        }
        .padding(Tokens.Spacing.m)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.quaternary, in: RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier("sign_in_banner")
    }
}

/// Artwork, title, author, the description (plain text until the reader comes) and the check status.
private struct ShowHeader: View {
    let show: Show
    let status: CheckStatus
    @Binding var expanded: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: Tokens.Spacing.s) {
            HStack(alignment: .top, spacing: Tokens.Spacing.m) {
                PlayerArtwork(address: show.keptPicturePath.map { URL(fileURLWithPath: $0).absoluteString } ?? show.artworkUrl, size: 96)
                VStack(alignment: .leading, spacing: Tokens.Spacing.xxs) {
                    Text(show.title).font(.title2.weight(.semibold))
                    if let author = show.author { Text(author).font(.subheadline).foregroundStyle(.secondary) }
                    Text(statusText).font(.caption).foregroundStyle(.secondary)
                        .accessibilityIdentifier("show_status")
                        .onChange(of: statusText) { _, text in
                            // VoiceOver hears how a refresh ended (US4 review).
                            if status is CheckStatusDone, !text.isEmpty {
                                AccessibilityNotification.Announcement(text).post()
                            }
                        }
                }
            }
            if let text = show.descriptionText, !text.isEmpty {
                Text(text)
                    .font(.body)
                    .lineLimit(expanded ? nil : 3)
                    .onTapGesture { expanded.toggle() }
                    .accessibilityAddTraits(.isButton)
                    .accessibilityHint(expanded ? "" : String(localized: "Shows the whole description"))
            }
        }
        .padding(.vertical, Tokens.Spacing.s)
    }

    var statusText: String {
        if status is CheckStatusChecking { return String(localized: "Updating…") }
        if show.needsSignIn { return String(localized: "Needs sign-in") }
        // This session's check first: an offline one isn't recorded, but it still failed (scenario 4.5).
        let outcome = (status as? CheckStatusDone)?.outcome ?? show.lastOutcome
        let failure = outcome.flatMap(Self.reason).map { String(localized: "Couldn't update: \($0)") }
        let updated = show.lastSuccessAt.map {
            let date = Date(timeIntervalSince1970: TimeInterval($0.int64Value) / 1_000)
            return String(localized: "Updated \(date.formatted(.relative(presentation: .named)))")
        }
        // Both when it failed: whether the last check failed and when it last worked (FR-031).
        return [failure, updated].compactMap { $0 }.joined(separator: " · ")
    }

    /// Why the last check failed, in a few words (FR-062); nil when it didn't.
    static func reason(_ outcome: CheckOutcome) -> String? {
        switch outcome {
        case .ok, .notModified: nil
        case .signInFailed: String(localized: "the sign-in wasn't accepted")
        case .notAFeed: String(localized: "the address no longer has a feed")
        case .gone: String(localized: "the feed is gone")
        case .serverError: String(localized: "the site had a problem")
        case .network: String(localized: "couldn't reach the site")
        case .tooLarge: String(localized: "the feed is too large")
        case .insecure: String(localized: "the feed isn't secure")
        }
    }
}
