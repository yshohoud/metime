import XCTest

/// Feature 003 T036 (Constitution V end-to-end test): online, a page served by the local test
/// server is shared from Safari to MeTime; the extension says "Saved to MeTime" and closes by
/// itself, back in Safari, and MeTime then shows the item with its title.
final class ShareFromSafariUITests: XCTestCase {
    @MainActor private var safari: XCUIApplication { XCUIApplication(bundleIdentifier: "com.apple.mobilesafari") }

    @MainActor
    func testSharingAPageFromSafari() throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        // A fresh library that has been opened once, so the extension has one to save into.
        let app = AppLauncher.launch(freshInstall: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: app))
        app.terminate()

        let page = try XCTUnwrap(URL(string: "\(server.base)/article/a"))
        safari.open(page)
        XCTAssertTrue(safari.staticTexts["Mornings set the tone."].waitForExistence(timeout: 20), "the page loaded")
        let entries = safari.cells.matching(NSPredicate(format: "label == 'Me Time'"))
        let meTime = entries.firstMatch
        // The share sheet lists the extensions registered when it opens. On a busy CI simulator a
        // just-installed extension can register late, so the sheet is closed and opened again (up to
        // three times) before MeTime counts as missing (CLEANUP.md, iOS CI flakiness).
        for attempt in 1...3 {
            try openShareSheet()
            if meTime.waitForExistence(timeout: 15) || attempt == 3 { break }
            closeShareSheet()
        }
        XCTAssertTrue(meTime.exists, "MeTime is in the share sheet")
        // Another MeTime build on the same simulator (a release identifier) would share into its own library.
        XCTAssertEqual(entries.count, 1, "only this build of MeTime is installed")
        meTime.tap()

        // The confirmation needs no tap and closes by itself (FR-006).
        let saved = safari.descendants(matching: .any).matching(NSPredicate(format: "label == 'Saved to Me Time'")).firstMatch
        let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")
        XCTAssertTrue(saved.waitForExistence(timeout: 10),
                      "the confirmation appeared\n\(safari.debugDescription)\n\(springboard.debugDescription)")
        let gone = NSPredicate(format: "exists == false")
        expectation(for: gone, evaluatedWith: saved)
        waitForExpectations(timeout: 10)
        XCTAssertEqual(safari.state, .runningForeground, "back in Safari without a tap")

        // Brought forward as a tap on its icon would, not relaunched: iOS may have woken MeTime in the
        // background to hand over the page it fetched, and a relaunch would kill that handover.
        let reopened = XCUIApplication()
        reopened.launchArguments = AppLauncher.baseArguments // Used only if it wasn't running.
        reopened.activate()
        XCTAssertTrue(AppLauncher.waitForShell(in: reopened, timeout: 20))
        AppLauncher.open("Library", in: reopened)
        let card = reopened.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'feed_item_' AND label BEGINSWITH %@", "Why Slow Mornings Matter,"))
            .firstMatch
        // If this times out, check the background handover first: when it's lost, the app only
        // looks the page up after the 2-min lease ends.
        XCTAssertTrue(card.waitForExistence(timeout: 30), "the item has its title; server saw: \(Self.requests(server))")
        // MeTime looked the page up itself (Safari's own share data can carry the title too).
        XCTAssertTrue(server.requests.contains { $0.path == "/article/a" && $0.headers["user-agent"]?.hasPrefix("MeTime/") == true },
                      "MeTime fetched the page: \(Self.requests(server))")
        XCTAssertTrue(server.requests.contains { $0.path == "/ok/picture.jpg" }, "its picture was fetched to keep")
    }

    /// Closes the share sheet with its Close button, or by tapping above it.
    @MainActor
    private func closeShareSheet() {
        let close = safari.buttons["Close"]
        if close.exists {
            close.tap()
        } else {
            safari.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.1)).tap()
        }
        _ = close.waitForNonExistence(timeout: 5)
    }

    /// Safari's share button moves between versions: in iOS 26 it's in the toolbar's More menu;
    /// a link's context menu ("Share…") is the fallback.
    @MainActor
    private func openShareSheet() throws {
        let share = safari.descendants(matching: .any)
            .matching(NSPredicate(format: "label BEGINSWITH 'Share' AND label != 'Share this article'"))
            .matching(NSPredicate(format: "elementType == %d || elementType == %d || elementType == %d",
                                  XCUIElement.ElementType.button.rawValue, XCUIElement.ElementType.menuItem.rawValue,
                                  XCUIElement.ElementType.cell.rawValue))
            .firstMatch
        let more = safari.buttons["MoreMenuButton"]
        if more.waitForExistence(timeout: 3) {
            more.tap()
            if share.waitForExistence(timeout: 3) {
                share.tap()
                return
            }
            safari.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.3)).tap() // Close the menu.
        }
        let link = safari.links["Share this article"]
        XCTAssertTrue(link.waitForExistence(timeout: 5))
        link.press(forDuration: 2)
        guard share.waitForExistence(timeout: 5) else {
            XCTFail("No Share item in Safari:\n\(safari.debugDescription)")
            throw XCTSkip("Safari's menus changed")
        }
        share.tap()
    }

    /// Each request the server saw, and who made it (MeTime sends "MeTime/<version>").
    private static func requests(_ server: LocalPictureServer) -> [String] {
        server.requests.map { "\($0.path) [\($0.headers["user-agent"]?.prefix(24) ?? "-")]" }
    }
}
