@preconcurrency import MeTimeCore
import Foundation
import Observation
import os

/// The Library's loaded items for one core session (research.md R3, R10, R11): pages from the core
/// feed, the next page loaded as the end comes into view, and reloads down to the deepest place any
/// window is at, so no window's place is cut off (FR-004, FR-012; several iPad windows share this
/// model). Read errors are kept and shown, never dropped.
@MainActor
@Observable
final class LibraryFeedModel {
    /// Shows whose cards are on or near the screen (feature 005, research R11): checked when they
    /// appear, and again when the app comes back to the foreground.
    @ObservationIgnored var visibleShows = Set<String>()
    enum ReadError {
        /// Nothing could be read: the Library shows an error screen.
        case firstPage
        /// Part of the library couldn't be read: what's shown stays, with a banner.
        case laterPage
    }

    private let feed: LibraryFeed
    /// Which items are listed (feature 002, FR-020). Every window shares it; a new session starts without one.
    private(set) var filter = LibraryFilter.companion.NONE
    /// The filter `items` were read with; behind `filter` while a new choice is being read.
    private var listedFilter = LibraryFilter.companion.NONE
    /// The read for the latest filter chosen.
    @ObservationIgnored private(set) var showing: Task<Void, Never>?
    /// Changes when another filter's items replace the list, which then starts from the top.
    private(set) var listVersion = 0
    private(set) var items: [FeedItem] = []
    /// True once the first page has been read (empty or not).
    private(set) var loaded = false
    /// The last read's failure, until Try again or a later read succeeds.
    private(set) var error: ReadError?
    private var next: FeedCursor?
    private var loadingMore = false
    /// The position of the item at the top of each window showing the Library. A position, not an
    /// id, so a window whose top item is removed keeps its place.
    private var windowTops: [UUID: FeedCursor] = [:]

    static let pageSize: Int32 = 60
    /// Load the next page when an item this close to the end appears.
    private static let prefetch = 20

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
            let page = try await feed.firstPage(limit: Self.pageSize, filter: filter)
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
        let asked = filter
        guard let next, !loadingMore, error == nil,
              let index = items.lastIndex(where: { $0.id == item.id }),
              index >= items.count - Self.prefetch else { return }
        loadingMore = true
        defer { loadingMore = false }
        do {
            try BuildOverrides.simulatedFeedFailure(firstPage: false)
            let page = try await feed.pageAfter(cursor: next, limit: Self.pageSize, filter: asked)
            // A reload may have replaced the list meanwhile; only append to the list this page continues.
            guard self.next == next, filter == asked else { return }
            items += page.items
            self.next = page.next
        } catch {
            guard filter == asked else { return }
            failed(error, at: .laterPage)
        }
    }

    /// Records the item at the top of a window, so reloads keep that window's place too.
    func setTop(_ listKey: String?, window: UUID) {
        guard let listKey else { return }
        if let cursor = items.last(where: { $0.listKey == listKey })?.cursor { windowTops[window] = cursor }
    }

    /// The deepest place any window is at: reloads must reach it.
    private var deepestAnchor: FeedCursor? {
        windowTops.values.max { $1.isBelow(other: $0) }
    }

    /// Nothing is saved at all, as far as the last read knows.
    var isEmptyLibrary: Bool { loaded && items.isEmpty && !listedFilter.isActive }
    /// Items may be saved, but the filters keep none of them.
    var nothingMatches: Bool { loaded && items.isEmpty && listedFilter.isActive }
    /// There's nothing to filter in an empty library, or when nothing could be read.
    var showsFilters: Bool { filter.isActive || listedFilter.isActive || !items.isEmpty }

    /// Lists what `newFilter` keeps, from the top. The old list stays until the new one is read; if
    /// it can't be, the error screen shows rather than items the filter may not allow.
    func show(_ newFilter: LibraryFilter) {
        guard newFilter != filter else { return }
        filter = newFilter
        // A read for an earlier choice stops: nobody is waiting for it.
        showing?.cancel()
        showing = Task { await startList(filteredBy: newFilter) }
    }

    private func startList(filteredBy newFilter: LibraryFilter) async {
        do {
            let page = try await feed.firstPage(limit: Self.pageSize, filter: newFilter)
            // Another choice was made meanwhile: its own read fills the list.
            guard !Task.isCancelled else { return }
            replaceList(page.items, next: page.next)
            loaded = true
            error = nil
        } catch {
            guard !Task.isCancelled else { return }
            replaceList([], next: nil)
            failed(error, at: .firstPage)
        }
    }

    /// Replaces the list with another filter's: no window's place carries over.
    private func replaceList(_ newItems: [FeedItem], next newNext: FeedCursor?) {
        listedFilter = filter
        windowTops = [:]
        items = newItems
        next = newNext
        listVersion += 1
    }

    /// Reloads everything down to the deepest window's top item (and a page more), keeping every
    /// window's place.
    func reload() async {
        let anchor = deepestAnchor
        let asked = filter
        do {
            if items.isEmpty { try BuildOverrides.simulatedFeedFailure(firstPage: true) }
            let page = if let anchor {
                try await feed.pagesThrough(anchor: anchor, limit: Self.pageSize, filter: asked)
            } else {
                try await feed.firstPage(limit: Self.pageSize, filter: asked)
            }
            guard filter == asked else { return }
            // This read may have come back before `show`'s own, for the same new filter.
            listedFilter = asked
            items = page.items
            next = page.next
            loaded = true
            error = nil
        } catch {
            guard filter == asked else { return }
            failed(error, at: items.isEmpty ? .firstPage : .laterPage)
        }
    }

    /// Try again after an error: a full read if nothing loaded, else a reload that keeps the place.
    func retry() async {
        BuildOverrides.feedRetried()
        if loaded {
            await reload()
        } else {
            error = nil
            await loadFirst()
        }
    }

    /// Reloads on every change to items or notes while the Library is on screen.
    func watchChanges() async {
        for await _ in feed.changes {
            await reload()
        }
    }

    private func failed(_ failure: Error, at kind: ReadError) {
        AppModel.log.error("Library read failed: \(String(describing: type(of: failure)), privacy: .public)")
        error = kind
    }
}
