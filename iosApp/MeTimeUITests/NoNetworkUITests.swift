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

    /// Feature 004 T036 (FR-050, SC-006): browsing items with web and Instagram addresses loads no
    /// page, player or embed. They have no pictures, so the Library's only requests (card pictures,
    /// invariant 20) don't arise, and nothing is sent.
    @MainActor
    func testBrowsingItemsLoadsNoPagePlayerOrEmbed() {
        let app = AppLauncher.launch(freshInstall: true, recordNetwork: true, extraArguments: ["-metime-open-test-items", "YES"])
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        AppLauncher.element("library_feed", in: app).swipeUp()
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

    /// Feature 005 T041 (contracts/feed-fetch.md, research R13): with both settings off, a library
    /// with one show asks only the show's own host, only for its feed, with nothing that identifies
    /// the user.
    @MainActor
    func testAShowAsksOnlyItsOwnFeed() throws {
        let server = try FakeFeedServer()
        defer { server.stop() }
        turnBothOff()
        let app = AppLauncher.launch(keepSidebar: false)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        // The app reopens where it was left: Settings, after turning both off.
        AppLauncher.open("Library", in: app)
        let add = AppLauncher.element("add_show", in: app)
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        let field = AppLauncher.element("add_show_address", in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText("\(server.base)/podcast.xml")
        AppLauncher.element("add_show_confirm", in: app).tap()
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 3)

        let requests = server.requests
        XCTAssertFalse(requests.isEmpty)
        XCTAssertEqual(Set(requests.map(\.path)), ["/podcast.xml"], "only the feed is asked for")
        XCTAssertLessThanOrEqual(requests.count, 2, "the add, and at most one check on opening")
        for request in requests {
            for header in ["cookie", "referer", "authorization", "origin"] {
                XCTAssertNil(request.headers[header], header)
            }
        }
    }

    /// Turns both privacy settings off in a fresh install and closes the app.
    @MainActor
    private func turnBothOff() {
        let app = AppLauncher.launch(freshInstall: true)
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
    }

    /// Feature 003 T037 (SC-007, FR-020): with both off, a share's lookup asks only the share's own
    /// site, for its page and its picture.
    @MainActor
    func testAShareAsksOnlyItsOwnSite() throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        turnBothOff()
        var app = AppLauncher.launch(recordNetwork: true, shareLink: "\(server.base)/article/a")
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "lookup")], timeout: 8)
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.openDebugMenu(in: app))
        let diagnostics = AppLauncher.element("debug_diagnostics_state", in: app)
        XCTAssertTrue(diagnostics.waitForExistence(timeout: 5))
        XCTAssertEqual(diagnostics.label, "Diagnostics: not requested")
        // The app's own sessions asked the share's site and nothing else. Step 3, the system link
        // preview (LPMetadataProvider), runs outside them, so the server's log is checked too: it
        // may also ask the site for its icons, which the contract allows.
        let hosts = AppLauncher.element("debug_network_hosts", in: app)
        XCTAssertTrue(hosts.exists || AppLauncher.scrollTo(hosts, in: app))
        XCTAssertTrue(["Hosts: ", "Hosts: 127.0.0.1"].contains(hosts.label), hosts.label)
        XCTAssertTrue(server.requests.contains { $0.path == "/article/a" })
        XCTAssertTrue(server.requests.allSatisfy { $0.headers["cookie"] == nil && $0.headers["referer"] == nil })

        // The Library refreshes when details arrive in US3 (T074); a new launch shows them now.
        app.terminate()
        app = AppLauncher.launch()
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Library", in: app)
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label BEGINSWITH %@", "Why Slow Mornings Matter,"))
            .firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10), "the lookup found the title")
    }

    @MainActor
    func testAFullWalkWithBothOffSendsNothing() {
        turnBothOff()
        let app = AppLauncher.launch(recordNetwork: true)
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
