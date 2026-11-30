@preconcurrency import MeTimeCore
import SwiftUI

/// The Library (feature 002, US1): everything saved, newest first, as artwork-forward cards in an
/// adaptive grid: one column on iPhone, more on wider windows (FR-001–FR-003, FR-016). The tab
/// keeps the view alive, so the place survives switching areas (FR-012); live updates keep it by
/// item id (FR-004).
struct LibraryView: View {
    @Environment(AppModel.self) private var app
    @Environment(\.scenePhase) private var scenePhase
    let model: LibraryFeedModel
    @State private var unavailable: FeedItem?
    /// This window's place: each window keeps its own, the tab keeps it while switching areas.
    @State private var topItemID: String?
    @State private var windowID = UUID()
    /// The core's time, ticking each minute, so "Saved 2 min ago" stays true without re-reading.
    @State private var now: Int64 = 0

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
        Group {
            if model.error == .firstPage && model.items.isEmpty {
                FeedErrorScreen { Task { await model.retry() } }
            } else if model.loaded && model.items.isEmpty {
                LibraryEmptyState()
            } else {
                ScrollView {
                    LazyVGrid(
                        columns: [GridItem(.adaptive(minimum: 320), spacing: Tokens.Spacing.m, alignment: .top)],
                        spacing: Tokens.Spacing.m
                    ) {
                        ForEach(model.items, id: \.id) { item in
                            LibraryCard(item: item, now: now, pipeline: app.pictures, colors: app.core.cardColors) {
                                unavailable = item
                            }
                            .task { await model.loadMore(after: item) }
                        }
                    }
                    .scrollTargetLayout()
                    .padding(Tokens.Spacing.m)
                }
                .scrollPosition(id: $topItemID, anchor: .top)
                .onChange(of: topItemID) { _, top in model.setTop(top, window: windowID) }
                .accessibilityIdentifier("library_feed")
                // Errors are shown, never a blank or silently short list (R11, Constitution XI).
                .safeAreaInset(edge: .top, spacing: 0) {
                    if model.error != nil {
                        FeedErrorBanner { Task { await model.retry() } }
                    }
                }
            }
        }
        .task(id: ObjectIdentifier(model)) {
            // Coming back reloads: changes made while another area was showing weren't watched.
            if model.loaded { await model.reload() } else { await model.loadFirst() }
            // Only while the Library is on screen (contract): the task ends when it goes away.
            await model.watchChanges()
        }
        .task(id: ObjectIdentifier(model)) { await tickClock() }
        // Back in the app: labels catch up at once.
        .onChange(of: scenePhase) { _, phase in
            if phase == .active { now = app.core.nowMillis() }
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
