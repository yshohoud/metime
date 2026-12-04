import XCTest

/// T019: every saved item, newest first, with its details (US1, FR-001–FR-008, FR-013, FR-014).
final class LibraryUITests: XCTestCase {
    override func setUp() {
        continueAfterFailure = false
    }

    /// Item ids in the debug sample library (shared/.../SampleLibrary.kt): item n is the n-th newest.
    static func sampleId(_ number: Int) -> String {
        let hex = String(UInt64(number) * 7_919 + 1, radix: 16)
        return "00000000-0000-4000-9001-" + String(repeating: "0", count: max(0, 12 - hex.count)) + hex
    }

    @MainActor
    private func card(_ number: Int, in app: XCUIApplication) -> XCUIElement {
        AppLauncher.element("feed_item_\(Self.sampleId(number))", in: app)
    }

    @MainActor
    func testAnEmptyLibraryShowsTheEmptyState() {
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        XCTAssertTrue(AppLauncher.element("empty_library", in: app).waitForExistence(timeout: 10))
    }

    @MainActor
    func testItemsAreListedNewestFirst() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        let newest = card(0, in: app)
        let next = card(1, in: app)
        XCTAssertTrue(newest.waitForExistence(timeout: 10))
        XCTAssertTrue(AppLauncher.scrollLibrary(to: next, in: app))
        // Reading order: above, or on the same row and first (several per row on iPad).
        let sameRow = abs(newest.frame.minY - next.frame.minY) < 1
        XCTAssertTrue(newest.frame.minY < next.frame.minY || (sameRow && newest.frame.minX < next.frame.minX),
                      "\(newest.frame) before \(next.frame)")
    }

    /// FR-017: one VoiceOver entry per card, in order: title, kind, source, length, progress, saved, notes.
    @MainActor
    func testACardSaysWhatItIsWhereItCameFromAndHowFarAlongItIs() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        let newest = card(0, in: app)
        XCTAssertTrue(newest.waitForExistence(timeout: 10))
        let label = newest.label
        let parts = ["How to brew pour-over coffee", "Video", "YouTube", "Finished", "Saved", "Has notes"]
        let positions = parts.map { label.range(of: $0)?.lowerBound }
        XCTAssertFalse(positions.contains(nil), label)
        XCTAssertEqual(positions.compactMap { $0 }, positions.compactMap { $0 }.sorted(), label)
        // The audits recognise badges by this identifier to skip a contrast false positive
        // (AppLauncher.isCardBadge); if it stops reaching the element, that skip silently stops working.
        let badge = AppLauncher.element("card_badge", in: app)
        XCTAssertTrue(badge.waitForExistence(timeout: 5), "badges are identifiable")
        XCTAssertTrue(AppLauncher.isCardBadge(badge))

        let podcast = card(6, in: app)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: podcast, in: app))
        XCTAssertTrue(podcast.label.contains("70% played"), podcast.label)
    }

    @MainActor
    func testAnUnavailableItemExplainsWhyWhenTapped() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        XCTAssertTrue(card(0, in: app).waitForExistence(timeout: 10))
        let unavailable = card(5, in: app)
        XCTAssertTrue(AppLauncher.scrollLibrary(to: unavailable, in: app))
        XCTAssertTrue(unavailable.label.contains("Unavailable"), unavailable.label)
        // Unavailable cards are buttons; tap through the typed query (see AppLauncher.button).
        AppLauncher.button("feed_item_\(Self.sampleId(5))", in: app).tap()
        XCTAssertTrue(app.alerts["This item is unavailable"].waitForExistence(timeout: 5))
        app.alerts.buttons["OK"].tap()
    }

    @MainActor
    func testTappingAnAvailableItemDoesNothingYet() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        let newest = card(0, in: app)
        XCTAssertTrue(newest.waitForExistence(timeout: 10))
        newest.tap()
        XCTAssertFalse(app.alerts.firstMatch.waitForExistence(timeout: 2))
    }
}
