@preconcurrency import MeTimeCore
import SwiftUI

/// The four main areas (T047, FR-003). A tab bar on iPhone and a sidebar on iPad (FR-015).
struct ShellView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var area: Area
    @State private var showLowStorage: Bool
    @State private var recovered: StartupNotice?
    @State private var returns = ReturnTracker()
    @State private var salvaging: ExportKind?

    init(initialArea: Area, notice: StartupNotice?) {
        _area = State(initialValue: initialArea)
        _showLowStorage = State(initialValue: notice == .lowStorage)
        switch notice {
        case .recovered, .startedFresh: _recovered = State(initialValue: notice)
        default: _recovered = State(initialValue: nil)
        }
    }

    var body: some View {
        TabView(selection: $area) {
            Tab(String(localized: "Library"), systemImage: "play.square.stack", value: Area.library) {
                // A stack for a show's screen (feature 005); the Library itself has no title bar of its own.
                NavigationStack {
                    Group {
                        if let library = model.library {
                            LibraryView(model: library)
                        } else {
                            LibraryEmptyState()
                        }
                    }
                    .toolbarTitleDisplayMode(.inline)
                }
                .setAsideSharesNotice()
                .lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Playlists"), systemImage: "music.note.list", value: Area.playlists) {
                PlaylistsEmptyState().lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Insights"), systemImage: "chart.bar.xaxis", value: Area.insights) {
                InsightsEmptyState().lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Settings"), systemImage: "gearshape", value: Area.settings) {
                // Inside its navigation stack, so the banner doesn't cover the title.
                SettingsView(lowStorage: $showLowStorage)
            }
        }
        .modifier(PlayerAccessory(player: model.player))
        .tabViewStyle(.sidebarAdaptable)
        // iPad opens with the sidebar showing, in both orientations (FR-015).
        .defaultAdaptableTabBarPlacement(.sidebar)
        .onChange(of: area) { _, newArea in model.recordArea(newArea) }
        .onChange(of: scenePhase) { _, phase in
            let isReturn = returns.phaseChanged(to: phase)
            if phase == .background { model.recordBackgrounded(area) }
            // Feed checks never run in the background (contracts/feed-fetch.md, stage 1 review).
            if phase == .background { model.feedRunner?.stop() }
            if phase == .active { model.feedRunner?.start() }
            guard isReturn else { return }
            let onScreen = area
            Task {
                let next = await model.areaOnReturn(onScreen)
                if area == onScreen { area = next }
            }
        }
        .recoveredAlert($recovered) { salvaging = .salvage }
        .sheet(item: $salvaging) { kind in
            ExportSheet(kind: kind) { salvaging = nil }
        }
    }
}

extension View {
    /// The low-storage banner, placed on each tab's own content so it pushes that content down
    /// instead of covering it (a `safeAreaInset` on the `TabView` doesn't reach its tabs).
    func lowStorageBanner(_ isShown: Binding<Bool>) -> some View {
        safeAreaInset(edge: .top) {
            if isShown.wrappedValue {
                LowStorageBanner { isShown.wrappedValue = false }
            }
        }
    }
}

/// The mini player above the tab bar while an episode is loaded, the full player and the video
/// player (feature 005 T036, T037).
private struct PlayerAccessory: ViewModifier {
    let player: AudioPlayerController
    @State private var expanded = false

    func body(content: Content) -> some View {
        accessory(content)
            .sheet(isPresented: $expanded) { FullPlayerSheet(player: player) }
            .fullScreenCover(isPresented: Binding(get: { player.showsVideo }, set: { player.showsVideo = $0 })) {
                VideoPlayerView(player: player.player).ignoresSafeArea()
            }
            .alert(
                player.message ?? "",
                isPresented: Binding(get: { player.message != nil }, set: { if !$0 { player.message = nil } })
            ) {
                Button(String(localized: "OK"), role: .cancel) { player.message = nil }
            }
    }

    @ViewBuilder
    private func accessory(_ content: Content) -> some View {
        if #available(iOS 26.1, *) {
            content.tabViewBottomAccessory(isEnabled: player.current != nil) {
                MiniPlayer(player: player) { expanded = true }
            }
        } else {
            content.tabViewBottomAccessory {
                MiniPlayer(player: player) { expanded = true }
            }
        }
    }
}
