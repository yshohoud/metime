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
        XCTAssertTrue(AppLauncher.element("row_storage", in: app).waitForExistence(timeout: 5))
        return app
    }

    /// Privacy is the last section: scroll until its switches can be tapped.
    @MainActor
    private func scrollToPrivacy(in app: XCUIApplication) {
        let toggle = app.switches["switch_usage_diagnostics"]
        var swipes = 0
        while !(toggle.exists && toggle.isHittable) && swipes < 6 {
            app.swipeUp()
            swipes += 1
        }
        XCTAssertTrue(toggle.waitForExistence(timeout: 5))
    }

    @MainActor
    private func isOn(_ toggle: XCUIElement) -> Bool { (toggle.value as? String) == "1" }

    /// SwiftUI toggles in a Form respond to taps on the switch itself, at the trailing edge.
    @MainActor
    private func tapSwitch(_ toggle: XCUIElement) {
        toggle.coordinate(withNormalizedOffset: CGVector(dx: 0.93, dy: 0.5)).tap()
    }

    /// Taps a switch that's off and waits for the disclosure sheet, tapping once more if the first
    /// tap was dropped (an intermittent CI failure).
    @MainActor
    private func tapToTurnOn(_ toggle: XCUIElement, expecting button: XCUIElement) -> Bool {
        for _ in 0..<2 {
            tapSwitch(toggle)
            if button.waitForExistence(timeout: 3) { return true }
        }
        return false
    }

    @MainActor
    private func waitFor(_ toggle: XCUIElement, on isOn: Bool) {
        expectation(for: NSPredicate(format: "value == '\(isOn ? 1 : 0)'"), evaluatedWith: toggle)
        waitForExpectations(timeout: 5)
    }

    /// Constitution III v2.0: both on by default, explained in the section.
    @MainActor
    func testPrivacyOptionsAreOnByDefaultAndExplained() {
        let app = openSettings()
        scrollToPrivacy(in: app)
        waitFor(app.switches["switch_crash_reports"], on: true)
        waitFor(app.switches["switch_usage_diagnostics"], on: true)
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Sentry'")).firstMatch.exists)
    }

    @MainActor
    func testTurningOffIsImmediateAndNeedsNoConfirmation() {
        let app = openSettings()
        scrollToPrivacy(in: app)
        let toggle = app.switches["switch_crash_reports"]
        waitFor(toggle, on: true)
        // Retries a dropped tap (an intermittent CI failure). A confirmation would keep the value
        // from changing, so setSwitch would fail.
        XCTAssertTrue(AppLauncher.setSwitch(toggle, on: false, in: app), "crash reports off")
        XCTAssertFalse(app.buttons["button_disclosure_confirm"].exists, "no disclosure when turning off")
    }

    @MainActor
    func testTurningBackOnNeedsTheDisclosureAndCancelLeavesItOff() {
        let app = openSettings()
        scrollToPrivacy(in: app)
        let toggle = app.switches["switch_crash_reports"]
        waitFor(toggle, on: true)
        XCTAssertTrue(AppLauncher.setSwitch(toggle, on: false, in: app), "crash reports off")
        XCTAssertFalse(app.buttons["button_disclosure_cancel"].exists, "no disclosure before turning on")
        XCTAssertTrue(tapToTurnOn(toggle, expecting: app.buttons["button_disclosure_cancel"]))
        XCTAssertTrue(app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Sentry'")).firstMatch.exists)
        app.buttons["button_disclosure_cancel"].tap()
        XCTAssertFalse(isOn(toggle))
    }

    @MainActor
    func testChoicesSurviveARelaunch() {
        var app = openSettings()
        scrollToPrivacy(in: app)
        let usage = app.switches["switch_usage_diagnostics"]
        waitFor(usage, on: true)
        XCTAssertTrue(AppLauncher.setSwitch(usage, on: false, in: app), "usage diagnostics off")
        XCTAssertFalse(app.buttons["button_disclosure_confirm"].exists, "no disclosure before turning on")
        XCTAssertTrue(tapToTurnOn(usage, expecting: app.buttons["button_disclosure_confirm"]))
        app.buttons["button_disclosure_confirm"].tap()
        waitFor(usage, on: true)
        XCTAssertTrue(AppLauncher.setSwitch(app.switches["switch_crash_reports"], on: false, in: app), "crash reports off")

        app.terminate()
        app = openSettings(freshInstall: false)
        scrollToPrivacy(in: app)
        // The saved values arrive from the core just after the screen appears.
        waitFor(app.switches["switch_crash_reports"], on: false)
        waitFor(app.switches["switch_usage_diagnostics"], on: true)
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
