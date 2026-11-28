@preconcurrency import MeTimeCore
import SwiftUI

/// The four main areas (T047, FR-003). A tab bar on iPhone and a sidebar on iPad (FR-015).
struct ShellView: View {
    @Environment(AppModel.self) private var model
    @State private var area: Area
    @State private var showLowStorage: Bool
    @State private var recovered: StartupNotice?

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
                LibraryEmptyState()
            }
            Tab(String(localized: "Playlists"), systemImage: "music.note.list", value: Area.playlists) {
                PlaylistsEmptyState()
            }
            Tab(String(localized: "Insights"), systemImage: "chart.bar.xaxis", value: Area.insights) {
                InsightsEmptyState()
            }
            Tab(String(localized: "Settings"), systemImage: "gearshape", value: Area.settings) {
                SettingsView()
            }
        }
        .tabViewStyle(.sidebarAdaptable)
        .safeAreaInset(edge: .top) {
            if showLowStorage {
                LowStorageBanner { showLowStorage = false }
            }
        }
        .onChange(of: area) { _, newArea in model.recordArea(newArea) }
        .recoveredAlert($recovered)
    }
}
