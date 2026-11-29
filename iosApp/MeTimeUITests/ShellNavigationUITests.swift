import XCTest

/// T037: first launch, one-tap navigation and last-area restore (User Story 1).
final class ShellNavigationUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testFirstLaunchShowsLibraryWithNoAlert() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        XCTAssertEqual(app.alerts.count, 0, "no prompt, sign-in or permission request on first launch")
    }

    @MainActor
    func testEveryAreaOpensInOneTapFromAnyOther() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        for from in AppLauncher.areas {
            for destination in AppLauncher.areas where destination != from {
                AppLauncher.open(from, in: app)
                XCTAssertTrue(AppLauncher.element("empty_\(from.lowercased())", in: app).waitForExistence(timeout: 3))
                AppLauncher.open(destination, in: app)
                let target = AppLauncher.element("empty_\(destination.lowercased())", in: app)
                XCTAssertTrue(target.waitForExistence(timeout: 3))
            }
        }
    }

    @MainActor
    func testRelaunchRestoresLastArea() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        AppLauncher.open("Playlists", in: app)
        XCTAssertTrue(AppLauncher.element("empty_playlists", in: app).waitForExistence(timeout: 3))
        XCUIDevice.shared.press(.home)
        app.terminate()

        let relaunched = AppLauncher.launch()
        XCTAssertTrue(AppLauncher.element("empty_playlists", in: relaunched).waitForExistence(timeout: 10))
    }

    @MainActor
    func testLeavingForMoreThanADayOpensLibrary() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        AppLauncher.open("Insights", in: app)
        XCTAssertTrue(AppLauncher.element("empty_insights", in: app).waitForExistence(timeout: 3))
        XCUIDevice.shared.press(.home)
        app.terminate()

        let later = AppLauncher.launch(clockOffsetHours: 25)
        XCTAssertTrue(AppLauncher.element("empty_library", in: later).waitForExistence(timeout: 10))
    }

    /// T124: after the 24-hour fallback, leaving again brings back the Library, not the old area.
    @MainActor
    func testTheLibraryShownAfterTheFallbackIsWhatComesBack() {
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
        AppLauncher.open("Insights", in: app)
        XCTAssertTrue(AppLauncher.element("empty_insights", in: app).waitForExistence(timeout: 3))
        XCUIDevice.shared.press(.home)
        app.terminate()

        let later = AppLauncher.launch(clockOffsetHours: 25)
        XCTAssertTrue(AppLauncher.element("empty_library", in: later).waitForExistence(timeout: 10))
        XCUIDevice.shared.press(.home)
        later.terminate()

        let again = AppLauncher.launch(clockOffsetHours: 25)
        XCTAssertTrue(AppLauncher.element("empty_library", in: again).waitForExistence(timeout: 10))
    }

    /// T126: every main area passes Apple's contrast audit in light and dark.
    @MainActor
    func testEveryAreaPassesTheContrastAudit() throws {
        // With the low-storage banner shown, so its button is audited too (T139).
        for appearance in [XCUIDevice.Appearance.light, .dark] {
            XCUIDevice.shared.appearance = appearance
            let app = AppLauncher.launch(freshInstall: true, simulateStartup: "low-storage")
            XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
            for area in AppLauncher.areas {
                AppLauncher.open(area, in: app)
                XCTAssertTrue(AppLauncher.element("empty_\(area.lowercased())", in: app).waitForExistence(timeout: 5))
                // Let the entrance motion finish: mid-fade text is (correctly) reported as low contrast.
                _ = XCTWaiter.wait(for: [XCTestExpectation(description: "entrance settles")], timeout: 1.5)
                try app.performAccessibilityAudit(for: .contrast) { issue in
                    // Rows scrolled under the glass tab or navigation bar are overlaid by design (iOS 26).
                    if AppLauncher.isUnderBars(issue.element, in: app) { return true }
                    let element = issue.element.map { "\($0.elementType.rawValue) '\($0.label)' id=\($0.identifier)" } ?? "?"
                    XCTFail("\(area) \(appearance == .dark ? "dark" : "light"): \(issue.compactDescription) — \(element)")
                    return true
                }
            }
            app.terminate()
        }
        XCUIDevice.shared.appearance = .light
    }
}
