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
    @State private var loaded = false
    @State private var status: CheckStatus = CheckStatusIdle.shared
    @State private var message: String?
    @State private var showsFullDescription = false
    /// Snapshots: the show and episodes are given, and nothing is read from the core.
    private let isPreview: Bool

    init(itemId: String) {
        self.itemId = itemId
        isPreview = false
    }

    /// A fixed show for the snapshot tests (T040).
    init(preview show: Show, episodes: [Episode]) {
        itemId = show.itemId
        _show = State(initialValue: show)
        _episodes = State(initialValue: episodes)
        _loaded = State(initialValue: true)
        isPreview = true
    }

    var body: some View {
        List {
            if let show {
                ShowHeader(show: show, status: status, expanded: $showsFullDescription)
                    .listRowSeparator(.hidden)
                Section {
                    ForEach(episodes, id: \.id) { episode in
                        EpisodeRow(
                            episode: episode,
                            isBlog: show.type == .blog,
                            onPlay: { play(episode) },
                            onFinished: { finished in Task { await setFinished(episode, finished) } }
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
            app.core.feedChecks.refresh(itemId: itemId)
            await waitForCheck()
        }
        .task(id: itemId) {
            if isPreview { return }
            app.core.feedChecks.showOpened(itemId: itemId)
            await reload()
            for await _ in app.core.shows.changes(itemId: itemId) { await reload() }
        }
        .task(id: itemId) {
            if isPreview { return }
            for await next in app.core.feedChecks.status(itemId: itemId) { status = next }
        }
        .alert(
            message ?? "",
            isPresented: Binding(get: { message != nil }, set: { if !$0 { message = nil } })
        ) {
            Button(String(localized: "OK"), role: .cancel) { message = nil }
        }
        .accessibilityIdentifier("show_screen")
    }

    /// Reads the show and as many episodes as are on screen again, so the place in the list stays.
    private func reload() async {
        do {
            show = try await app.core.shows.show(itemId: itemId)
            var fresh: [Episode] = []
            var offset: Int32? = 0
            let wanted = max(episodes.count, Int(Shows.companion.EPISODE_PAGE))
            while let from = offset, fresh.count < wanted {
                let page = try await app.core.shows.episodes(itemId: itemId, offset: from, limit: Shows.companion.EPISODE_PAGE)
                fresh += page.episodes
                offset = page.nextOffset?.int32Value
            }
            episodes = fresh
            nextOffset = offset
        } catch {
            AppModel.log.error("Show screen read failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't read this show. Try again.")
        }
        loaded = true
    }

    private func loadMore() async {
        guard let from = nextOffset else { return }
        nextOffset = nil
        do {
            let page = try await app.core.shows.episodes(itemId: itemId, offset: from, limit: Shows.companion.EPISODE_PAGE)
            episodes += page.episodes
            nextOffset = page.nextOffset?.int32Value
        } catch {
            AppModel.log.error("Show screen page failed: \(String(describing: type(of: error)), privacy: .public)")
            nextOffset = from
        }
    }

    /// Pull to refresh ends when the check does (or after 30 s, the request's own limit).
    private func waitForCheck() async {
        let deadline = Date.now.addingTimeInterval(30)
        for await next in app.core.feedChecks.status(itemId: itemId) {
            if next is CheckStatusDone || Date.now > deadline { return }
        }
    }

    private func play(_ episode: Episode) {
        if episode.isPlayable {
            Task { await app.player.play(episodeId: episode.id, core: app.core) }
        } else if let web = episode.webUrl, let url = URL(string: web) {
            // Posts and file-less episodes open in the browser until the reader comes (US3).
            UIApplication.shared.open(url)
        } else {
            message = AudioPlayerController.text(.noFile)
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

    private var statusText: String {
        if status is CheckStatusChecking { return String(localized: "Updating…") }
        if show.needsSignIn { return String(localized: "Needs sign-in") }
        if let outcome = show.lastOutcome, outcome != .ok, outcome != .notModified {
            return String(localized: "Couldn't update")
        }
        guard let success = show.lastSuccessAt?.int64Value else { return "" }
        let date = Date(timeIntervalSince1970: TimeInterval(success) / 1_000)
        return String(localized: "Updated \(date.formatted(.relative(presentation: .named)))")
    }
}
