@preconcurrency import MeTimeCore
import SwiftUI

@main
struct MeTimeApp: App {
    @State private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .meTimeTheme()
                .task { await model.start() }
        }
    }
}
