import XCTest

/// T059: a sidebar on iPad in both orientations, a tab bar on iPhone (FR-015).
final class AdaptiveLayoutUITests: XCTestCase {
    override func tearDown() {
        XCUIDevice.shared.orientation = .portrait
    }

    /// The sidebar lists the areas as rows in a collection view; the tab bar is a tab bar.
    @MainActor
    private func sidebarIsShown(in app: XCUIApplication) -> Bool {
        app.collectionViews.buttons["Library"].waitForExistence(timeout: 5) ||
            app.collectionViews.cells.staticTexts["Library"].exists
    }

    @MainActor
    func testNavigationMatchesTheDevice() throws {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        if UIDevice.current.userInterfaceIdiom == .pad {
            for orientation in [UIDeviceOrientation.portrait, .landscapeLeft] {
                XCUIDevice.shared.orientation = orientation
                XCTAssertTrue(sidebarIsShown(in: app), "sidebar in \(orientation.rawValue)")
            }
        } else {
            XCTAssertTrue(app.tabBars.buttons["Library"].exists, "tab bar on iPhone")
            XCTAssertFalse(app.collectionViews.buttons["Library"].exists, "no sidebar on iPhone")
        }
    }
}
