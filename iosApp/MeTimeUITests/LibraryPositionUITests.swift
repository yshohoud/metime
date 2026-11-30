import XCTest

/// T031: the Library keeps its place when switching areas and when items are added, and read
/// errors are shown with Try again (FR-004, FR-012, research.md R10, R11).
final class LibraryPositionUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func scrollDown(_ app: XCUIApplication, swipes: Int) {
        for _ in 0..<swipes { AppLauncher.element("library_feed", in: app).swipeUp(velocity: .slow) }
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 1)
    }

    @MainActor
    func testSwitchingAreasAndBackKeepsThePlace() throws {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        scrollDown(app, swipes: 6)
        let before = try XCTUnwrap(AppLauncher.topCard(in: app))
        AppLauncher.open("Playlists", in: app)
        AppLauncher.open("Library", in: app)
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 5))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "reload")], timeout: 2)
        XCTAssertEqual(AppLauncher.topCard(in: app), before)
    }

    /// An item added elsewhere appears at the top of the list without moving the place.
    @MainActor
    func testAnAddedItemDoesNotMoveThePlace() throws {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        scrollDown(app, swipes: 4)
        let before = try XCTUnwrap(AppLauncher.topCard(in: app))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.openDebugMenu(in: app))
        let add = app.buttons["Add sample item"]
        XCTAssertTrue(add.waitForExistence(timeout: 2) && add.isHittable || AppLauncher.scrollTo(add, in: app))
        add.tap()
        AppLauncher.open("Library", in: app)
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "reload")], timeout: 2)
        // Still at the top of the screen. On iPad the new item reflows the rows, so the card
        // that was first may now share the top row with others rather than lead it.
        let kept = AppLauncher.element(before, in: app)
        let feed = AppLauncher.element("library_feed", in: app)
        XCTAssertTrue(kept.exists && kept.frame.minY < feed.frame.minY + feed.frame.height / 3, "\(before) at \(kept.frame)")
        let added = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH 'Debug sample:'"))
            .firstMatch
        for _ in 0..<8 where !added.exists { AppLauncher.element("library_feed", in: app).swipeDown() }
        XCTAssertTrue(added.waitForExistence(timeout: 5), "the new item is at the top")
    }

    @MainActor
    func testAFailedFirstPageShowsAnErrorScreenAndTryAgainRecovers() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false, simulateFeedError: "first")
        XCTAssertTrue(AppLauncher.element("screen_feed_error", in: app).waitForExistence(timeout: 10))
        AppLauncher.button("button_feed_retry", in: app).tap()
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        XCTAssertFalse(AppLauncher.element("screen_feed_error", in: app).exists)
    }

    @MainActor
    func testAFailedLaterPageKeepsTheItemsAndShowsABanner() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false, simulateFeedError: "later")
        XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
        let banner = AppLauncher.element("banner_feed_error", in: app)
        for _ in 0..<30 where !banner.exists { AppLauncher.element("library_feed", in: app).swipeUp() }
        XCTAssertTrue(banner.waitForExistence(timeout: 5))
        XCTAssertNotNil(AppLauncher.topCard(in: app), "the items stay")
        AppLauncher.button("button_feed_retry", in: app).tap()
        XCTAssertTrue(banner.waitForNonExistence(timeout: 5))
    }
}
