import XCTest

/// Feature 005 T070 (quickstart 20–22): a feed address and an Apple Podcasts show link shared to
/// MeTime each become a show; one shared while its site can't be reached fills in once it can; a
/// saved page that announces a feed offers "Follow as a blog". Shares go through the debug share
/// hook (`-metime-share-link`), the same capture the extension runs, since Safari can't open an
/// Apple Podcasts link in a test.
final class ShowsShareUITests: XCTestCase {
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
    private func card(_ text: String, in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS %@", text))
            .firstMatch
    }

    @MainActor
    private func opensWithEpisodes(_ card: XCUIElement, in app: XCUIApplication) {
        card.tap()
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        let episode = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'episode_' AND label CONTAINS 'Episode 3'"))
            .firstMatch
        XCTAssertTrue(episode.waitForExistence(timeout: 15), "its episodes")
    }

    @MainActor
    func testASharedFeedAddressBecomesAShow() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false, shareLink: "\(server.base)/feed.xml")
        let show = card("Fake Mornings", in: app)
        XCTAssertTrue(show.waitForExistence(timeout: 20), "saved as a show and filled by its first check")
        opensWithEpisodes(show, in: app)
    }

    @MainActor
    func testAnApplePodcastsShowLinkBecomesAShow() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(
            freshInstall: true,
            keepSidebar: false,
            shareLink: "https://podcasts.apple.com/us/podcast/fake-mornings/id4242",
            extraArguments: ["-metime-apple-lookup", server.base]
        )
        let show = card("Fake Mornings", in: app)
        XCTAssertTrue(show.waitForExistence(timeout: 20), "Apple's lookup, then the feed")
        // The show's number and nothing else: no country, account or device, no referrer.
        let lookup = try XCTUnwrap(server.requests.first { $0.path.hasPrefix("/lookup") }, "\(server.requests.map(\.path))")
        XCTAssertEqual(lookup.path, "/lookup?id=4242&entity=podcast")
        XCTAssertNil(lookup.headers["referer"])
        XCTAssertNil(lookup.headers["cookie"])
        XCTAssertTrue(lookup.headers["user-agent"]?.hasPrefix("MeTime/") == true, lookup.headers["user-agent"] ?? "")
        opensWithEpisodes(show, in: app)
    }

    @MainActor
    func testAShowSharedWhileItsSiteIsDownFillsInLater() throws {
        let server = try XCTUnwrap(server)
        server.unavailable = true
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false, shareLink: "\(server.base)/feed.xml")
        let found = card("feed.xml", in: app)
        XCTAssertTrue(found.waitForExistence(timeout: 20), "saved at once with its address")
        let identifier = found.identifier
        // Its first check really met the site down (US5 review) before the site comes back.
        let tried = NSPredicate { _, _ in server.requests.contains { $0.path == "/feed.xml" } }
        wait(for: [XCTNSPredicateExpectation(predicate: tried, object: nil)], timeout: 20)
        let saved = AppLauncher.element(identifier, in: app)
        XCTAssertTrue(saved.label.contains("feed.xml"), "still only its address: \(saved.label)")
        XCTAssertFalse(saved.label.contains("Fake Mornings"))
        server.unavailable = false
        opensWithEpisodes(saved, in: app)
        XCTAssertTrue(app.staticTexts["Fake Mornings"].waitForExistence(timeout: 10), "filled in")
    }

    @MainActor
    func testAPageThatAnnouncesAFeedCanBeFollowed() throws {
        let server = try XCTUnwrap(server)
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false, shareLink: "\(server.base)/blog/")
        let page = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_'"))
            .firstMatch
        XCTAssertTrue(page.waitForExistence(timeout: 20))
        // Its lookup finds the announced feed; the menu offers it once it has.
        let pageId = page.identifier
        let follow = app.buttons["menu_follow"]
        let deadline = Date.now.addingTimeInterval(20)
        repeat {
            page.press(forDuration: 1.2)
            if follow.waitForExistence(timeout: 3) { break }
            app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.05)).tap() // Close the menu.
        } while Date.now < deadline
        XCTAssertTrue(follow.exists, "Follow blog or podcast")
        XCTAssertEqual(follow.label, "Follow blog or podcast")
        follow.tap()
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 20), "the show opens")
        XCTAssertTrue(app.staticTexts["Fake Mornings"].waitForExistence(timeout: 10))
        // The page stays the web link it was saved as; the show is a new item beside it (scenario 5.3).
        app.navigationBars.buttons.element(boundBy: 0).tap()
        XCTAssertTrue(AppLauncher.element(pageId, in: app).waitForExistence(timeout: 10))
        XCTAssertTrue(card("Fake Mornings", in: app).waitForExistence(timeout: 10))
    }
}
