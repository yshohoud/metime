import XCTest

/// T093: export opens the share sheet; erase takes two steps and leaves a first-launch state (US4).
final class YourDataUITests: XCTestCase {
    @MainActor
    private func openSettings() -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.element("row_storage", in: app).waitForExistence(timeout: 5))
        return app
    }

    @MainActor
    func testExportOpensTheShareSheet() {
        let app = openSettings()
        let row = AppLauncher.element("row_export", in: app)
        XCTAssertTrue(AppLauncher.scrollTo(row, in: app))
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
        // Turn a setting off, so we can see the defaults come back.
        let usage = app.switches["switch_usage_diagnostics"]
        for _ in 0..<6 where !(usage.exists && usage.isHittable) { app.swipeUp() }
        // A tap that lands while the list is still settling after the swipe can be lost: try again.
        let off = NSPredicate(format: "value == '0'")
        for _ in 0..<3 where usage.value as? String != "0" {
            usage.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            _ = XCTWaiter.wait(for: [XCTNSPredicateExpectation(predicate: off, object: usage)], timeout: 3)
        }
        XCTAssertEqual(usage.value as? String, "0", "usage diagnostics turned off")

        let row = AppLauncher.element("row_erase", in: app)
        XCTAssertTrue(AppLauncher.scrollTo(row, in: app))
        // A tap that lands while the list is still settling can be lost: try again.
        let ownFolders = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'own folders'")).firstMatch
        for _ in 0..<2 where !ownFolders.exists {
            row.tap()
            _ = ownFolders.waitForExistence(timeout: 3)
        }
        XCTAssertTrue(ownFolders.waitForExistence(timeout: 5), "says the user's folders aren't touched")
        app.alerts.buttons["Continue"].firstMatch.tap()
        let erase = app.buttons["Erase"].firstMatch
        XCTAssertTrue(erase.waitForExistence(timeout: 5), "second confirmation")
        erase.tap()

        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 15), "first-launch state")
        AppLauncher.open("Settings", in: app)
        let usageAgain = app.switches["switch_usage_diagnostics"]
        for _ in 0..<6 where !(usageAgain.exists && usageAgain.isHittable) { app.swipeUp() }
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: usageAgain)
        waitForExpectations(timeout: 5)
    }
}
