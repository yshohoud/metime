import XCTest

/// The debug menu's library actions report what they did (debug builds only).
final class DebugMenuUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testLoadingTheSampleLibraryConfirmsTheCounts() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.element("empty_settings", in: app).waitForExistence(timeout: 5))
        let entry = app.buttons["debug_menu_entry"]
        XCTAssertTrue(entry.waitForExistence(timeout: 5))
        entry.tap()
        let load = app.buttons["Load sample library (10,000 items)"]
        XCTAssertTrue(load.waitForExistence(timeout: 5))
        var swipes = 0
        while !load.isHittable && swipes < 5 {
            app.swipeUp()
            swipes += 1
        }
        load.tap()

        let alert = app.alerts["Sample library loaded"]
        XCTAssertTrue(alert.waitForExistence(timeout: 30))
        let message = alert.staticTexts.containing(NSPredicate(format: "label CONTAINS '10,000 items'")).firstMatch
        XCTAssertTrue(message.exists)
        XCTAssertTrue(message.label.contains("2 playlists"))
        XCTAssertTrue(message.label.contains("10,000 notes"))
        alert.buttons["OK"].tap()
    }

    /// T130: a blocking simulation chosen in the debug menu lasts one launch, so it can't trap you.
    @MainActor
    func testBlockingSimulationsLastOneLaunch() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10), "library first")
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.element("empty_settings", in: app).waitForExistence(timeout: 5), "settings")
        let entry = app.buttons["debug_menu_entry"]
        XCTAssertTrue(entry.waitForExistence(timeout: 5), "debug entry")
        entry.tap()
        let repairing = app.buttons["repairing"]
        XCTAssertTrue(repairing.waitForExistence(timeout: 5), "repairing option")
        repairing.tap()
        XCTAssertTrue(app.staticTexts["Repairing your library…"].waitForExistence(timeout: 10), "repairing screen")
        app.terminate()

        let relaunched = AppLauncher.launch()
        // Back to normal: the shell opens where the user left it (Settings, under 24 hours ago).
        XCTAssertTrue(AppLauncher.element("empty_settings", in: relaunched).waitForExistence(timeout: 10), "normal after relaunch")
    }
}
