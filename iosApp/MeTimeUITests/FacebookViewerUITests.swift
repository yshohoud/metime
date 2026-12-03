import XCTest

/// Feature 004 T070 (FR-030–FR-033, FR-040, research R5): the Facebook post viewer with a fake plugin
/// page. No notice; MeTime's browser is offered when the post doesn't load and opens over the viewer;
/// Mark as finished works. Cookies (a non-persistent store) aren't visible to UI tests.
final class FacebookViewerUITests: XCTestCase {
    @MainActor
    private func openedPost(_ mode: String = "post") -> XCUIApplication {
        let app = AppLauncher.launch(
            freshInstall: true, keepSidebar: false,
            extraArguments: ["-metime-open-test-items", "YES", "-metime-fake-player", mode]
        )
        let post = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'A Facebook post'"))
            .firstMatch
        XCTAssertTrue(post.waitForExistence(timeout: 10))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: post, in: app))
        post.tap()
        XCTAssertTrue(AppLauncher.element("viewer_player", in: app).waitForExistence(timeout: 5))
        return app
    }

    @MainActor
    func testAPostShowsWithNoNoticeAndNoBrowserButton() {
        let app = openedPost()
        XCTAssertTrue(AppLauncher.element("viewer_mark_finished", in: app).waitForExistence(timeout: 5))
        XCTAssertFalse(AppLauncher.element("viewer_notice", in: app).exists, "no notice for Facebook")
        XCTAssertFalse(
            AppLauncher.element("viewer_open_in_app_browser", in: app).exists,
            "only with the can't-show message (tester's decision, 2026-12-02)"
        )
    }

    @MainActor
    func testAPostThatDoesntLoadOffersMeTimesBrowser() {
        let app = openedPost("post-unavailable")
        XCTAssertTrue(AppLauncher.element("viewer_cant_show", in: app).waitForExistence(timeout: 5))
        AppLauncher.button("viewer_open_in_app_browser", in: app).tap()
        let close = app.buttons["Close"].firstMatch
        XCTAssertTrue(close.waitForExistence(timeout: 5), "MeTime's browser over the viewer")
    }

    @MainActor
    func testMarkAsFinishedInThePostViewer() {
        let app = openedPost()
        AppLauncher.button("viewer_mark_finished", in: app).tap()
        XCTAssertTrue(AppLauncher.element("viewer_finished", in: app).waitForExistence(timeout: 5))
        AppLauncher.button("viewer_close", in: app).tap()
    }
}
