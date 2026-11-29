@preconcurrency import MeTimeCore
import Foundation
import Observation

/// The Library's loaded items for one core session (research.md R3, R10): pages from the core
/// feed, the next page loaded as the end comes into view, and a reload around the item at the top
/// of the screen whenever the library changes, so nothing moves (FR-004, FR-012).
@MainActor
@Observable
final class LibraryFeedModel {
    private let feed: LibraryFeed
    private(set) var items: [FeedItem] = []
    /// True once the first page has been read (empty or not).
    private(set) var loaded = false
    private var next: FeedCursor?
    private var loadingMore = false

    static let pageSize: Int32 = 60
    /// Load the next page when an item this close to the end appears.
    private static let prefetch = 20

    init(feed: LibraryFeed) {
        self.feed = feed
    }

    func loadFirst() async {
        guard !loaded else { return }
        do {
            let page = try await feed.firstPage(limit: Self.pageSize)
            items = page.items
            next = page.next
            loaded = true
        } catch {
            AppModel.log.error("Library read failed: \(String(describing: type(of: error)), privacy: .public)")
        }
    }

    /// Loads the next page when `item` is near the end of what's loaded.
    func loadMore(after item: FeedItem) async {
        guard let next, !loadingMore,
              let index = items.lastIndex(where: { $0.id == item.id }),
              index >= items.count - Self.prefetch else { return }
        loadingMore = true
        defer { loadingMore = false }
        do {
            let page = try await feed.pageAfter(cursor: next, limit: Self.pageSize)
            // A reload may have replaced the list meanwhile; only append to the list this page continues.
            guard self.next == next else { return }
            items += page.items
            self.next = page.next
        } catch {
            AppModel.log.error("Library read failed: \(String(describing: type(of: error)), privacy: .public)")
        }
    }

    /// Reloads everything down to `topItemID` (the item at the top of the window asking), keeping
    /// the place. The position belongs to each window, not to this shared model.
    func reload(keeping topItemID: String?) async {
        let anchor = topItemID.flatMap { id in items.first { $0.id == id } }?.cursor
        do {
            let page = if let anchor {
                try await feed.pagesThrough(anchor: anchor, limit: Self.pageSize)
            } else {
                try await feed.firstPage(limit: Self.pageSize)
            }
            items = page.items
            next = page.next
            loaded = true
        } catch {
            AppModel.log.error("Library read failed: \(String(describing: type(of: error)), privacy: .public)")
        }
    }

    /// Reloads on every change to items or notes while the Library is on screen.
    func watchChanges(topItemID: @escaping @MainActor () -> String?) async {
        for await _ in feed.changes {
            await reload(keeping: topItemID())
        }
    }
}
