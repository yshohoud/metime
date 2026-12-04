import XCTest

/// Feature 004 T021 (FR-001, FR-005, FR-040, SC-001): a tap opens the item in the in-app browser;
/// Close returns to the Library; the context menu marks it finished and not finished. XCUITest can't
/// trigger a custom accessibility action, so VoiceOver's "Open" and menu actions are checked by
/// hand (quickstart step 7).
final class OpenWebLinkUITests: XCTestCase {
    @MainActor
    private func launched() -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false, extraArguments: ["-metime-open-test-items", "YES"])
        XCTAssertTrue(article(in: app).waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func article(in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'An article'"))
            .firstMatch
    }

    @MainActor
    func testATapOpensTheInAppBrowserWithinASecondAndCloseReturns() {
        let app = launched()
        article(in: app).tap()
        let close = app.buttons["Close"]
        // SC-001 is 1 s on a phone (measured on devices, T083); CI's shared simulator gets more room.
        let budget: TimeInterval = ProcessInfo.processInfo.environment["METIME_CI"] == "1" ? 3 : 1
        XCTAssertTrue(close.waitForExistence(timeout: budget), "the in-app browser is on screen within \(budget) s (SC-001)")
        close.tap()
        XCTAssertTrue(article(in: app).waitForExistence(timeout: 5), "back in the Library")
        XCTAssertTrue(article(in: app).isHittable)
    }

    @MainActor
    func testTheContextMenuMarksFinishedThenNotFinished() {
        let app = launched()
        article(in: app).press(forDuration: 1.2)
        let finish = app.buttons["menu_mark_finished"]
        XCTAssertTrue(finish.waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["menu_delete"].exists, "Delete is still offered")
        finish.tap()
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "saved")], timeout: 1)
        article(in: app).press(forDuration: 1.2)
        let notFinished = app.buttons["menu_mark_not_finished"]
        XCTAssertTrue(notFinished.waitForExistence(timeout: 5), "a finished item offers Mark as not finished")
        notFinished.tap()
    }
}
