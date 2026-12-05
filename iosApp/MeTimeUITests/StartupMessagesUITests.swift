import XCTest

/// T039: each startup state shows the right, honest message (FR-010, Constitution XI).
final class StartupMessagesUITests: XCTestCase {
    /// Launch, loading the sample library, and a repair of up to 30 s. A busy CI runner can be
    /// three times slower than usual, so it gets longer. These tests check the message, not the
    /// time: the 30 s budget is tested in the shared core (LibraryRecoveryTest).
    private static let realRepairTimeout: TimeInterval = AppLauncher.isCI ? 150 : 60

    override func setUp() {
        continueAfterFailure = false
    }

    @MainActor
    func testLowStorageBannerDoesNotBlock() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "low-storage")
        XCTAssertTrue(AppLauncher.element("banner_low_storage", in: app).waitForExistence(timeout: 10))
        AppLauncher.open("Settings", in: app)
        XCTAssertTrue(AppLauncher.element("empty_settings", in: app).waitForExistence(timeout: 3))
    }

    @MainActor
    func testMigrationFailedExplainsDataIsSafe() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "migration-failed")
        XCTAssertTrue(app.staticTexts["Your library couldn’t be updated"].waitForExistence(timeout: 10))
        let body = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Your saved items are safe'"))
        XCTAssertTrue(body.firstMatch.exists)
    }

    @MainActor
    func testRepairProgressIsShownWhileRepairing() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "repairing")
        XCTAssertTrue(app.staticTexts["Repairing your library…"].waitForExistence(timeout: 10))
    }

    @MainActor
    func testRecoveredMessageShowsCounts() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "recovered")
        let alert = app.alerts["We repaired your library"]
        XCTAssertTrue(alert.waitForExistence(timeout: 10))
        let message = alert.staticTexts.containing(NSPredicate(format: "label CONTAINS '120 items'")).firstMatch
        XCTAssertTrue(message.exists)
        XCTAssertTrue(message.label.contains("3 playlists"))
        XCTAssertTrue(message.label.contains("45 notes"))
        XCTAssertTrue(message.label.contains("7 couldn’t be recovered"))
        // T133: content lost in unknown numbers is named.
        XCTAssertTrue(message.label.contains("Some of your notes couldn’t be recovered."))
        alert.buttons["OK"].tap()
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 3))
    }

    @MainActor
    func testNothingRecoveredSaysLibraryStartedFresh() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "recovered-empty")
        XCTAssertTrue(app.alerts["We started a fresh library"].waitForExistence(timeout: 10))
    }

    @MainActor
    func testUnexpectedStartupFailureShowsCouldNotStart() {
        // A real failure: the debug build's database drivers throw when opening the library.
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "couldnt-start")
        XCTAssertTrue(app.staticTexts["Me Time couldn’t start"].waitForExistence(timeout: 10))
        let body = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Your data hasn’t been deleted'"))
        XCTAssertTrue(body.firstMatch.exists)
    }

    /// T129: a really damaged library goes through the real repair and the real message.
    @MainActor
    func testARealDamagedLibraryShowsTheRepairedMessage() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, damageLibrary: "pages")
        let alert = app.alerts["We repaired your library"]
        XCTAssertTrue(alert.waitForExistence(timeout: Self.realRepairTimeout))
        let message = alert.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Recovered:'")).firstMatch
        XCTAssertTrue(message.exists)
        XCTAssertTrue(message.label.contains("items"))
    }

    /// T129: a library with a destroyed header really starts fresh.
    @MainActor
    func testARealDestroyedLibraryStartsFresh() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, damageLibrary: "header")
        XCTAssertTrue(app.alerts["We started a fresh library"].waitForExistence(timeout: Self.realRepairTimeout))
    }

    /// T136: "Try again" on the couldn't-start screen really starts again.
    @MainActor
    func testTryAgainAfterCouldNotStartOpensTheLibrary() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "couldnt-start")
        XCTAssertTrue(app.staticTexts["Me Time couldn’t start"].waitForExistence(timeout: 10))
        app.buttons["button_try_again"].tap()
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
    }

    /// T132: not enough room to repair is explained, and Try again retries.
    @MainActor
    func testNotEnoughSpaceToRepairIsExplained() {
        let app = AppLauncher.launch(freshInstall: true, simulateStartup: "needs-space")
        XCTAssertTrue(app.staticTexts["Me Time needs more space"].waitForExistence(timeout: 10))
        let body = app.staticTexts.containing(NSPredicate(format: "label CONTAINS 'Your library hasn’t been changed'"))
        XCTAssertTrue(body.firstMatch.exists)
        app.buttons["button_try_again"].tap()
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
    }
}
