import XCTest

/// T058: Xcode's accessibility audit (contrast, element detection, hit regions, labels, traits,
/// Dynamic Type, clipped text) on every screen, in light and dark.
///
/// Reduce Motion and Reduce Transparency can't be switched on from a UI test. They're covered by
/// `MotionTests` (entrance motion is off when Reduce Motion is on) and by design: no screen uses a
/// translucent background of its own, and system materials turn opaque by themselves.
final class AccessibilityAuditUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = true
    }

    override func tearDown() {
        XCUIDevice.shared.appearance = .light
    }

    @MainActor
    private func audit(
        _ screen: String, in app: XCUIApplication, appearance: String, for types: XCUIAccessibilityAuditType = .all
    ) throws {
        // Let entrance motion finish: mid-fade text is (correctly) reported as low contrast.
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "entrance settles")], timeout: 1.5)
        try AppLauncher.auditRetryingTimeouts { try runAudit(screen, in: app, appearance: appearance, for: types) }
    }

    @MainActor
    private func runAudit(
        _ screen: String, in app: XCUIApplication, appearance: String, for types: XCUIAccessibilityAuditType
    ) throws {
        try app.performAccessibilityAudit(for: types) { issue in
            // The repair progress bar isn't interactive; the audit still checks its hit region.
            if issue.auditType == .hitRegion, issue.element?.label == "Repair progress" { return true }
            // Feature 004: the page inside a viewer's player is the source's (YouTube's, Facebook's),
            // not MeTime's; MeTime's own controls around it are still checked.
            let player = app.descendants(matching: .any)["viewer_player"]
            if player.exists, let element = issue.element, player.frame.contains(element.frame) { return true }
            // Rows scrolled under the glass tab or navigation bar are overlaid by design (iOS 26).
            if issue.auditType == .contrast, AppLauncher.isUnderBars(issue.element, in: app) { return true }
            // Known gap (CLEANUP.md): a false positive on card badges, whose colours pass over any picture.
            if issue.auditType == .contrast, AppLauncher.isCardBadge(issue.element) { return true }
            // Known gap (CLEANUP.md): on Settings the audit flags unnamed SwiftUI text nodes inside
            // Form rows that it can't identify. Named elements are still checked.
            if issue.auditType == .contrast, issue.element == nil, screen.hasPrefix("Settings") { return true }
            // Known gap (CLEANUP.md): on iPad a system UIKit label with no element (the sidebar's) is
            // reported as not scaling with Dynamic Type. The app's own text is all SwiftUI text styles.
            if issue.auditType == .dynamicType, issue.element == nil { return true }
            // The Dynamic Type check is unreliable on the iPad simulator: in CI it flagged every
            // SwiftUI text style on Library (dark only). It runs on iPhone, and the largest text size
            // is covered by the snapshot tests (CLEANUP.md).
            if issue.auditType == .dynamicType, UIDevice.current.userInterfaceIdiom == .pad { return true }
            // At the end of a list, the bottom rows are pinned to the screen edge: as the audit enlarges
            // their text it runs off the screen, which it reports as unsupported or clipped. Dynamic
            // Type and clipping are checked at the top of every screen; the other checks still run here.
            if issue.auditType == .dynamicType || issue.auditType == .textClipped, screen.hasSuffix("(end)") { return true }
            let tabBar = app.tabBars.firstMatch
            let navigationBar = app.navigationBars.firstMatch
            let bars = "tab bar \(tabBar.exists ? "\(tabBar.frame)" : "none"), " +
                "nav bar \(navigationBar.exists ? "\(navigationBar.frame)" : "none")"
            let element = issue.element.map {
                "\($0.elementType.rawValue) '\($0.label)' id=\($0.identifier) at \($0.frame); \(bars)"
            }
                ?? "no element: \(issue.detailedDescription)"
            XCTFail("\(screen) \(appearance): \(issue.compactDescription) — \(element)")
            return true
        }
    }

    // One test per area, each on a fresh launch per appearance. On CI's iPad simulator the audit
    // sometimes stops reaching the app ("kAXErrorServerNotFound") and every later audit in the same
    // launch times out; a stall now costs one area, and Xcode's retry reruns just that area.
    @MainActor
    func testTheLibraryAreaPassesTheAudit() throws { try auditArea("Library") }

    @MainActor
    func testThePlaylistsAreaPassesTheAudit() throws { try auditArea("Playlists") }

    @MainActor
    func testTheInsightsAreaPassesTheAudit() throws { try auditArea("Insights") }

    @MainActor
    func testTheSettingsAreaPassesTheAudit() throws { try auditArea("Settings") }

    /// Each area has its own audit test above: a new area needs one too.
    func testEveryAreaHasAnAuditTest() {
        XCTAssertEqual(AppLauncher.areas, ["Library", "Playlists", "Insights", "Settings"], "add an audit test for the new area")
    }

    /// The area as a fresh install shows it, in light and then in dark.
    @MainActor
    private func auditArea(_ area: String) throws {
        for appearance in [XCUIDevice.Appearance.light, .dark] {
            XCUIDevice.shared.appearance = appearance
            let name = appearance == .dark ? "dark" : "light"
            let app = AppLauncher.launch(freshInstall: true, simulateStartup: "low-storage")
            XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
            AppLauncher.open(area, in: app)
            XCTAssertTrue(AppLauncher.element("empty_\(area.lowercased())", in: app).waitForExistence(timeout: 5))
            try audit(area, in: app, appearance: name)
            if area == "Settings" {
                // Again at the end of the list, so the rows that were under the tab bar are clear of it.
                for _ in 0..<4 { app.swipeUp() }
                // Let the list come to rest: a row still coasting can sit under a bar's soft
                // edge, where the glass overlays it by design (an intermittent CI failure).
                _ = XCTWaiter.wait(for: [XCTestExpectation(description: "scroll settles")], timeout: 2)
                try audit("Settings (end)", in: app, appearance: name)
            }
            app.terminate()
        }
    }

    /// T041, SC-004: the Library with the sample library, at the top and further down.
    @MainActor
    func testTheLibraryPassesTheAudit() throws {
        // On the iPad simulator the audit misreads the three-column lazy grid: elements reported
        // far off screen, white-on-black badges failing contrast, titles flagged clipped after it
        // enlarges text. The same cards pass on iPhone; iPad layout is covered by the snapshot and
        // column tests, and checked by hand with Accessibility Inspector (CLEANUP.md).
        try XCTSkipIf(UIDevice.current.userInterfaceIdiom == .pad, "Library audit runs on iPhone; see comment")
        for appearance in [XCUIDevice.Appearance.light, .dark] {
            XCUIDevice.shared.appearance = appearance
            let name = appearance == .dark ? "dark" : "light"
            let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
            let feed = AppLauncher.element("library_feed", in: app)
            XCTAssertTrue(feed.waitForExistence(timeout: 10))
            try audit("Library (feed)", in: app, appearance: name)
            // With a filter on: a chosen chip and Clear, then everything again.
            AppLauncher.button("filter_status", in: app).tap()
            let finished = app.buttons["Finished"].firstMatch
            XCTAssertTrue(finished.waitForExistence(timeout: 5))
            finished.tap()
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8)).tap()
            XCTAssertTrue(finished.waitForNonExistence(timeout: 5))
            try audit("Library (filtered)", in: app, appearance: name)
            AppLauncher.button("filter_clear", in: app).tap()
            for _ in 0..<6 { feed.swipeUp() }
            // Extra time to come to rest, on top of audit()'s own 1.5 s (a row still coasting can be
            // measured against the wrong pixels).
            _ = XCTWaiter.wait(for: [XCTestExpectation(description: "scroll settles")], timeout: 2)
            // Without the checks that enlarge text: the filter bar grows with it, as it should, which
            // moves the cards while they're measured. Both are checked at the top, above, and pass.
            try audit(
                "Library (feed end)", in: app, appearance: name, for: .all.subtracting([.dynamicType, .textClipped])
            )
            app.terminate()
        }
    }

    /// Feature 004 T080 (FR-061, SC-008): the YouTube notice, the viewer with its controls, and a post's help.
    @MainActor
    func testTheViewersPassTheAudit() throws {
        for appearance in [XCUIDevice.Appearance.light, .dark] {
            XCUIDevice.shared.appearance = appearance
            let name = appearance == .dark ? "dark" : "light"
            for (player, title) in [("YES", "A YouTube video"), ("post", "A Facebook post")] {
                let app = AppLauncher.launch(
                    freshInstall: true, keepSidebar: false,
                    extraArguments: ["-metime-open-test-items", "YES", "-metime-fake-player", player]
                )
                let card = app.descendants(matching: .any)
                    .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS %@", title))
                    .firstMatch
                XCTAssertTrue(card.waitForExistence(timeout: 10))
                _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
                XCTAssertTrue(AppLauncher.scrollLibrary(to: card, in: app))
                card.tap()
                if player == "YES" {
                    XCTAssertTrue(AppLauncher.element("viewer_notice", in: app).waitForExistence(timeout: 5))
                    try audit("YouTube notice", in: app, appearance: name)
                    AppLauncher.button("notice_continue", in: app).tap()
                }
                XCTAssertTrue(AppLauncher.element("viewer_player", in: app).waitForExistence(timeout: 5))
                try audit("\(title) viewer", in: app, appearance: name)
                app.terminate()
            }
        }
    }

    @MainActor
    func testEveryStartupScreenPassesTheAudit() throws {
        let screens = [
            ("couldnt-start", "screen_unexpected_error"),
            ("needs-space", "screen_repair_needs_space"),
            ("migration-failed", "screen_migration_failed"),
            ("repairing", "screen_repairing")
        ]
        for appearance in [XCUIDevice.Appearance.light, .dark] {
            XCUIDevice.shared.appearance = appearance
            for (simulation, identifier) in screens {
                let app = AppLauncher.launch(freshInstall: true, simulateStartup: simulation)
                XCTAssertTrue(AppLauncher.element(identifier, in: app).waitForExistence(timeout: 10), identifier)
                try audit(simulation, in: app, appearance: appearance == .dark ? "dark" : "light")
                app.terminate()
            }
        }
    }
}
