import XCTest

/// T076: with default settings, walking every screen sends nothing off the device (SC-008).
final class NoNetworkUITests: XCTestCase {
    @MainActor
    func testAFullWalkSendsNothing() {
        let app = AppLauncher.launch(freshInstall: true, recordNetwork: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        for area in AppLauncher.areas + ["Library", "Settings"] {
            AppLauncher.open(area, in: app)
        }
        AppLauncher.element("row_licenses", in: app).tap()
        XCTAssertTrue(AppLauncher.element("screen_licenses", in: app).waitForExistence(timeout: 5))
        app.navigationBars.buttons.firstMatch.tap()
        // Give anything asynchronous time to try.
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 3)

        XCTAssertTrue(AppLauncher.openDebugMenu(in: app))
        XCTAssertTrue(app.staticTexts["debug_network_requests"].waitForExistence(timeout: 5))
        XCTAssertEqual(app.staticTexts["debug_network_requests"].label, "Network requests: 0")
        XCTAssertEqual(app.staticTexts["debug_diagnostics_state"].label, "Diagnostics: not requested")
    }
}
