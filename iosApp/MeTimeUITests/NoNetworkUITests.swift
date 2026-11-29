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

    /// SC-005: the sample library's pictures are bundled, so walking it sends nothing.
    @MainActor
    func testTheSampleLibrarysPicturesSendNothing() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, recordNetwork: true)
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        for _ in 0..<4 { AppLauncher.element("library_feed", in: app).swipeUp() }
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        AppLauncher.open("Settings", in: app)
        XCTAssertEqual(privacyState(in: app).requests, "Network requests: 0")
    }

    /// The recorder sees the picture session, so the test above can fail.
    @MainActor
    func testTheRecorderSeesPictureRequests() throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let app = AppLauncher.launch(freshInstall: true, recordNetwork: true, pictureTestLibrary: server.base)
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "load")], timeout: 3)
        AppLauncher.open("Settings", in: app)
        XCTAssertNotEqual(privacyState(in: app).requests, "Network requests: 0")
    }

    @MainActor
    func testAFullWalkWithBothOffSendsNothing() {
        // Turn both off, then start again so the session begins with them off.
        var app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        for identifier in ["switch_crash_reports", "switch_usage_diagnostics"] {
            let toggle = app.switches[identifier]
            XCTAssertTrue(toggle.waitForExistence(timeout: 1) || AppLauncher.scrollTo(toggle, in: app))
            // Let the saved value arrive before changing it.
            expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: toggle)
            waitForExpectations(timeout: 5)
            XCTAssertTrue(AppLauncher.setSwitch(toggle, on: false, in: app), identifier)
        }
        app.terminate()

        app = AppLauncher.launch(recordNetwork: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        for area in AppLauncher.areas + ["Library", "Settings"] {
            AppLauncher.open(area, in: app)
        }
        let licenses = AppLauncher.element("row_licenses", in: app)
        XCTAssertTrue(AppLauncher.scrollTo(licenses, in: app))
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
