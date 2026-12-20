@preconcurrency import MeTimeCore
import Foundation
import Testing
import UIKit
@testable import MeTime

/// Feature 004 T018 (research R10, FR-012): every app a source profile names has its probe scheme
/// in `LSApplicationQueriesSchemes`; without it iOS always says the app isn't installed.
struct AppDeclarationsTests {
    @Test
    func everyProfileAppsSchemeIsDeclared() {
        let declared = Set(Bundle.main.object(forInfoDictionaryKey: "LSApplicationQueriesSchemes") as? [String] ?? [])
        for app in SourceProfiles.shared.apps {
            #expect(declared.contains(app.iosProbeScheme), "\(app.name): \(app.iosProbeScheme) not declared")
        }
        #expect(declared.count <= 50, "Apple allows at most 50 query schemes")
    }

    /// Feature 005 T005 (research R9): episodes keep playing in the background and on the lock screen.
    @Test
    func audioPlaysInTheBackground() {
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        #expect(modes.contains("audio"))
    }

    /// The system silently shows a blank launch screen when a name here isn't in the asset catalog.
    @Test
    func theLaunchScreensPictureAndColorExist() throws {
        let screen = try #require(Bundle.main.object(forInfoDictionaryKey: "UILaunchScreen") as? [String: Any])
        let picture = try #require(screen["UIImageName"] as? String)
        let color = try #require(screen["UIColorName"] as? String)
        #expect(UIImage(named: picture) != nil)
        #expect(UIColor(named: color) != nil)
    }
}
