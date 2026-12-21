import XCTest

/// Launches MeTime in a known state using debug-only launch arguments (MeTime/Debug/DebugOverrides.swift).
enum AppLauncher {
    static let areas = ["Library", "Playlists", "Insights", "Settings"]

    /// Pins language and locale so text and number formatting match the assertions, and skips the
    /// second the splash picture stays.
    static let baseArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US", "-metime-skip-splash-hold", "YES"]

    @MainActor
    static func launch(
        freshInstall: Bool = false,
        clockOffsetHours: Int = 0,
        simulateStartup: String? = nil,
        loadSample: Bool = false,
        damageLibrary: String? = nil,
        recordNetwork: Bool = false,
        keepSidebar: Bool = true,
        pictureTestLibrary: String? = nil,
        testMarkers: Bool = false,
        simulateFeedError: String? = nil,
        shareLink: String? = nil,
        setAsideShare: Bool = false,
        undoSeconds: Int? = nil,
        extraArguments: [String] = []
    ) -> XCUIApplication {
        let app = XCUIApplication()
        var arguments = baseArguments
        if freshInstall { arguments += ["-metime-reset", "YES"] }
        // Only pass overrides a test needs: launch arguments shadow the debug menu's own settings.
        if clockOffsetHours != 0 { arguments += ["-metime-clock-offset-hours", String(clockOffsetHours)] }
        let flags = [
            "-metime-load-sample": loadSample, "-metime-record-network": recordNetwork, "-metime-test-markers": testMarkers,
            "-metime-set-aside-share": setAsideShare
        ]
        for (flag, enabled) in flags where enabled { arguments += [flag, "YES"] }
        let values = [
            "-metime-simulate-startup": simulateStartup, "-metime-damage-library": damageLibrary,
            "-metime-picture-test-library": pictureTestLibrary, "-metime-share-link": shareLink,
            "-metime-simulate-feed-error": simulateFeedError, "-metime-undo-seconds": undoSeconds.map(String.init)
        ]
        for (name, value) in values { if let value { arguments += [name, value] } }
        app.launchArguments = arguments + extraArguments
        app.launch()
        if !keepSidebar { closeSidebarOverlay(in: app) }
        return app
    }

    /// On iPad in portrait the app opens with the sidebar over the content, dimming it (feature
    /// 001 FR-015); the first tap would only close it, and audits would measure the dimmed screen.
    /// Library tests launch with `keepSidebar: false` to close it.
    /// Choosing the area that's already selected closes it. No-op on iPhone and in landscape.
    @MainActor
    static func closeSidebarOverlay(in app: XCUIApplication) {
        guard isPad else { return }
        let row = app.collectionViews.cells.containing(.staticText, identifier: "Library").firstMatch
        guard row.waitForExistence(timeout: 3), app.windows.firstMatch.frame.width < app.windows.firstMatch.frame.height else {
            return
        }
        let selected = app.collectionViews.cells.matching(NSPredicate(format: "isSelected == true")).firstMatch
        (selected.exists ? selected : row).tap()
    }

    /// Taps a main area in the tab bar (iPhone) or the sidebar (iPad).
    @MainActor
    static func open(_ area: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[area]
        let sidebarRow = app.collectionViews.cells.containing(.staticText, identifier: area).firstMatch
        // Whichever is on screen: the tab bar (iPhone), the sidebar, or the floating bar at the
        // top (iPad with the sidebar closed, where the hidden sidebar's rows still exist).
        if tab.exists && tab.isHittable {
            // On a busy CI runner the iOS 26 tab bar sometimes drops a synthesized tap: its
            // highlight slides to the tab and back, and the tab isn't selected. Tap again then.
            // Always tap once: a tap on the selected tab returns it to its first screen.
            tab.tap()
            for _ in 0..<2 {
                if tab.wait(for: \.isSelected, toEqual: true, timeout: 2) { break }
                XCTContext.runActivity(named: "The tab bar dropped a tap on \(area); tapping again") { _ in
                    tab.tap()
                }
            }
        } else if sidebarRow.exists && sidebarRow.isHittable {
            sidebarRow.tap()
        } else {
            app.buttons[area].firstMatch.tap()
        }
    }

    /// Opens the debug menu from Settings, scrolling down to its entry at the end of the list.
    @MainActor
    @discardableResult
    static func openDebugMenu(in app: XCUIApplication) -> Bool {
        // The row's visible label: the identifier resolves to a container that a tap doesn't open.
        let row = app.staticTexts["Debug menu (debug builds only)"]
        var swipes = 0
        while !(row.exists && row.isHittable) && swipes < 6 {
            app.swipeUp()
            swipes += 1
        }
        guard row.waitForExistence(timeout: 2) else { return false }
        // A tap while the list is still coasting from a swipe is ignored: tap until the menu opens.
        for _ in 0..<3 {
            row.tap()
            if app.navigationBars["Debug menu"].waitForExistence(timeout: 2) { return true }
        }
        return false
    }

    /// True when [element] sits under the floating tab bar, the navigation bar (or above it, under the
    /// status bar) or the low-storage banner, where content is overlaid by the bars' glass by design
    /// and a contrast measurement says nothing about the app's colours. Includes each bar's soft
    /// blurred edge, up to 48 points tall in iOS 26.
    @MainActor
    static func isUnderBars(_ element: XCUIElement?, in app: XCUIApplication) -> Bool {
        guard let element else { return false }
        // The filters are the bar: they and the text inside them are checked, not excused.
        let chips = app.buttons.matching(NSPredicate(format: "identifier BEGINSWITH 'filter_'")).allElementsBoundByIndex
        if chips.contains(where: { $0.exists && $0.frame.contains(element.frame) }) { return false }
        let tabBar = app.tabBars.firstMatch
        if tabBar.exists, element.frame.intersects(tabBar.frame.insetBy(dx: 0, dy: -48)) { return true }
        // The low-storage banner sits above scrolling content like a bar.
        // Each tab keeps its own copy of the banner; check them all, not just the first found.
        let banners = app.descendants(matching: .any).matching(identifier: "banner_low_storage").allElementsBoundByIndex
        for banner in banners where banner.exists && !banner.frame.isEmpty {
            if element.frame.intersects(banner.frame.insetBy(dx: 0, dy: -24)) { return true }
        }
        // The Library's filters cover the cards that scroll under them, and the bar's scroll-edge
        // effect (iOS 26) fades the text just below its edge by design.
        let filters = app.descendants(matching: .any)["library_filters"].firstMatch
        if filters.exists, element.frame.intersects(filters.frame.insetBy(dx: 0, dy: -24)) { return true }
        let navigationBar = app.navigationBars.firstMatch
        if navigationBar.exists {
            // From the top of the screen: a row scrolled up past the bar sits under the status bar.
            let bar = navigationBar.frame
            let edge = CGRect(x: bar.minX, y: 0, width: bar.width, height: bar.maxY + 44)
            if element.frame.intersects(edge) { return true }
        }
        // Partly off the top of the screen, whether or not a navigation bar covers it.
        return element.frame.minY < 0
    }

    /// True for a card's badge (duration, "Unavailable"): white on a 70 % black scrim is at least 8:1
    /// over any picture, but the contrast audit sometimes judges the text against the picture showing
    /// at the scrim's rounded corners (white on the sample's red is 4.6:1, "nearly passed").
    @MainActor
    static func isCardBadge(_ element: XCUIElement?) -> Bool { element?.identifier == "card_badge" }

    /// Scrolls until [element] can be tapped: down first, then back up. Lists only create rows as
    /// they scroll into view, so this also finds rows that don't exist yet.
    @MainActor
    @discardableResult
    static func scrollTo(_ element: XCUIElement, in app: XCUIApplication) -> Bool {
        // Visible and clear of the bars: a row under a bar's edge counts as hittable, but a tap there
        // lands on the bar.
        let ready = { element.exists && element.isHittable && !isUnderBars(element, in: app) }
        var found = false
        for down in [true, false] where !found {
            for _ in 0..<6 {
                if ready() {
                    found = true
                    break
                }
                if down { app.swipeUp() } else { app.swipeDown() }
            }
        }
        // A tap while the list is still coasting from a swipe is ignored.
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "scroll settles")], timeout: 1)
        return ready() || (element.exists && element.isHittable)
    }

    /// Sets a SwiftUI switch, tapping its trailing edge and retrying while the value hasn't changed
    /// (a tap during scrolling, or on a slow simulator, can be dropped).
    @MainActor
    @discardableResult
    static func setSwitch(_ toggle: XCUIElement, on isOn: Bool, in app: XCUIApplication) -> Bool {
        let wanted = isOn ? "1" : "0"
        scrollTo(toggle, in: app)
        for _ in 0..<3 {
            if (toggle.value as? String) == wanted { return true }
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            let changed = XCTNSPredicateExpectation(predicate: NSPredicate(format: "value == %@", wanted), object: toggle)
            if XCTWaiter.wait(for: [changed], timeout: 3) == .completed { return true }
        }
        return (toggle.value as? String) == wanted
    }

    /// Waits until the main navigation (tab bar on iPhone, sidebar on iPad) is on screen.
    @MainActor
    static func waitForShell(in app: XCUIApplication, timeout: TimeInterval = 10) -> Bool {
        let tab = app.tabBars.buttons["Settings"]
        let row = app.collectionViews.cells.containing(.staticText, identifier: "Settings").firstMatch
        // iPad with the sidebar closed: the floating bar at the top. Without it, an app reopening on
        // Settings there was never seen as ready (NoNetworkUITests, CLEANUP.md).
        let bar = app.buttons.matching(NSPredicate(format: "label == 'Settings'")).firstMatch
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if tab.exists || row.exists || bar.exists { return true }
            _ = tab.waitForExistence(timeout: 0.5)
        }
        return false
    }

    @MainActor
    static func element(_ identifier: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[identifier].firstMatch
    }

    /// A button by identifier, for tapping.
    @MainActor
    static func button(_ identifier: String, in app: XCUIApplication) -> XCUIElement {
        app.buttons[identifier].firstMatch
    }

    /// True on iPad, where the Library shows several cards per row.
    @MainActor
    static var isPad: Bool { UIDevice.current.userInterfaceIdiom == .pad }

    /// True when the CI workflow runs the tests (it sets `TEST_RUNNER_METIME_CI`).
    static var isCI: Bool { ProcessInfo.processInfo.environment["METIME_CI"] == "1" }

    /// Runs an accessibility audit, trying up to twice more if XCTest runs out of time. A slow CI
    /// simulator can time out, which isn't a finding (CI's iPad has timed out twice in a row); any
    /// other error, or a third timeout, fails. The closure should only run the audit: one of the
    /// matched errors is XCTest's generic timeout.
    @MainActor
    static func auditRetryingTimeouts(_ audit: () throws -> Void) throws {
        for _ in 0..<2 {
            do {
                try audit()
                return
            } catch let error as NSError where isAuditTimeout(error) {
                XCTContext.runActivity(named: "The accessibility audit timed out; running it again") { _ in }
            }
        }
        try audit()
    }

    /// XCTest reports an audit that ran out of time in two ways.
    private static func isAuditTimeout(_ error: NSError) -> Bool {
        (error.domain == "com.apple.xcode.xctest.accessibilityAudit" && error.code == -56) || // "Audit failed to complete in time"
            (error.domain == "com.apple.dt.XCTest.XCTFuture" && error.code == 1000) // "Timed out while running accessibility audit"
    }

    /// The card nearest the top of the Library on screen (its identifier), if any.
    @MainActor
    static func topCard(in app: XCUIApplication) -> String? {
        let feed = element("library_feed", in: app)
        let cards = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_'"))
            .allElementsBoundByIndex
            .filter { $0.exists && $0.frame.maxY > feed.frame.minY + 40 && $0.frame.minY < feed.frame.maxY }
        return cards.min { $0.frame.minY < $1.frame.minY }?.identifier
    }

    /// Swipes the Library up until `element` is on screen and tappable (or gives up after `limit`).
    @MainActor
    @discardableResult
    static func scrollLibrary(to element: XCUIElement, in app: XCUIApplication, limit: Int = 12) -> Bool {
        var swipes = 0
        while !(element.exists && element.isHittable) && swipes < limit {
            AppLauncher.element("library_feed", in: app).swipeUp(velocity: .slow)
            swipes += 1
        }
        return element.exists && element.isHittable
    }
}
