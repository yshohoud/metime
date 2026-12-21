import XCTest

/// Library filters (feature 002, FR-020). In the sample, items 0, 7, 14… are finished; item 1 isn't.
final class LibraryFilterUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func card(_ number: Int, in app: XCUIApplication) -> XCUIElement {
        AppLauncher.element("feed_item_\(LibraryUITests.sampleId(number))", in: app)
    }

    @MainActor
    private func launch() -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func choose(_ option: String, from menu: String, in app: XCUIApplication) {
        AppLauncher.button(menu, in: app).tap()
        let choice = app.buttons[option].firstMatch
        XCTAssertTrue(choice.waitForExistence(timeout: 5))
        choice.tap()
        // The menu stays open for more choices; a tap outside it closes it.
        XCTAssertTrue(choice.exists)
        app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.8)).tap()
        XCTAssertTrue(choice.waitForNonExistence(timeout: 5))
    }

    @MainActor
    func testAFilterListsOnlyWhatMatchesAndClearBringsTheRestBack() {
        let app = launch()
        choose("Finished", from: "filter_status", in: app)
        XCTAssertEqual(AppLauncher.button("filter_status", in: app).label, "Status, Finished")
        XCTAssertTrue(card(1, in: app).waitForNonExistence(timeout: 5))
        XCTAssertTrue(card(0, in: app).exists)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: card(7, in: app), in: app))

        AppLauncher.button("filter_clear", in: app).tap()
        // Back at the top, with everything.
        XCTAssertTrue(card(1, in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(card(0, in: app).isHittable)
    }

    @MainActor
    func testChoosingAFilterStartsFromTheTop() {
        let app = launch()
        for _ in 0..<4 { AppLauncher.element("library_feed", in: app).swipeUp() }
        choose("Video", from: "filter_type", in: app)
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(card(0, in: app).isHittable)
    }

    /// Item 26 is the newest that takes an hour. Item 3, a web link, is newer but its length isn't
    /// known; no article takes an hour, so it's the first one listed once only articles are.
    @MainActor
    func testUnknownLengthsComeAfterTheKnownOnesAndSaySo() {
        let app = launch()
        choose("60 min or more", from: "filter_length", in: app)
        XCTAssertTrue(card(26, in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(card(26, in: app).isHittable)
        XCTAssertFalse(card(3, in: app).exists)

        choose("Article", from: "filter_type", in: app)
        XCTAssertTrue(card(3, in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(card(3, in: app).label.contains("Length unknown"))

        AppLauncher.button("filter_clear", in: app).tap()
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(AppLauncher.scrollLibrary(to: card(3, in: app), in: app))
        XCTAssertFalse(card(3, in: app).label.contains("Length unknown"))
    }

    /// A few unfinished items: the sample is so large that every choice finds something.
    @MainActor
    func testFiltersThatMatchNothingSaySoAndCanBeCleared() {
        let app = AppLauncher.launch(
            freshInstall: true, keepSidebar: false, extraArguments: ["-metime-open-test-items", "YES"]
        )
        let cards = app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_'"))
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 10))
        choose("Finished", from: "filter_status", in: app)
        XCTAssertTrue(AppLauncher.element("library_no_matches", in: app).waitForExistence(timeout: 5))
        AppLauncher.button("button_clear_filters", in: app).tap()
        XCTAssertTrue(cards.firstMatch.waitForExistence(timeout: 5))
    }
}
