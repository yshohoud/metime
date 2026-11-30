@preconcurrency import MeTimeCore
import Foundation
import Observation
import os

/// The Library's loaded items for one core session (research.md R3, R10, R11): pages from the core
/// feed, the next page loaded as the end comes into view, and reloads that keep the item at the top
/// of the asking window at the top (FR-004, FR-012). Read errors are kept and shown, never dropped.
@MainActor
@Observable
final class LibraryFeedModel {
    enum ReadError {
        /// Nothing could be read: the Library shows an error screen.
        case firstPage
        /// Part of the library couldn't be read: what's shown stays, with a banner.
        case laterPage
    }

    private let feed: LibraryFeed
    private(set) var items: [FeedItem] = []
    /// True once the first page has been read (empty or not).
    private(set) var loaded = false
    /// The last read's failure, until Try again or a later read succeeds.
    private(set) var error: ReadError?
    private var next: FeedCursor?
    private var loadingMore = false

    static let pageSize: Int32 = 60
    /// Load the next page when an item this close to the end appears.
    private static let prefetch = 20
    /// "Saved 2 min ago" stays true: re-read this often while the Library is visible.
    static let labelRefresh: Duration = .seconds(60)

    /// SC-001: time from opening the Library to its first cards (LibraryPerformanceTests, T033).
    nonisolated static let signposter = OSSignposter(subsystem: "com.shohoud.metime", category: "library")

    init(feed: LibraryFeed) {
        self.feed = feed
    }

    func loadFirst() async {
        guard !loaded else { return }
        let interval = Self.signposter.beginInterval("LibraryFirstPage")
        defer { Self.signposter.endInterval("LibraryFirstPage", interval) }
        do {
            try BuildOverrides.simulatedFeedFailure(firstPage: true)
            let page = try await feed.firstPage(limit: Self.pageSize)
            items = page.items
            next = page.next
            loaded = true
            error = nil
        } catch {
            failed(error, at: .firstPage)
        }
    }

    /// Loads the next page when `item` is near the end of what's loaded.
    func loadMore(after item: FeedItem) async {
        guard let next, !loadingMore, error == nil,
              let index = items.lastIndex(where: { $0.id == item.id }),
              index >= items.count - Self.prefetch else { return }
        loadingMore = true
        defer { loadingMore = false }
        do {
            try BuildOverrides.simulatedFeedFailure(firstPage: false)
            let page = try await feed.pageAfter(cursor: next, limit: Self.pageSize)
            // A reload may have replaced the list meanwhile; only append to the list this page continues.
            guard self.next == next else { return }
            items += page.items
            self.next = page.next
        } catch {
            failed(error, at: .laterPage)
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
            error = nil
        } catch {
            failed(error, at: items.isEmpty ? .firstPage : .laterPage)
        }
    }

    /// Try again after an error: a full read if nothing loaded, else a reload that keeps the place.
    func retry(keeping topItemID: String?) async {
        error = nil
        if loaded { await reload(keeping: topItemID) } else { await loadFirst() }
    }

    /// Reloads on every change to items or notes while the Library is on screen.
    func watchChanges(topItemID: @escaping @MainActor () -> String?) async {
        for await _ in feed.changes {
            await reload(keeping: topItemID())
        }
    }

    /// Reloads once a minute while the Library is on screen, so "Saved 2 min ago" stays true.
    func refreshLabels(topItemID: @escaping @MainActor () -> String?) async {
        while true {
            do {
                try await Task.sleep(for: Self.labelRefresh)
            } catch {
                // Only cancellation: the Library left the screen.
                return
            }
            await reload(keeping: topItemID())
        }
    }

    private func failed(_ failure: Error, at kind: ReadError) {
        AppModel.log.error("Library read failed: \(String(describing: type(of: failure)), privacy: .public)")
        error = kind
    }
}
