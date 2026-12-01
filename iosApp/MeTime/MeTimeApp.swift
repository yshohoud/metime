@preconcurrency import MeTimeCore
import SwiftUI

@main
struct MeTimeApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) private var appDelegate
    @State private var model = AppModel()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .meTimeTheme()
                .task { await model.start() }
        }
        .onChange(of: scenePhase) { _, phase in
            // Shares saved while MeTime was away, and lookups that came due (feature 003).
            if phase == .active { Task { await model.libraryChangedElsewhere() } }
        }
    }
}
