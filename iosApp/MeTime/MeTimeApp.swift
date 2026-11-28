@preconcurrency import MeTimeCore
import SwiftUI

@main
struct MeTimeApp: App {
    @State private var model = AppModel()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .task { await model.start() }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .background { model.recordBackgrounded() }
        }
    }
}
