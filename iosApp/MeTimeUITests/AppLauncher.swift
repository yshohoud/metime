import XCTest

/// Launches MeTime in a known state using debug-only launch arguments (MeTime/Debug/DebugOverrides.swift).
enum AppLauncher {
    static let areas = ["Library", "Playlists", "Insights", "Settings"]

    @MainActor
    static func launch(
        freshInstall: Bool = false,
        clockOffsetHours: Int = 0,
        simulateStartup: String? = nil,
        loadSample: Bool = false,
        damageLibrary: String? = nil,
        recordNetwork: Bool = false
    ) -> XCUIApplication {
        let app = XCUIApplication()
        // Pin language and locale so text and number formatting match the assertions.
        var arguments: [String] = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        if freshInstall { arguments += ["-metime-reset", "YES"] }
        // Only pass overrides a test needs: launch arguments shadow the debug menu's own settings.
        if clockOffsetHours != 0 { arguments += ["-metime-clock-offset-hours", String(clockOffsetHours)] }
        if let simulateStartup { arguments += ["-metime-simulate-startup", simulateStartup] }
        if loadSample { arguments += ["-metime-load-sample", "YES"] }
        if let damageLibrary { arguments += ["-metime-damage-library", damageLibrary] }
        if recordNetwork { arguments += ["-metime-record-network", "YES"] }
        app.launchArguments = arguments
        app.launch()
        return app
    }

    /// Taps a main area in the tab bar (iPhone) or the sidebar (iPad).
    @MainActor
    static func open(_ area: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[area]
        let sidebarRow = app.collectionViews.cells.containing(.staticText, identifier: area).firstMatch
        if tab.exists {
            tab.tap()
        } else if sidebarRow.exists {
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

    /// True when [element] sits under the floating tab bar, the navigation bar or the low-storage
    /// banner, where content is
    /// overlaid by the bars' glass by design and a contrast measurement says nothing about the app's
    /// colours. Includes each bar's soft blurred edge, about 44 points tall in iOS 26.
    @MainActor
    static func isUnderBars(_ element: XCUIElement?, in app: XCUIApplication) -> Bool {
        guard let element else { return false }
        let tabBar = app.tabBars.firstMatch
        if tabBar.exists, element.frame.intersects(tabBar.frame.insetBy(dx: 0, dy: -44)) { return true }
        // The low-storage banner sits above scrolling content like a bar.
        let banner = AppLauncher.element("banner_low_storage", in: app)
        if banner.exists, element.frame.intersects(banner.frame.insetBy(dx: 0, dy: -8)) { return true }
        let navigationBar = app.navigationBars.firstMatch
        if navigationBar.exists {
            var edge = navigationBar.frame
            edge.size.height += 44
            if element.frame.intersects(edge) { return true }
        }
        return false
    }

    /// Waits until the main navigation (tab bar on iPhone, sidebar on iPad) is on screen.
    @MainActor
    static func waitForShell(in app: XCUIApplication, timeout: TimeInterval = 10) -> Bool {
        let tab = app.tabBars.buttons["Settings"]
        let row = app.collectionViews.cells.containing(.staticText, identifier: "Settings").firstMatch
        let deadline = Date().addingTimeInterval(timeout)
        while Date() < deadline {
            if tab.exists || row.exists { return true }
            _ = tab.waitForExistence(timeout: 0.5)
        }
        return false
    }

    @MainActor
    static func element(_ identifier: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[identifier].firstMatch
    }
}
