import XCTest

/// Feature 005 T063 (quickstart 16, 18, 19): a show's update brings a new episode to the top,
/// marked new; an untouched episode the feed dropped goes, a used one stays as "No longer in the
/// feed"; a signed-in feed moved to another host asks to sign in again and sends it nothing.
final class ShowsUpdatesUITests: XCTestCase {
    private var server: FakeFeedServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        server = try FakeFeedServer()
    }

    override func tearDown() {
        server?.stop()
        server = nil
    }

    @MainActor
    private func add(_ address: String, signIn: Bool = false, in app: XCUIApplication) {
        let add = AppLauncher.element("add_show", in: app)
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        type(address, into: "add_show_address", in: app)
        if signIn {
            AppLauncher.element("add_show_needs_sign_in", in: app).switches.firstMatch.tap()
            type(FakeFeedServer.username, into: "sign_in_username", in: app)
            type("right", into: "sign_in_password", in: app)
        }
        AppLauncher.element("add_show_confirm", in: app).tap()
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
    }

    @MainActor
    private func type(_ text: String, into identifier: String, in app: XCUIApplication) {
        let field = AppLauncher.element(identifier, in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 10), identifier)
        field.tap()
        field.typeText(text)
    }

    @MainActor
    private func pullToRefresh(in app: XCUIApplication) {
        let screen = AppLauncher.element("show_screen", in: app)
        let top = screen.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.15))
        top.press(forDuration: 0.1, thenDragTo: screen.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7)))
    }

    @MainActor
    private func row(_ title: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'episode_' AND label CONTAINS %@", title))
            .firstMatch
    }

    @MainActor
    func testANewEpisodeComesToTheTopAndADroppedOneGoesUnlessUsed() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(server.base)/podcast.xml", in: app)

        // Episode 1 is used: marked finished.
        let first = row("Episode 1", in: app)
        XCTAssertTrue(first.waitForExistence(timeout: 10))
        first.press(forDuration: 1.2)
        let finish = app.buttons["Mark as finished"]
        XCTAssertTrue(finish.waitForExistence(timeout: 5))
        finish.tap()

        server.episodes = [3, 4]
        pullToRefresh(in: app)

        let newest = row("Episode 4", in: app)
        XCTAssertTrue(newest.waitForExistence(timeout: 15), "the new episode arrives")
        XCTAssertTrue(newest.label.hasPrefix("New"), newest.label)
        let rows = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'episode_'"))
        XCTAssertTrue(rows.element(boundBy: 0).label.contains("Episode 4"), "at the top")
        XCTAssertTrue(row("Episode 2", in: app).waitForNonExistence(timeout: 5), "untouched and dropped: gone")
        XCTAssertTrue(row("Episode 1", in: app).label.contains("No longer in the feed"), "used: kept")

        // The card's count follows.
        app.navigationBars.buttons.element(boundBy: 0).tap()
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'Fake Mornings'"))
            .firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        XCTAssertTrue(card.label.contains("2 new"), card.label)
    }

    @MainActor
    private func card(_ text: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(
                format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'Fake Mornings' AND label CONTAINS %@", text
            ))
            .firstMatch
    }

    /// Scenario 4.2: a show the Library shows, unchecked for 4 h, is checked; its card's count
    /// changes in place while the Library stays on screen.
    @MainActor
    func testTheCardsCountUpdatesInPlace() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(server.base)/podcast.xml", in: app)
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(card("1 new", in: app).waitForExistence(timeout: 10))

        // Five hours later, a new episode; the check is slow enough to watch the card change.
        server.episodes = [1, 2, 3, 4]
        // Slow enough that the stored count is still showing once a busy CI simulator has launched
        // the app and closed the iPad sidebar: at 4 s the new count was sometimes already in (CLEANUP.md).
        server.delay = 15
        let later = AppLauncher.launch(clockOffsetHours: 5, keepSidebar: false)
        let before = card("1 new", in: later)
        XCTAssertTrue(before.waitForExistence(timeout: 10), "the stored count first")
        let frame = before.frame
        let after = card("2 new", in: later)
        XCTAssertTrue(after.waitForExistence(timeout: 40), "then the new count, without leaving the Library")
        XCTAssertEqual(after.frame, frame, "the card didn't move")
    }

    /// Scenario 4.5, FR-031: a failed check says so and still says when the show last updated.
    @MainActor
    func testAFailedCheckSaysSoAndWhenItLastUpdated() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(server.base)/podcast.xml", in: app)
        server.stop()
        pullToRefresh(in: app)
        let status = AppLauncher.element("show_status", in: app)
        let failed = NSPredicate(format: "label CONTAINS 'Couldn' AND label CONTAINS 'Updated'")
        expectation(for: failed, evaluatedWith: status)
        waitForExpectations(timeout: 15)
    }

    @MainActor
    func testAPrivateFeedMovedToAnotherHostAsksToSignInAgain() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(server.base)/private.xml", signIn: true, in: app)

        server.privateMovedTo = "\(server.otherHostBase)/podcast.xml"
        let before = server.requests.count
        pullToRefresh(in: app)
        XCTAssertTrue(AppLauncher.element("sign_in_banner", in: app).waitForExistence(timeout: 15), "sign in again")
        let after = server.requests.dropFirst(before)
        XCTAssertTrue(
            after.contains { $0.path == "/private.xml" && $0.headers["authorization"] != nil },
            "the move answered a signed-in request"
        )
        let elsewhere = after.filter { ($0.headers["host"] ?? "").hasPrefix("localhost") }
        XCTAssertFalse(elsewhere.isEmpty, "the move was followed")
        XCTAssertTrue(elsewhere.allSatisfy { $0.headers["authorization"] == nil }, "no credentials to the other host")
    }
}
