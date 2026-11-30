import XCTest

/// T021: pictures come only from each item's own address, only for cards on or near the screen, with
/// no cookies, referrer or identifiers; failures keep the placeholder; pictures seen once show
/// offline (FR-009, FR-009a, FR-018, SC-005). Erasing mid-download is covered by MeTimeTests/PicturesTests.
final class LibraryPicturesUITests: XCTestCase {
    private var server: LocalPictureServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        server = try LocalPictureServer()
    }

    override func tearDown() {
        server?.stop()
        server = nil
    }

    private static let allowedHeaders: Set<String> = [
        "host", "accept", "accept-encoding", "accept-language", "user-agent", "connection", "priority"
    ]

    @MainActor
    private func launchWithPictures() -> XCUIApplication {
        AppLauncher.launch(freshInstall: true, keepSidebar: false, pictureTestLibrary: server?.base, testMarkers: true)
    }

    @MainActor
    private func anyPictureShown(in app: XCUIApplication) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "identifier BEGINSWITH 'picture_shown_'")).firstMatch
    }

    /// The card whose title is "Picture test <index>", and the marker that says its picture is on screen.
    @MainActor
    private func card(titled index: Int, in app: XCUIApplication) -> (card: XCUIElement, marker: XCUIElement) {
        let card = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label BEGINSWITH %@", "Picture test \(index),"))
            .firstMatch
        _ = card.waitForExistence(timeout: 15)
        let id = card.identifier.replacingOccurrences(of: "feed_item_", with: "")
        return (card, AppLauncher.element("picture_shown_\(id)", in: app))
    }

    @MainActor
    func testOnlyCardsOnOrNearTheScreenRequestPictures() throws {
        let app = launchWithPictures()
        XCTAssertTrue(anyPictureShown(in: app).waitForExistence(timeout: 15))
        sleep(2)
        let count = try XCTUnwrap(server).requests.count
        // A screen or so of cards: a phone shows one column, an iPad several.
        let bound = AppLauncher.isPad ? 60 : 20
        XCTAssertTrue((1...bound).contains(count), "requests: \(count) of 123 items")
    }

    @MainActor
    func testRequestsCarryNoCookiesReferrerOrIdentifiers() throws {
        let app = launchWithPictures()
        XCTAssertTrue(anyPictureShown(in: app).waitForExistence(timeout: 15))
        let requests = try XCTUnwrap(server).requests
        XCTAssertFalse(requests.isEmpty)
        for request in requests {
            let names = Set(request.headers.keys)
            XCTAssertTrue(names.isSubset(of: Self.allowedHeaders), "headers: \(names)")
            XCTAssertEqual(request.headers["user-agent"], "MeTime")
        }
    }

    /// The server sets a cookie on every picture; no later request may send it back.
    @MainActor
    func testCookiesAreNeverSentBack() throws {
        let app = launchWithPictures()
        XCTAssertTrue(anyPictureShown(in: app).waitForExistence(timeout: 15))
        sleep(2)
        let requests = try XCTUnwrap(server).requests
        XCTAssertGreaterThan(requests.count, 1)
        XCTAssertTrue(requests.allSatisfy { $0.headers["cookie"] == nil })
    }

    @MainActor
    func testMissingOrOversizedPicturesKeepThePlaceholder() {
        let app = launchWithPictures()
        XCTAssertTrue(anyPictureShown(in: app).waitForExistence(timeout: 15))
        sleep(2)
        // Items 120 (missing) and 121 (too big) are among the newest, so on screen.
        for index in [120, 121] {
            let (card, marker) = card(titled: index, in: app)
            XCTAssertTrue(card.exists, "card \(index)")
            XCTAssertFalse(marker.exists, "picture \(index) shouldn't show")
        }
    }

    @MainActor
    func testPicturesSeenOnceStillShowOffline() {
        let app = launchWithPictures()
        let (_, marker) = card(titled: 119, in: app)
        XCTAssertTrue(marker.waitForExistence(timeout: 15))
        // The disk cache writes about a second after a download; let it before quitting.
        sleep(3)
        app.terminate()
        server?.stop()
        let again = AppLauncher.launch(keepSidebar: false, testMarkers: true)
        let (_, offline) = card(titled: 119, in: again)
        XCTAssertTrue(offline.waitForExistence(timeout: 15), "from the disk cache")
    }
}
