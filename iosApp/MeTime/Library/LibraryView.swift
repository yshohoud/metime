@preconcurrency import MeTimeCore
import Nuke
import SwiftUI

/// The Library (feature 002, US1): everything saved, newest first, as artwork-forward cards in an
/// adaptive grid: one column on iPhone, more on wider windows (FR-001–FR-003, FR-016). The tab
/// keeps the view alive, so the place survives switching areas (FR-012); live updates keep it by
/// item id (FR-004).
struct LibraryView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    let model: LibraryFeedModel
    @State private var unavailable: FeedItem?
    @State private var windowID = UUID()
    /// The core's time, ticking each minute, so "Saved 2 min ago" stays true without re-reading.
    @State private var now: Int64 = 0
    /// Deleting and undoing (feature 003 US6).
    @State private var deletes: DeleteUndo?
    /// Opening items in their viewers (feature 004).
    @State private var opener: OpenCoordinator?
    @Environment(\.undoManager) private var undoManager

    private func tickClock() async {
        while true {
            now = app.core.nowMillis()
            do {
                try await Task.sleep(for: .seconds(60))
            } catch {
                // Only cancellation: the Library left the screen.
                return
            }
        }
    }

    var body: some View {
        // A ZStack, not a Group: the filter bar above it stays the same view whatever is shown, so a
        // filter's menu stays open while its choices change the list.
        ZStack {
            if model.error == .firstPage && model.items.isEmpty {
                FeedErrorScreen { Task { await model.retry() } }
            } else if model.isEmptyLibrary {
                LibraryEmptyState()
            } else if model.nothingMatches {
                NoFilterMatches { model.show(LibraryFilter.companion.NONE) }
            } else {
                FeedScroll(model: model, windowID: windowID) {
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 320), spacing: Tokens.Spacing.m, alignment: .top)],
                        spacing: Tokens.Spacing.m
                    ) {
                        // On iPad, SwiftUI builds a lazy grid's cells on a background renderer. This
                        // closure therefore only stores values (captured here, on the main actor) in a
                        // FeedCell, whose body runs on the main actor; reading main-actor state inside
                        // it would trip Swift 6's isolation check and stop the app.
                        let cell = FeedCell.Context(
                            model: model,
                            pipeline: app.pictures,
                            colors: app.core.cardColors,
                            now: now,
                            onUnavailable: { unavailable = $0 },
                            onPictureNotKept: { [app] in app.keepShownPicture($0) },
                            onDelete: { [deletes, undoManager] item in
                                Task { await deletes?.delete(item, undoManager: undoManager) }
                            },
                            onOpen: { [opener] item in Task { await opener?.open(item) } },
                            onMarkFinished: { [opener] item, finished in
                                Task { await opener?.markFinished(item, finished) }
                            },
                            onMarkAllSeen: { [opener] item in Task { await opener?.markAllSeen(item) } },
                            onSignIn: { [opener] item in opener?.openShow(item.id, signIn: true) },
                            onFollow: { [opener] item in
                                opener?.followFeed = item.followableFeed.map(FollowFeed.init(address:))
                            },
                            checkShows: { [app] ids in app.core.feedChecks.libraryShowing(visibleItemIds: ids) }
                        )
                        ForEach(model.items, id: \.listKey) { @Sendable item in
                            FeedCell(item: item, context: cell)
                        }
                    }
                    .scrollTargetLayout()
                    .padding(Tokens.Spacing.m)
                }
                // Another filter's list is a new one, starting from its top.
                .id(model.listVersion)
                // Errors are shown, never a blank or silently short list (R11, Constitution XI).
                .safeAreaInset(edge: .top, spacing: 0) {
                    if model.error != nil {
                        FeedErrorBanner { Task { await model.retry() } }
                    }
                }
            }
        }
        .safeAreaBar(edge: .top, spacing: 0) {
            if model.showsFilters {
                LibraryFilterBar(filter: model.filter) { model.show($0) }
            }
        }
        .task(id: ObjectIdentifier(model)) {
            // Coming back reloads: changes made while another area was showing weren't watched.
            if model.loaded { await model.reload() } else { await model.loadFirst() }
            // Only while the Library is on screen (contract): the task ends when it goes away.
            await model.watchChanges()
        }
        .task(id: ObjectIdentifier(model)) { await tickClock() }
        .task { if deletes == nil { deletes = DeleteUndo(items: app.core.items) } }
        .task { if opener == nil { opener = OpenCoordinator(core: app.core) } }
        .modifier(LibraryShows(model: model, opener: opener))
        .fullScreenCover(
            item: Binding(get: { opener?.presented }, set: { opener?.presented = $0 }),
            onDismiss: {},
            content: { shown in
            Group {
                if let embed = shown.embed {
                    EmbedViewer(
                        plan: embed,
                        session: shown.session,
                        core: app.core,
                        onClose: { [opener] in opener?.presented = nil },
                        onLeave: { [opener] url in opener?.leave(url, from: shown) },
                        onOpenInApp: { [opener] in opener?.openInApp(shown) },
                        onOpenInBrowser: { Task { await UIApplication.shared.open(shown.url) } }
                    )
                } else {
                    InAppBrowser(
                        url: shown.url,
                        activities: { [opener] page in opener?.activities(for: shown, page: page) ?? [] },
                        onDone: { [opener] in opener?.presented = nil }
                    )
                    .ignoresSafeArea()
                }
            }
            // The window closing takes the viewer with it: its session closes too.
            .onDisappear { [opener] in if opener?.presented?.id == shown.id { opener?.presented = nil } }
            // Shown over the browser, which covers the Library (review M3).
            .alert(
                opener?.message ?? "",
                isPresented: Binding(get: { opener?.message != nil }, set: { if !$0 { opener?.clearMessage() } })
            ) {
                Button(String(localized: "OK"), role: .cancel) { opener?.clearMessage() }
            }
            }
        )
        .alert(
            opener?.message ?? "",
            isPresented: Binding(get: { opener?.message != nil }, set: { if !$0 { opener?.clearMessage() } })
        ) {
            Button(String(localized: "OK"), role: .cancel) { opener?.clearMessage() }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if let offer = deletes?.offer {
                UndoCapsule(title: offer.title) { Task { await deletes?.undo(offer) } }
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.easeInOut(duration: Tokens.Motion.medium), value: deletes?.offer)
        .alert(
            deletes?.failure ?? "",
            isPresented: Binding(get: { deletes?.failure != nil }, set: { if !$0 { deletes?.clearFailure() } })
        ) {
            Button(String(localized: "OK"), role: .cancel) { deletes?.clearFailure() }
        }
        // Back in the app: labels catch up at once.
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { now = app.core.nowMillis() }
            opener?.scenePhaseChanged(phase)
        }
        .alert(
            String(localized: "This item is unavailable"),
            isPresented: Binding(get: { unavailable != nil }, set: { if !$0 { unavailable = nil } }),
            presenting: unavailable
        ) { _ in
            Button(String(localized: "OK"), role: .cancel) { unavailable = nil }
        } message: { item in
            if case .unavailable(let gone) = onEnum(of: item.availability) {
                Text(CardText.unavailableReason(gone.reason))
            }
        }
    }
}

/// The scrolling list and this window's place in it: each window keeps its own, and the tab keeps it
/// while switching areas (FR-012).
private struct FeedScroll<Content: View>: View {
    let model: LibraryFeedModel
    let windowID: UUID
    @ViewBuilder let content: Content
    @State private var topKey: String?

    var body: some View {
        ScrollView { content }
            .scrollPosition(id: $topKey, anchor: .top)
            .onChange(of: topKey) { _, top in model.setTop(top, window: windowID) }
            .accessibilityIdentifier("library_feed")
    }
}

/// One grid cell: the card, and loading the next page when it appears. Its initializer is
/// nonisolated so the grid can build cells off the main actor; its body runs on the main actor.
private struct FeedCell: View {
    /// What every cell needs, captured once on the main actor.
    struct Context: @unchecked Sendable {
        let model: LibraryFeedModel
        let pipeline: ImagePipeline
        let colors: CardColors
        let now: Int64
        let onUnavailable: @MainActor (FeedItem) -> Void
        let onPictureNotKept: @MainActor (FeedItem) -> Void
        let onDelete: @MainActor (FeedItem) -> Void
        let onOpen: @MainActor (FeedItem) -> Void
        let onMarkFinished: @MainActor (FeedItem, Bool) -> Void
        let onMarkAllSeen: @MainActor (FeedItem) -> Void
        let onSignIn: @MainActor (FeedItem) -> Void
        let onFollow: @MainActor (FeedItem) -> Void
        /// Shows on or near the screen: the core checks the stale ones (research R11).
        let checkShows: @MainActor (Set<String>) -> Void
    }

    nonisolated(unsafe) let item: FeedItem
    let context: Context

    nonisolated init(item: FeedItem, context: Context) {
        self.item = item
        self.context = context
    }

    var body: some View {
        LibraryCard(
            item: item,
            now: context.now,
            pipeline: context.pipeline,
            colors: context.colors,
            onUnavailable: { context.onUnavailable(item) },
            onPictureNotKept: { context.onPictureNotKept(item) },
            onDelete: { context.onDelete(item) },
            onOpen: { context.onOpen(item) },
            onMarkFinished: { context.onMarkFinished(item, $0) },
            onMarkAllSeen: { context.onMarkAllSeen(item) },
            onSignIn: { context.onSignIn(item) },
            onFollow: { context.onFollow(item) }
        )
        .task { await context.model.loadMore(after: item) }
        .onAppear {
            guard item.show != nil else { return }
            context.model.visibleShows.insert(item.id)
            context.checkShows([item.id])
        }
        .onDisappear { context.model.visibleShows.remove(item.id) }
    }
}

/// Feature 005 in the Library: "Add item", a show's screen, and checking shows on screen
/// when they're stale (research R11, the 4-hour rule).
private struct LibraryShows: ViewModifier {
    @Environment(AppModel.self) private var app
    let model: LibraryFeedModel
    let opener: OpenCoordinator?
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var addingShow = false
    /// "Saved to Me Time" after "Add item" saved a link.
    @State private var savedNotice: SavedNotice?

    @Environment(\.scenePhase) private var scenePhase

    func body(content: Content) -> some View {
        content
            // Back in the foreground: the shows on screen may have gone stale (FR-060).
            .onChange(of: scenePhase) { _, phase in
                if phase == .active, !model.visibleShows.isEmpty {
                    app.core.feedChecks.libraryShowing(visibleItemIds: model.visibleShows)
                }
            }
            .navigationDestination(item: Binding(get: { opener?.openedShow }, set: { opener?.openedShow = $0 })) { itemId in
                ShowView(itemId: itemId, signIn: opener?.takeSignIn(itemId) ?? false)
            }
            .toolbar {
                if app.core.supportsShows {
                    ToolbarItem(placement: .primaryAction) {
                        Button(String(localized: "Add item"), systemImage: "plus") { addingShow = true }
                            .accessibilityIdentifier("add_show")
                    }
                }
            }
            .sheet(isPresented: $addingShow) {
                AddShowSheet(
                    onShow: { [opener] itemId in opener?.openedShow = itemId },
                    onSaved: { [app] already in
                        savedNotice = SavedNotice(alreadySaved: already)
                        // Its title and picture are looked up as a share's are.
                        Task { await app.runDueLookups() }
                    }
                )
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if let notice = savedNotice {
                    SavedNoticeCapsule(notice: notice) { if savedNotice == notice { savedNotice = nil } }
                        .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                }
            }
            .animation(.easeInOut(duration: Tokens.Motion.medium), value: savedNotice)
            .sheet(item: Binding(get: { opener?.followFeed }, set: { opener?.followFeed = $0 })) { follow in
                AddShowSheet(onShow: { [opener] itemId in opener?.openedShow = itemId }, initialAddress: follow.address)
            }
    }
}
