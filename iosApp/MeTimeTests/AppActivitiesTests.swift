@preconcurrency import MeTimeCore
import Foundation
import Testing
import UIKit
@testable import MeTime

/// Feature 004 T022 (FR-006, FR-012, research R2, R3): the in-app browser's extra actions.
@MainActor
struct AppActivitiesTests {
    @Test
    func openInBrowserHandsOnThePageCurrentlyShown() async {
        var opened: URL?
        let activity = OpenInBrowserActivity { page in
            opened = page
            return true
        }
        let followed = URL(string: "https://example.com/followed-link")!
        #expect(activity.canPerform(withActivityItems: ["text", followed]))
        activity.prepare(withActivityItems: ["text", followed])
        activity.perform()
        for _ in 0..<50 where opened == nil { await Task.yield() }
        #expect(opened == followed)
    }

    @Test
    func onlyWebAddressesAreHandedOn() {
        let activity = OpenInBrowserActivity { _ in true }
        #expect(!activity.canPerform(withActivityItems: [URL(string: "ftp://example.com/f")!]))
        #expect(!activity.canPerform(withActivityItems: ["https://example.com"]), "text isn't an address")
        #expect(OpenInBrowserActivity.webAddress(URL(string: "http://example.com")!) != nil)
    }

    @Test
    func openInAppIsNamedAfterTheAppAndSaysWhenItFails() async {
        var failed = false
        let activity = OpenInAppActivity(name: "Instagram", open: { false }, failed: { failed = true })
        #expect(activity.activityTitle == "Open in Instagram")
        activity.perform()
        for _ in 0..<50 where !failed { await Task.yield() }
        #expect(failed, "a failure is said, never silent")
    }

    @Test
    func anAppIsOfferedOnlyWhenInstalled() throws {
        let instagram = try #require(SourceProfiles.shared.forSource(source: "instagram").app)
        UserDefaults.standard.set("instagram", forKey: "metime-fake-installed-apps")
        defer { UserDefaults.standard.removeObject(forKey: "metime-fake-installed-apps") }
        #expect(ExternalApps.isInstalled(instagram))
        UserDefaults.standard.set("youtube", forKey: "metime-fake-installed-apps")
        #expect(!ExternalApps.isInstalled(instagram))
    }
}
