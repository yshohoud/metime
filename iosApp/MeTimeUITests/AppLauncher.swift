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
        damageLibrary: String? = nil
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
        app.launchArguments = arguments
        app.launch()
        return app
    }

    /// Taps a main area in the tab bar (iPhone) or the sidebar/top tab bar (iPad).
    @MainActor
    static func open(_ area: String, in app: XCUIApplication) {
        let tab = app.tabBars.buttons[area]
        if tab.exists {
            tab.tap()
        } else {
            app.buttons[area].firstMatch.tap()
        }
    }

    @MainActor
    static func element(_ identifier: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)[identifier].firstMatch
    }
}
