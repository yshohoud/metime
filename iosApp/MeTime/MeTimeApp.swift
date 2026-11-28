import MeTimeCore
import SwiftUI

@main
struct MeTimeApp: App {
    var body: some Scene {
        WindowGroup {
            Text(CoreInfo.shared.NAME)
        }
    }
}
