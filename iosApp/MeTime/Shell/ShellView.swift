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
                LibraryEmptyState().lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Playlists"), systemImage: "music.note.list", value: Area.playlists) {
                PlaylistsEmptyState().lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Insights"), systemImage: "chart.bar.xaxis", value: Area.insights) {
                InsightsEmptyState().lowStorageBanner($showLowStorage)
            }
            Tab(String(localized: "Settings"), systemImage: "gearshape", value: Area.settings) {
                SettingsView().lowStorageBanner($showLowStorage)
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .onChange(of: area) { _, newArea in model.recordArea(newArea) }
        .onChange(of: scenePhase) { _, phase in
            let isReturn = returns.phaseChanged(to: phase)
            if phase == .background { model.recordBackgrounded(area) }
            guard isReturn else { return }
            let onScreen = area
            Task {
                let next = await model.areaOnReturn(onScreen)
                if area == onScreen { area = next }
            }
        }
        .recoveredAlert($recovered)
    }
}

private extension View {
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
