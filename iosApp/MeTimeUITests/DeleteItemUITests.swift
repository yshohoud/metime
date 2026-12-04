import XCTest

/// T096 (FR-028–FR-031, SC-010): delete from the Library with the context menu; the Undo capsule
/// brings the item back; the screen passes the accessibility audit. XCUITest can't trigger a custom
/// accessibility action, so VoiceOver's Delete action is checked by hand (tasks.md T096).
final class DeleteItemUITests: XCTestCase {
    @MainActor
    private func card(_ number: Int, in app: XCUIApplication) -> XCUIElement {
        AppLauncher.element("feed_item_\(LibraryUITests.sampleId(number))", in: app)
    }

    @MainActor
    private func launched(undoSeconds: Int? = nil) -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false, undoSeconds: undoSeconds)
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    func testTheContextMenuDeletesAndUndoBringsItBack() throws {
        // The audit takes longer than the capsule's 6 s on CI, so keep it up for this test.
        let app = launched(undoSeconds: 60)
        let newest = card(0, in: app)
        newest.press(forDuration: 1.2)
        let delete = app.buttons["menu_delete"].exists ? app.buttons["menu_delete"] : app.buttons["Delete"]
        XCTAssertTrue(delete.waitForExistence(timeout: 5))
        delete.tap()
        XCTAssertTrue(newest.waitForNonExistence(timeout: 5), "gone at once")

        let capsule = AppLauncher.element("undo_capsule", in: app)
        XCTAssertTrue(capsule.waitForExistence(timeout: 5))
        try app.performAccessibilityAudit { issue in
            // Cards scrolled under the glass bars are overlaid by design (iOS 26).
            AppLauncher.isUnderBars(issue.element, in: app)
        }
        AppLauncher.element("undo_delete", in: app).tap()
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 5), "back")
        XCTAssertTrue(capsule.waitForNonExistence(timeout: 5))
    }

    @MainActor
    func testTheCapsuleGoesByItselfAndTheItemStaysDeleted() {
        let app = launched()
        let newest = card(0, in: app)
        newest.press(forDuration: 1.2)
        app.buttons["Delete"].firstMatch.tap()
        let capsule = AppLauncher.element("undo_capsule", in: app)
        XCTAssertTrue(capsule.waitForExistence(timeout: 5))
        XCTAssertTrue(capsule.waitForNonExistence(timeout: 10), "gone after about 6 s")
        app.terminate()
        let relaunched = AppLauncher.launch(keepSidebar: false)
        XCTAssertTrue(card(1, in: relaunched).waitForExistence(timeout: 10))
        XCTAssertFalse(card(0, in: relaunched).exists, "still deleted after restarting")
    }
}
