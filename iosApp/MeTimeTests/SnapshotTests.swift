@preconcurrency import MeTimeCore
import SnapshotTesting
import SwiftUI
import Testing
import UIKit
@testable import MeTime

/// T057: every screen in light, dark, the largest accessibility text size, right-to-left, and on
/// iPhone and iPad. Reference images live in `__Snapshots__/`; a visual change fails until it is
/// re-recorded (set `SNAPSHOT_TESTING_RECORD=all`) and reviewed.
@MainActor
@Suite(.serialized)
struct SnapshotTests {
    struct Variant: CustomStringConvertible, @unchecked Sendable {
        let name: String
        let device: ViewImageConfig
        let style: UIUserInterfaceStyle
        let size: UIContentSizeCategory
        let direction: UITraitEnvironmentLayoutDirection

        var description: String { name }

        var traits: UITraitCollection {
            UITraitCollection { traits in
                traits.userInterfaceStyle = style
                traits.preferredContentSizeCategory = size
                traits.layoutDirection = direction
            }
        }
    }

    nonisolated static let variants: [Variant] = [
        Variant(name: "iphone-light", device: .iPhone13, style: .light, size: .large, direction: .leftToRight),
        Variant(name: "iphone-dark", device: .iPhone13, style: .dark, size: .large, direction: .leftToRight),
        Variant(name: "iphone-ax5", device: .iPhone13, style: .light, size: .accessibilityExtraExtraExtraLarge, direction: .leftToRight),
        Variant(name: "iphone-rtl", device: .iPhone13, style: .light, size: .large, direction: .rightToLeft),
        Variant(name: "ipad-light", device: .iPadPro11, style: .light, size: .large, direction: .leftToRight),
        Variant(name: "ipad-dark", device: .iPadPro11, style: .dark, size: .large, direction: .leftToRight)
    ]

    static let screens: [(String, @MainActor @Sendable () -> AnyView)] = [
        ("library", { AnyView(LibraryEmptyState()) }),
        ("library-low-storage", { AnyView(VStack(spacing: 0) { LowStorageBanner {}; LibraryEmptyState() }) }),
        ("playlists", { AnyView(PlaylistsEmptyState()) }),
        ("insights", { AnyView(InsightsEmptyState()) }),
        ("settings", {
            AnyView(SettingsView(model: SettingsModel(storageBytes: 48_300_000), followsCore: false).environment(AppModel()))
        }),
        ("repairing", { AnyView(RepairProgressView(processed: 1_200, total: 4_000)) }),
        ("migration-failed", { AnyView(MigrationFailedView()) }),
        ("could-not-start", { AnyView(UnexpectedErrorView {}) }),
        ("needs-space", { AnyView(RepairNeedsSpaceView(neededBytes: 120 * 1_024 * 1_024) {}) }),
        // T042: Library cards of every kind and state, with placeholder pictures so images are stable.
        ("library-cards", { AnyView(LibraryCardsPreview()) }),
        // Feature 003 T062: the Share Extension's confirmation and failure cards over a page.
        ("share-saved", { AnyView(ConfirmationCard(message: .saved) {}.background(Color(.systemBackground))) }),
        ("share-problem", { AnyView(ConfirmationCard(message: .outOfSpace) {}.background(Color(.systemBackground))) }),
        // Feature 005 T040: show cards, a show's screen and the full player.
        ("show-cards", { AnyView(ShowCardsPreview()) }),
        ("show-screen", {
            AnyView(NavigationStack { ShowView(preview: ShowsPreview.show, episodes: ShowsPreview.episodes) }.environment(AppModel()))
        }),
        ("full-player", {
            let player = AudioPlayerController()
            player.preview(
                .init(title: "Episode 214: The economics of attention", showTitle: "Slow Mornings", artworkUrl: nil),
                position: 1_250, duration: 3_725
            )
            return AnyView(FullPlayerSheet(player: player).environment(AppModel()))
        }),
        // Feature 005 T057: the reader's frame and summary banner (the web view draws after the
        // snapshot is taken, so the post's text isn't in the image).
        ("reader-summary", {
            let page = EpisodePage(
                title: "Notes on a slower morning",
                html: ReaderTemplate.shared.document(title: "Notes on a slower morning", body: "<p>The start of the post.</p>"),
                isFull: false,
                webUrl: "https://example.com/posts/1"
            )
            return AnyView(ReaderView(page: page, session: nil))
        }),
        // Feature 003 T096: the Undo capsule after a delete, over the Library.
        ("undo-capsule", {
            AnyView(LibraryEmptyState().safeAreaInset(edge: .bottom) {
                UndoCapsule(title: "How to brew pour-over coffee") {}
            })
        })
    ]

    /// References are recorded on CI's iPhone 17 simulator, the one place they're compared: other
    /// machines render text a little differently. CI sets METIME_SNAPSHOTS=1 (via TEST_RUNNER_); set
    /// it locally to compare anyway. Re-record by running the iOS workflow with record_snapshots.
    nonisolated static var isReferenceHost: Bool {
        let env = ProcessInfo.processInfo.environment
        return env["METIME_SNAPSHOTS"] == "1" && (env["SIMULATOR_MODEL_IDENTIFIER"]?.hasPrefix("iPhone") ?? false)
    }

    @Test(.enabled(if: isReferenceHost, "snapshots are compared on the iPhone simulator only"), arguments: variants)
    func everyScreen(_ variant: Variant) {
        for (name, make) in Self.screens {
            let view = make()
                .meTimeTheme()
                // Entrance motion would capture a half-faded frame.
                .environment(\.entranceMotionEnabled, false)
                .environment(\.layoutDirection, variant.direction == .rightToLeft ? .rightToLeft : .leftToRight)
            let controller = UIHostingController(rootView: view)
            assertSnapshot(
                of: controller,
                as: .image(on: variant.device, precision: 0.99, perceptualPrecision: 0.98, traits: variant.traits),
                named: "\(name)-\(variant.name)"
            )
        }
    }
}

/// Feature 005 T040: a fixed podcast and blog with episodes in every state.
@MainActor
enum ShowsPreview {
    static let now: Int64 = 1_764_000_000_000
    static let day: Int64 = 86_400_000

    static let show = Show(
        itemId: "show-1", type: .podcast, title: "Slow Mornings", author: "Ana Reyes",
        descriptionHtml: nil,
        descriptionText: "Conversations about starting the day well: sleep, light, coffee and the first hour.",
        webUrl: "https://example.com", artworkUrl: nil, keptPicturePath: nil, feedHost: "example.com",
        episodeCount: 214, newCount: 2, needsSignIn: false, hasCredentials: false,
        // No check dates: "Updated …" is relative to today and would change the image over time.
        lastCheckedAt: nil, lastSuccessAt: nil, lastOutcome: nil, olderNotKept: false
    )

    static func episode(
        _ number: Int64, _ title: String, state: ItemState, progress: Int64 = 0, new: Bool = false, media: MediaKind? = .audio
    ) -> Episode {
        Episode(
            id: "episode-\(number)", showId: "show-1", title: title,
            summary: number == 1 ? "Why the first light of the day matters more than the alarm clock." : nil,
            publishedAt: KotlinLong(value: now - number * day), durationSeconds: KotlinLong(value: 3_725), media: media,
            webUrl: nil, artworkUrl: nil, state: state, progressSeconds: progress, isNew: new, inFeed: true,
            contentIsFull: false, hasContent: false
        )
    }

    static let episodes: [Episode] = [
        episode(1, "Episode 214: The economics of attention", state: ItemStateUnplayed.shared, new: true),
        episode(2, "Episode 213: Light before screens", state: ItemStateUnplayed.shared, new: true),
        episode(3, "Episode 212: كيف تبدأ يومك بهدوء", state: ItemStateInProgress.shared, progress: 1_250),
        episode(4, "Episode 211: Coffee, slowly", state: ItemStateFinished.shared),
        episode(5, "Episode 210: Notes only", state: ItemStateUnplayed.shared, media: nil)
    ]
}

/// Show cards (T040): a podcast with new episodes, a blog, one that needs signing in.
@MainActor
private struct ShowCardsPreview: View {
    private let model = AppModel()

    private static func card(_ number: Int64, _ title: String, _ summary: ShowSummary) -> FeedItem {
        FeedItem(
            id: "show-\(number)", title: title, kind: ItemKindShow.shared,
            source: SourceCatalog.shared.lookup(source: "feed", kind: ItemKindShow.shared),
            pictureAddress: nil, length: nil, progress: ProgressNone.shared,
            savedAt: ShowsPreview.now, savedAgo: SavedAgoJustNow.shared, hasNotes: false,
            availability: FeedAvailabilityAvailable.shared,
            cursor: FeedCursor(savedAt: ShowsPreview.now, id: "show-\(number)"), keptPicturePath: nil,
            state: ItemStateUnplayed.shared, byline: nil, show: summary, followableFeed: nil
        )
    }

    private static let items: [FeedItem] = [
        card(1, "Slow Mornings", ShowSummary(
            type: .podcast, episodeCount: 214, newCount: 2, needsSignIn: false, lastCheckFailed: false, hasCredentials: false
        )),
        card(2, "Field Notes", ShowSummary(
            type: .blog, episodeCount: 38, newCount: 0, needsSignIn: false, lastCheckFailed: false, hasCredentials: false
        )),
        card(3, "Members' Hour", ShowSummary(
            type: .podcast, episodeCount: 12, newCount: 0, needsSignIn: true, lastCheckFailed: true, hasCredentials: false
        ))
    ]

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: Tokens.Spacing.m, alignment: .top)],
                      spacing: Tokens.Spacing.m) {
                ForEach(Self.items, id: \.id) { item in
                    LibraryCard(item: item, now: ShowsPreview.now, pipeline: model.pictures, colors: model.core.cardColors) {}
                }
            }
            .padding(Tokens.Spacing.m)
        }
    }
}

/// Fixed cards for the snapshots (T042): every kind and progress state, notes, unavailable, an
/// unknown kind, a right-to-left title and a title long enough to wrap.
@MainActor
private struct LibraryCardsPreview: View {
    private let model = AppModel()
    private static let now: Int64 = 1_764_000_000_000
    private static let hour: Int64 = 3_600_000

    private static func item(
        _ number: Int64,
        _ title: String,
        _ kind: ItemKind,
        _ source: String,
        length: ItemLength? = nil,
        progress: MeTimeCore.Progress = ProgressNone.shared,
        ago: Int64 = 0
    ) -> FeedItem {
        FeedItem(
            id: "item-\(number)",
            title: title,
            kind: kind,
            source: SourceCatalog.shared.lookup(source: source, kind: kind),
            pictureAddress: nil,
            length: length,
            progress: progress,
            savedAt: now - ago,
            savedAgo: SavedAgoJustNow.shared,
            hasNotes: number == 0,
            availability: number == 4
                ? FeedAvailabilityUnavailable(reason: .fileMissing)
                : FeedAvailabilityAvailable.shared,
            cursor: FeedCursor(savedAt: now - ago, id: "item-\(number)"),
            keptPicturePath: nil,
            state: ItemStateUnplayed.shared,
            byline: nil,
            show: nil,
            followableFeed: nil
        )
    }

    private static let items: [FeedItem] = [
        item(0, "How to brew pour-over coffee", ItemKindVideo.shared, "youtube",
             length: ItemLengthDuration(seconds: 754), progress: ProgressPartial(fraction: 0.4), ago: 2 * 60_000),
        item(1, "Episode 214: The economics of attention", ItemKindPodcastEpisode.shared, "podcast",
             length: ItemLengthDuration(seconds: 3_725), progress: ProgressFinished.shared, ago: 3 * hour),
        item(2, "Why cities are planting tiny forests", ItemKindArticle.shared, "web",
             length: ItemLengthReadingTime(minutes: 6), ago: 48 * hour),
        item(3, "كيف تبدأ الزراعة المنزلية في مساحة صغيرة", ItemKindLink.shared, "threads",
             progress: ProgressPartial(fraction: nil), ago: 20 * 24 * hour),
        item(4, "Holiday clip from the beach", ItemKindLocalMedia.shared, "local_folder",
             length: ItemLengthDuration(seconds: 42)),
        item(5, "A saved thing from a newer version of MeTime with a title long enough to wrap onto a third line and then end",
             ItemKindUnknown(raw: "hologram"), "future")
    ]

    var body: some View {
        ScrollView {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: 320), spacing: Tokens.Spacing.m, alignment: .top)],
                      spacing: Tokens.Spacing.m) {
                ForEach(Self.items, id: \.id) { item in
                    LibraryCard(item: item, now: Self.now, pipeline: model.pictures, colors: model.core.cardColors) {}
                }
            }
            .padding(Tokens.Spacing.m)
        }
    }
}
