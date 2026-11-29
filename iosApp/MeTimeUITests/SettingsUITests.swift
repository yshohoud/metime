import XCTest

/// T074: Settings sections, opt-in privacy with a disclosure, persistence, storage and About (US3).
final class SettingsUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    private func openSettings(freshInstall: Bool = true) -> XCUIApplication {
        let app = AppLauncher.launch(freshInstall: freshInstall)
        // A relaunch restores the last area (Settings), so wait for the navigation, not the Library.
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(app.switches["switch_crash_reports"].waitForExistence(timeout: 5))
        return app
    }

    @MainActor
    private func isOn(_ toggle: XCUIElement) -> Bool { (toggle.value as? String) == "1" }

    /// SwiftUI toggles in a Form respond to taps on the switch itself, at the trailing edge.
    @MainActor
    private func tapSwitch(_ toggle: XCUIElement) {
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
    }

    @MainActor
    func testPrivacyOptionsAreOffOnAFreshInstall() {
        let app = openSettings()
        XCTAssertFalse(isOn(app.switches["switch_crash_reports"]))
        XCTAssertFalse(isOn(app.switches["switch_usage_diagnostics"]))
    }

    @MainActor
    func testCancellingTheDisclosureLeavesTheSettingOff() {
        let app = openSettings()
        tapSwitch(app.switches["switch_crash_reports"])
        XCTAssertTrue(app.buttons["button_disclosure_cancel"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Sentry'")).firstMatch.exists)
        app.buttons["button_disclosure_cancel"].tap()
        XCTAssertFalse(isOn(app.switches["switch_crash_reports"]))
    }

    @MainActor
    func testConfirmingTurnsItOnAndItSurvivesARelaunch() {
        var app = openSettings()
        tapSwitch(app.switches["switch_usage_diagnostics"])
        XCTAssertTrue(app.buttons["button_disclosure_confirm"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Sentry'")).firstMatch.exists)
        app.buttons["button_disclosure_confirm"].tap()
        let toggle = app.switches["switch_usage_diagnostics"]
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: toggle)
        waitForExpectations(timeout: 5)

        app.terminate()
        app = openSettings(freshInstall: false)
        // The saved value arrives from the core just after the screen appears.
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: app.switches["switch_usage_diagnostics"])
        waitForExpectations(timeout: 5)
        XCTAssertFalse(isOn(app.switches["switch_crash_reports"]))
    }

    @MainActor
    func testTurningOffIsImmediate() {
        let app = openSettings()
        let toggle = app.switches["switch_crash_reports"]
        tapSwitch(toggle)
        app.buttons["button_disclosure_confirm"].tap()
        expectation(for: NSPredicate(format: "value == '1'"), evaluatedWith: toggle)
        waitForExpectations(timeout: 5)
        tapSwitch(toggle)
        XCTAssertFalse(app.buttons["button_disclosure_confirm"].waitForExistence(timeout: 1), "no disclosure when turning off")
        expectation(for: NSPredicate(format: "value == '0'"), evaluatedWith: toggle)
        waitForExpectations(timeout: 5)
    }

    @MainActor
    func testStorageShowsATotal() {
        let app = openSettings()
        let row = AppLauncher.element("row_storage", in: app)
        XCTAssertTrue(row.waitForExistence(timeout: 5))
        let counted = NSPredicate(format: "label CONTAINS 'KB' OR label CONTAINS 'MB' OR label CONTAINS 'bytes'")
        expectation(for: counted, evaluatedWith: row)
        waitForExpectations(timeout: 10)
    }

    @MainActor
    func testAboutShowsVersionPolicyLicensesAndSupport() {
        let app = openSettings()
        for identifier in ["row_version", "row_privacy_policy", "row_licenses", "row_support"] {
            let row = AppLauncher.element(identifier, in: app)
            if !row.exists { app.swipeUp() }
            XCTAssertTrue(row.waitForExistence(timeout: 5), identifier)
        }
        AppLauncher.element("row_licenses", in: app).tap()
        XCTAssertTrue(AppLauncher.element("screen_licenses", in: app).waitForExistence(timeout: 5))
        let sentry = app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH 'Sentry'")).firstMatch
        for _ in 0..<6 where !sentry.exists { app.swipeUp() }
        XCTAssertTrue(sentry.exists, "the licence list is bundled, including Sentry")
    }

    @MainActor
    func testNoEntriesForUnreleasedFeatures() {
        let app = openSettings()
        for word in ["Playback", "Downloads", "Folders", "Account", "Sync", "Coming soon"] {
            let matches = app.staticTexts.containing(NSPredicate(format: "label CONTAINS[c] %@", word))
            XCTAssertEqual(matches.count, 0, "no \"\(word)\" entry")
        }
    }
}
