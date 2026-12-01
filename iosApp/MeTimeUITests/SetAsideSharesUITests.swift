import XCTest

/// T076a (invariant 6): shares set aside because they couldn't be saved are reported once in the Library.
final class SetAsideSharesUITests: XCTestCase {
    @MainActor
    func testASetAsideShareIsReportedOnce() {
        var app = AppLauncher.launch(freshInstall: true, setAsideShare: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Library", in: app)
        let banner = AppLauncher.element("banner_set_aside_shares", in: app)
        XCTAssertTrue(banner.waitForExistence(timeout: 10))
        XCTAssertTrue(app.staticTexts["1 share couldn't be saved. Please share it again."].exists)
        banner.buttons["Dismiss"].tap()
        XCTAssertTrue(banner.waitForNonExistence(timeout: 5))
        app.terminate()

        app = AppLauncher.launch()
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Library", in: app)
        XCTAssertFalse(banner.waitForExistence(timeout: 3), "not reported again")
    }
}
