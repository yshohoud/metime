import XCTest

/// Feature 005 T049 (quickstart 9, 11, 12): private feeds with Basic and Digest sign-in. Asked for,
/// entered, the episode plays; a changed password shows "Sign-in failed" and updating it works.
/// The username and password only ever reach paths that asked for them.
final class ShowsSignInUITests: XCTestCase {
    private var server: FakeFeedServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        server = try FakeFeedServer()
    }

    override func tearDown() {
        // No request to a path that never challenged carried credentials.
        for request in server?.requests ?? [] where FakeFeedServer.protection(of: request.path) == nil {
            XCTAssertNil(request.headers["authorization"], request.path)
        }
        server?.stop()
        server = nil
    }

    @MainActor
    private func type(_ text: String, into identifier: String, in app: XCUIApplication) {
        let field = AppLauncher.element(identifier, in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 10), identifier)
        field.tap()
        field.typeText(text)
    }

    @MainActor
    private func startAdding(_ address: String, in app: XCUIApplication) {
        let button = AppLauncher.element("add_show", in: app)
        XCTAssertTrue(button.waitForExistence(timeout: 10))
        button.tap()
        type(address, into: "add_show_address", in: app)
    }

    @MainActor
    private func playFirstEpisode(in app: XCUIApplication) {
        let episode = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'episode_' AND label CONTAINS 'Episode 3'"))
            .firstMatch
        XCTAssertTrue(episode.waitForExistence(timeout: 15))
        episode.tap()
        let mini = AppLauncher.element("mini_player_play", in: app)
        XCTAssertTrue(mini.waitForExistence(timeout: 15), "the mini player appears")
        let playing = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == 'Pause'"), object: mini)
        XCTAssertEqual(XCTWaiter().wait(for: [playing], timeout: 15), .completed, "playing")
    }

    @MainActor
    func testAFeedThatAsksIsSignedInToAndPlays() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        startAdding("\(base)/private.xml", in: app)
        AppLauncher.element("add_show_confirm", in: app).tap()

        let message = AppLauncher.element("add_show_message", in: app)
        XCTAssertTrue(message.waitForExistence(timeout: 15))
        XCTAssertTrue(message.label.contains("needs a sign-in"), message.label)
        type(FakeFeedServer.username, into: "sign_in_username", in: app)
        type("right", into: "sign_in_password", in: app)
        AppLauncher.element("add_show_confirm", in: app).tap()

        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        playFirstEpisode(in: app)
        XCTAssertTrue(
            server?.requests.contains { $0.path == "/private-audio/3.wav" && $0.headers["authorization"] != nil } == true,
            "the private file was fetched signed in"
        )
    }

    @MainActor
    func testDigestCredentialsGivenUpFrontWork() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        startAdding("\(base)/digest.xml", in: app)
        AppLauncher.element("add_show_needs_sign_in", in: app).switches.firstMatch.tap()
        type(FakeFeedServer.username, into: "sign_in_username", in: app)
        type("right", into: "sign_in_password", in: app)
        AppLauncher.element("add_show_confirm", in: app).tap()

        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["Digest Mornings"].waitForExistence(timeout: 10))
        let digest = server?.requests.first { $0.path == "/digest.xml" && $0.headers["authorization"] != nil }
        XCTAssertTrue(digest?.headers["authorization"]?.hasPrefix("Digest ") == true)
        XCTAssertNil(server?.requests.first { $0.path == "/digest.xml" }?.headers["authorization"], "never before the challenge")
    }

    @MainActor
    func testAChangedPasswordIsShownAndCanBeUpdated() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        startAdding("\(server.base)/private.xml", in: app)
        AppLauncher.element("add_show_needs_sign_in", in: app).switches.firstMatch.tap()
        type(FakeFeedServer.username, into: "sign_in_username", in: app)
        type("right", into: "sign_in_password", in: app)
        AppLauncher.element("add_show_confirm", in: app).tap()
        let screen = AppLauncher.element("show_screen", in: app)
        XCTAssertTrue(screen.waitForExistence(timeout: 15))

        server.password = "changed"
        let before = server.requests.count
        // Pull to refresh: a long drag from the top of the list.
        let top = screen.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15))
        top.press(forDuration: 0.1, thenDragTo: screen.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)))
        let banner = AppLauncher.element("sign_in_banner", in: app)
        let later = server.requests.dropFirst(before).map { "\($0.path) \($0.headers["authorization"] != nil)" }
        XCTAssertTrue(banner.waitForExistence(timeout: 15), "Sign-in failed: \(later)")
        // The Library's card says so too (FR-022).
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'Sign-in failed'"))
            .firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10), "the card says the sign-in failed")
        card.press(forDuration: 1.2)
        let update = AppLauncher.element("menu_sign_in", in: app)
        XCTAssertTrue(update.waitForExistence(timeout: 5))
        XCTAssertEqual(update.label, "Update sign-in…")
        update.tap()
        type(FakeFeedServer.username, into: "sign_in_username", in: app)
        type("changed", into: "sign_in_password", in: app)
        AppLauncher.element("sign_in_confirm", in: app).tap()
        XCTAssertTrue(banner.waitForNonExistence(timeout: 15), "signed in again")
    }
}
