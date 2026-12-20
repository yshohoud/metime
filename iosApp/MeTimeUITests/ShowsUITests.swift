import XCTest

/// Feature 005 T038 (quickstart 1–2, 5–7): add a podcast by its address, see it as one card, open
/// it, play an episode in the mini player, pause it; pages and wrong addresses say what happened.
final class ShowsUITests: XCTestCase {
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
    private func add(_ address: String, in app: XCUIApplication) {
        let button = AppLauncher.element("add_show", in: app)
        XCTAssertTrue(button.waitForExistence(timeout: 10), "Add item")
        button.tap()
        let field = AppLauncher.element("add_show_address", in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 5))
        field.tap()
        field.typeText(address)
        AppLauncher.element("add_show_confirm", in: app).tap()
    }

    @MainActor
    private func episode(_ title: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'episode_' AND label CONTAINS %@", title))
            .firstMatch
    }

    @MainActor
    func testAddAPodcastAndPlayAnEpisode() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(base)/podcast.xml", in: app)

        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15), "the show opens")
        let three = episode("Episode 3", in: app)
        XCTAssertTrue(three.waitForExistence(timeout: 10))
        XCTAssertTrue(three.label.hasPrefix("New"), "only the newest is new: \(three.label)")
        XCTAssertFalse(episode("Episode 2", in: app).label.hasPrefix("New"))

        three.tap()
        let mini = AppLauncher.element("mini_player_play", in: app)
        XCTAssertTrue(mini.waitForExistence(timeout: 15), "the mini player appears")
        XCTAssertTrue(mini.waitForLabel("Pause", timeout: 15), "playing")
        XCTAssertTrue(server?.requests.contains { $0.path == "/audio/3.wav" } == true)
        sleep(3)
        mini.tap()
        XCTAssertTrue(mini.waitForLabel("Play", timeout: 5), "paused")

        // Back in the Library: one card for the whole show.
        app.navigationBars.buttons.firstMatch.tap()
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label BEGINSWITH 'Podcast, Fake Mornings'"))
            .firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10))
        XCTAssertTrue(card.label.contains("3 episodes"), card.label)
    }

    /// FR-042 (US1 review): the full player's Stop ends playing; the mini player goes.
    @MainActor
    func testStoppingFromTheFullPlayer() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(base)/podcast.xml", in: app)
        let two = episode("Episode 2", in: app)
        XCTAssertTrue(two.waitForExistence(timeout: 15))
        two.tap()
        let open = AppLauncher.element("mini_player_open", in: app)
        XCTAssertTrue(open.waitForExistence(timeout: 15))
        open.tap()
        let stop = AppLauncher.element("player_stop", in: app)
        XCTAssertTrue(stop.waitForExistence(timeout: 5))
        stop.tap()
        XCTAssertTrue(open.waitForNonExistence(timeout: 5), "the mini player goes")
    }

    @MainActor
    func testAPageAnnouncingOneFeedIsFollowed() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(base)/blog/", in: app)
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        XCTAssertTrue(app.staticTexts["Fake Mornings"].waitForExistence(timeout: 10))
    }

    /// "Add item" takes any link (FR-012): one that isn't a show is saved to the Library.
    @MainActor
    func testALinkThatIsntAShowIsSavedToTheLibrary() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(base)/plain/", in: app)
        let notice = AppLauncher.element("saved_notice", in: app)
        XCTAssertTrue(notice.waitForExistence(timeout: 15))
        XCTAssertEqual(notice.label, "Saved to Me Time")
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_'")).firstMatch
        XCTAssertTrue(card.waitForExistence(timeout: 10), "its card is in the Library")
    }

    @MainActor
    func testAPageWithTwoFeedsCanBeSavedInstead() throws {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        add("\(base)/two/", in: app)
        let save = AppLauncher.element("add_save_link", in: app)
        XCTAssertTrue(save.waitForExistence(timeout: 15))
        XCTAssertTrue(save.isHittable || AppLauncher.scrollTo(save, in: app))
        save.tap()
        XCTAssertTrue(AppLauncher.element("saved_notice", in: app).waitForExistence(timeout: 15))
    }
}

private extension XCUIElement {
    func waitForLabel(_ label: String, timeout: TimeInterval) -> Bool {
        let expectation = XCTNSPredicateExpectation(predicate: NSPredicate(format: "label == %@", label), object: self)
        return XCTWaiter().wait(for: [expectation], timeout: timeout) == .completed
    }
}
