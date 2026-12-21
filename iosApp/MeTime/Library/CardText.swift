@preconcurrency import MeTimeCore
import CoreGraphics
import Foundation

/// What a card says, in the user's language (research.md R8). The core decides; this only words it.
enum CardText {
    static func kind(_ kind: ItemKind) -> String {
        switch onEnum(of: kind) {
        case .video: String(localized: "Video")
        case .podcastEpisode: String(localized: "Podcast")
        case .article: String(localized: "Article")
        case .link: String(localized: "Link")
        case .localMedia: String(localized: "Your file")
        case .album: String(localized: "Album")
        case .show: String(localized: "Show")
        // Only YouTube links are recognised as playlists today.
        case .playlist: String(localized: "YouTube Playlist")
        case .unknown: String(localized: "Item")
        }
    }

    static func source(_ icon: SourceIcon) -> String { sourceNames[icon] ?? String(localized: "Other source") }

    private static var sourceNames: [SourceIcon: String] {
        [
            .youtube: "YouTube", .tiktok: "TikTok", .instagram: "Instagram", .facebook: "Facebook", .x: "X",
            .threads: "Threads", .spotify: "Spotify",
            .podcast: String(localized: "Podcasts"),
            .rss: String(localized: "RSS feed"),
            .web: String(localized: "Website"), .genericLink: String(localized: "Website"),
            .yourFiles: String(localized: "Your files"), .genericFile: String(localized: "Your files"),
            .genericVideo: String(localized: "Video site"),
            .genericPodcast: String(localized: "Podcast app"),
            .generic: String(localized: "Other source")
        ]
    }

    /// The source icon's box; brand logos fill it, MeTime's glyphs sit inside it (Android: SOURCE_ICON, SOURCE_GLYPH).
    static let sourceIconSize: CGFloat = 24
    static let sourceGlyphSize: CGFloat = 20

    /// Asset name of the source icon: a MeTime glyph (design/icons) or a brand's logo (design/brands), both
    /// converted by scripts/convert-illustrations.py.
    static func sourceAsset(_ icon: SourceIcon) -> String { "Source-" + (assetNames[icon] ?? "generic") }

    private static let assetNames: [SourceIcon: String] = [
        .youtube: "youtube", .tiktok: "tiktok", .instagram: "instagram", .facebook: "facebook", .x: "x",
        .threads: "threads", .spotify: "spotify", .podcast: "podcast", .rss: "rss", .web: "web",
        .yourFiles: "your-files", .genericVideo: "generic-video", .genericPodcast: "generic-podcast",
        .genericLink: "generic-link", .genericFile: "generic-file", .generic: "generic"
    ]

    /// Videos, episodes and media files get a play button; not when they're unavailable (the core's rule).
    static func isPlayable(_ item: FeedItem) -> Bool { item.playable }

    /// The placeholder glyph for a card with no picture.
    static func kindAsset(_ kind: ItemKind) -> String {
        switch onEnum(of: kind) {
        case .video, .playlist: "Source-generic-video"
        case .podcastEpisode, .show: "Source-generic-podcast"
        case .article, .link: "Source-generic-link"
        case .localMedia, .album: "Source-generic-file"
        case .unknown: "Source-generic"
        }
    }

    static func saved(_ ago: SavedAgo) -> String {
        switch onEnum(of: ago) {
        case .justNow: String(localized: "Saved just now")
        case .minutes(let minutes): String(localized: "Saved \(Int(minutes.count)) min ago")
        case .hours(let hours): String(localized: "Saved \(Int(hours.count)) h ago")
        case .days(let days): String(localized: "Saved \(Int(days.count)) days ago")
        case .date(let date):
            String(localized: "Saved \(shortDate(date.epochMillis))")
        }
    }

    private static func shortDate(_ epochMillis: Int64) -> String {
        Date(timeIntervalSince1970: Double(epochMillis) / 1_000).formatted(.dateTime.day().month(.abbreviated))
    }

    /// The badge on the picture: "12:34", "1:02:03", "6 min read" or "Length unknown".
    static func badge(_ length: ItemLength) -> String {
        switch onEnum(of: length) {
        case .unknown: return String(localized: "Length unknown")
        case .readingTime(let reading): return String(localized: "\(Int(reading.minutes)) min read")
        case .duration(let duration):
            let total = Int(duration.seconds)
            let (hours, minutes, seconds) = (total / 3_600, total % 3_600 / 60, total % 60)
            return hours > 0
                ? String(format: "%d:%02d:%02d", hours, minutes, seconds)
                : String(format: "%d:%02d", minutes, seconds)
        }
    }

    /// The length as VoiceOver says it: "12 minutes", "1 hour, 5 minutes", "6 minute read".
    static func spokenLength(_ length: ItemLength) -> String {
        switch onEnum(of: length) {
        case .unknown: return String(localized: "Length unknown")
        case .readingTime(let reading): return String(localized: "\(Int(reading.minutes)) minute read")
        case .duration(let duration):
            let formatter = DateComponentsFormatter()
            formatter.unitsStyle = .full
            formatter.allowedUnits = duration.seconds >= 60 ? [.hour, .minute] : [.second]
            return formatter.string(from: TimeInterval(duration.seconds)) ?? ""
        }
    }

    /// Nil for unplayed items: nothing is shown or said.
    static func progress(_ progress: MeTimeCore.Progress, kind: ItemKind) -> String? {
        switch onEnum(of: progress) {
        case .none: return nil
        case .finished: return String(localized: "Finished")
        case .partial(let partial):
            guard let fraction = partial.fraction?.doubleValue else { return String(localized: "Started") }
            let percent = Int((fraction * 100).rounded())
            switch onEnum(of: kind) {
            case .video: return String(localized: "\(percent)% watched")
            case .article, .link: return String(localized: "\(percent)% read")
            default: return String(localized: "\(percent)% played")
            }
        }
    }

    static func unavailableReason(_ reason: UnavailableReason) -> String {
        switch reason {
        case .fileMissing: String(localized: "This file is no longer in its folder.")
        case .removedAtSource: String(localized: "This item was removed from where it was saved.")
        }
    }

    /// The card's title: "Reel by <poster>" when the stored title is only the item's address.
    static func title(_ item: FeedItem) -> String {
        guard let byline = item.byline else { return item.title }
        switch byline.kind {
        case .reel: return String(localized: "Reel by \(byline.name)")
        case .video: return String(localized: "Video by \(byline.name)")
        case .post: return String(localized: "Post by \(byline.name)")
        }
    }

    /// "Podcast" or "Blog" for a show's card (feature 005, research R12).
    static func showKind(_ show: ShowSummary) -> String {
        switch show.type {
        case .podcast: String(localized: "Podcast")
        case .blog: String(localized: "Blog")
        default: String(localized: "Show")
        }
    }

    /// "12 episodes" or "12 posts".
    static func showCount(_ show: ShowSummary) -> String {
        let count = Int(show.episodeCount)
        return show.type == .blog
            ? String(localized: "\(count) posts")
            : String(localized: "\(count) episodes")
    }

    /// "Podcast, <title>, 12 episodes, 3 new" (FR-004), then a sign-in or update problem.
    static func showLabel(_ item: FeedItem, _ show: ShowSummary) -> String {
        [
            showKind(show),
            item.title,
            showCount(show),
            item.length.map(spokenLength),
            show.newCount > 0 ? String(localized: "\(Int(show.newCount)) new") : nil,
            show.needsSignIn
                ? (show.hasCredentials ? String(localized: "Sign-in failed") : String(localized: "Needs sign-in"))
                : nil,
            show.lastCheckFailed ? String(localized: "Couldn't update") : nil
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    /// The card as one VoiceOver entry (FR-017): title, kind, source, length, progress, saved time,
    /// then "has notes" and "unavailable" when they apply.
    static func label(_ item: FeedItem, saved savedAgo: SavedAgo? = nil) -> String {
        if let show = item.show { return showLabel(item, show) }
        let unavailable: Bool = if case .unavailable = onEnum(of: item.availability) { true } else { false }
        return [
            title(item),
            kind(item.kind),
            source(item.source.icon),
            item.length.map(spokenLength),
            progress(item.progress, kind: item.kind),
            saved(savedAgo ?? item.savedAgo),
            item.hasNotes ? String(localized: "Has notes") : nil,
            unavailable ? String(localized: "Unavailable") : nil
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }
}
