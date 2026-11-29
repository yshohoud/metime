import XCTest

/// T093: export opens the share sheet; erase takes two steps and leaves a first-launch state (US4).
final class YourDataUITests: XCTestCase {
    @MainActor
    private func openSettings() -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(app.switches["switch_crash_reports"].waitForExistence(timeout: 5))
        return app
    }

    @MainActor
    func testExportOpensTheShareSheet() {
        let app = openSettings()
        let row = AppLauncher.element("row_export", in: app)
        if !row.isHittable { app.swipeUp() }
        row.tap()
        // The system share sheet: its activity list, or the sheet we host it in.
        let share = app.otherElements["ActivityListView"]
        let hosted = AppLauncher.element("sheet_share", in: app)
        let deadline = Date().addingTimeInterval(15)
        while !(share.exists || hosted.exists) && Date() < deadline {
            _ = share.waitForExistence(timeout: 0.5)
        }
        XCTAssertTrue(share.exists || hosted.exists, "share sheet shown")
    }

    @MainActor
    func testEraseTakesTwoStepsAndLeavesAFirstLaunchState() {
        let app = openSettings()
        // Turn on a setting, so we can see it reset.
        app.switches["switch_crash_reports"].coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
        app.buttons["button_disclosure_confirm"].tap()
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: app.switches["switch_crash_reports"])
        waitForExpectations(timeout: 5)

        let row = AppLauncher.element("row_erase", in: app)
        for _ in 0..<3 where !row.isHittable { app.swipeUp() }
        row.tap()
        let ownFolders = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'own folders'")).firstMatch
        XCTAssertTrue(ownFolders.waitForExistence(timeout: 5), "says the user's folders aren't touched")
        app.alerts.buttons["Continue"].firstMatch.tap()
        let erase = app.buttons["Erase"].firstMatch
        XCTAssertTrue(erase.waitForExistence(timeout: 5), "second confirmation")
        erase.tap()

        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 15), "first-launch state")
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(app.switches["switch_crash_reports"].waitForExistence(timeout: 5))
        expectation(for: NSPredicate(format: "value == '0'"), evaluatedWith: app.switches["switch_crash_reports"])
        waitForExpectations(timeout: 5)
    }
}
