import XCTest

/// T076, SC-008 (Constitution III v2.0): with both privacy settings off, walking every screen sends
/// nothing off the device; with the defaults, only diagnostics are requested.
final class NoNetworkUITests: XCTestCase {
    @MainActor
    private func privacyState(in app: XCUIApplication) -> (requests: String, diagnostics: String) {
        XCTAssertTrue(AppLauncher.openDebugMenu(in: app))
        XCTAssertTrue(app.staticTexts["debug_network_requests"].waitForExistence(timeout: 5))
        return (app.staticTexts["debug_network_requests"].label, app.staticTexts["debug_diagnostics_state"].label)
    }

    @MainActor
    func testTheDefaultsRequestOnlyDiagnostics() {
        let app = AppLauncher.launch(freshInstall: true, recordNetwork: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        XCTAssertEqual(privacyState(in: app).diagnostics, "Diagnostics: requested")
    }

    @MainActor
    func testAFullWalkWithBothOffSendsNothing() {
        // Turn both off, then start again so the session begins with them off.
        var app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        // Scroll the whole Privacy section (it's last) clear of the tab bar.
        let lastToggle = app.switches["switch_usage_diagnostics"]
        for _ in 0..<8 { app.swipeUp() }
        XCTAssertTrue(lastToggle.waitForExistence(timeout: 5))
        for identifier in ["switch_crash_reports", "switch_usage_diagnostics"] {
            let toggle = app.switches[identifier]
            expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: toggle)
            waitForExpectations(timeout: 5)
            // A tap while the list is still coasting from a swipe is ignored.
            _ = XCTWaiter.wait(for: [XCTestExpectation(description: "scroll settles")], timeout: 1)
            toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
            expectation(for: NSPredicate(format: "value == '0'"), evaluatedWith: toggle)
            waitForExpectations(timeout: 5)
        }
        app.terminate()

        app = AppLauncher.launch(recordNetwork: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        for area in AppLauncher.areas + ["Library", "Settings"] {
            AppLauncher.open(area, in: app)
        }
        let licenses = AppLauncher.element("row_licenses", in: app)
        for _ in 0..<4 where !(licenses.exists && licenses.isHittable) { app.swipeUp() }
        licenses.tap()
        XCTAssertTrue(AppLauncher.element("screen_licenses", in: app).waitForExistence(timeout: 5))
        app.navigationBars.buttons.firstMatch.tap()
        // Give anything asynchronous time to try.
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 3)

        let state = privacyState(in: app)
        XCTAssertEqual(state.requests, "Network requests: 0")
        XCTAssertEqual(state.diagnostics, "Diagnostics: not requested")
    }
}
