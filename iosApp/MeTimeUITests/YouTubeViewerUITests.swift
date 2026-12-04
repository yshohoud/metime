import XCTest

/// Feature 004 T051 (FR-022–FR-026, research R11): the YouTube viewer with a fake player page (no
/// live YouTube in tests). The notice shows once; the player fills the width, at least 200 × 200
/// points; MeTime's controls never cover it; Close returns to the Library. Full screen and rotation
/// are YouTube's own player controls, checked by hand on a device (quickstart step 4).
final class YouTubeViewerUITests: XCTestCase {
    @MainActor
    private func launched(player: String = "YES") -> XCUIApplication {
        let app = AppLauncher.launch(
            freshInstall: true, keepSidebar: false,
            extraArguments: ["-metime-open-test-items", "YES", "-metime-fake-player", player]
        )
        XCTAssertTrue(video(in: app).waitForExistence(timeout: 10))
        return app
    }

    @MainActor
    private func video(in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label CONTAINS 'A YouTube video'"))
            .firstMatch
    }

    @MainActor
    func testTheNoticeShowsOnceAndThePlayerIsNeverCovered() {
        let app = launched()
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: video(in: app), in: app))
        let before = video(in: app).frame
        video(in: app).tap()
        XCTAssertTrue(AppLauncher.element("viewer_notice", in: app).waitForExistence(timeout: 5))
        XCTAssertFalse(AppLauncher.element("viewer_player", in: app).exists, "nothing plays before the notice")
        XCTAssertTrue(AppLauncher.element("notice_terms", in: app).exists)
        XCTAssertTrue(AppLauncher.element("notice_privacy", in: app).exists)
        AppLauncher.button("notice_continue", in: app).tap()

        let player = AppLauncher.element("viewer_player", in: app)
        XCTAssertTrue(player.waitForExistence(timeout: 5))
        // Full width at 16:9 or taller (the app also keeps it at least 200 points tall, YouTube RMF).
        // Absolute sizes aren't checked: the simulator's test window can report a scaled frame.
        let window = app.windows.firstMatch.frame
        XCTAssertEqual(player.frame.width, window.width, accuracy: 1, "full width")
        XCTAssertGreaterThanOrEqual(player.frame.height, player.frame.width * 9 / 16 - 1)
        for identifier in ["viewer_close", "viewer_controls"] {
            let other = AppLauncher.element(identifier, in: app)
            XCTAssertTrue(other.exists, identifier)
            XCTAssertFalse(player.frame.intersects(other.frame), "\(identifier) overlaps the player")
        }
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "play")], timeout: 3)
        AppLauncher.button("viewer_close", in: app).tap()
        XCTAssertTrue(video(in: app).waitForExistence(timeout: 5), "back in the Library")
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        XCTAssertEqual(video(in: app).frame, before, "the Library at the same place (FR-005)")

        video(in: app).tap()
        XCTAssertTrue(player.waitForExistence(timeout: 5))
        XCTAssertFalse(AppLauncher.element("viewer_notice", in: app).exists, "said once")
        AppLauncher.button("viewer_close", in: app).tap()
    }

    /// Opens the video, past the notice, and lets it play a moment.
    @MainActor
    private func play(in app: XCUIApplication) {
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "settle")], timeout: 2)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: video(in: app), in: app))
        video(in: app).tap()
        let continueButton = AppLauncher.button("notice_continue", in: app)
        if continueButton.waitForExistence(timeout: 3) { continueButton.tap() }
        XCTAssertTrue(AppLauncher.element("viewer_player", in: app).waitForExistence(timeout: 5))
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "play")], timeout: 3)
    }

    /// FR-022, FR-024: leaving the app pauses and saves the place at once (before the 10-second save).
    @MainActor
    func testLeavingTheAppPausesAndSavesThePlace() {
        let app = launched()
        play(in: app)
        XCUIDevice.shared.press(.home)
        _ = XCTWaiter.wait(for: [XCTestExpectation(description: "background")], timeout: 2)
        app.activate()
        AppLauncher.button("viewer_close", in: app).tap()
        XCTAssertTrue(video(in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(video(in: app).label.contains("watched"), "the place was saved: \(video(in: app).label)")
    }

    /// FR-052: a frame on another origin can't speak for the page (it tries to say the video ended).
    @MainActor
    func testAFrameOnAnotherOriginCantSpeakForThePage() {
        let app = launched(player: "subframe")
        play(in: app)
        XCTAssertFalse(AppLauncher.element("viewer_finished", in: app).exists)
        AppLauncher.button("viewer_close", in: app).tap()
        XCTAssertTrue(video(in: app).waitForExistence(timeout: 5))
        XCTAssertFalse(video(in: app).label.contains("Finished"), video(in: app).label)
    }
}
