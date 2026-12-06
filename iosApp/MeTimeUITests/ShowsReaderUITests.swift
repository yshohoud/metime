import XCTest

/// Feature 005 T056 (quickstart 14–15): Atom and RSS blogs are added and their posts read in
/// MeTime's reader; a summary-only post offers the web; a post's script never runs; its links
/// open the in-app browser.
final class ShowsReaderUITests: XCTestCase {
    private var server: FakeFeedServer?

    override func setUpWithError() throws {
        continueAfterFailure = false
        server = try FakeFeedServer()
    }

    override func tearDown() {
        server?.stop()
        server = nil
    }

    @MainActor
    private func added(_ path: String) throws -> XCUIApplication {
        let base = try XCTUnwrap(server).base
        let app = AppLauncher.launch(freshInstall: true, keepSidebar: false)
        let add = AppLauncher.element("add_show", in: app)
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        let field = AppLauncher.element("add_show_address", in: app)
        XCTAssertTrue(field.waitForExistence(timeout: 10))
        field.tap()
        field.typeText("\(base)\(path)")
        AppLauncher.element("add_show_confirm", in: app).tap()
        XCTAssertTrue(AppLauncher.element("show_screen", in: app).waitForExistence(timeout: 15))
        return app
    }

    @MainActor
    private func open(_ title: String, in app: XCUIApplication) {
        let row = app.descendants(matching: .any)
            .matching(NSPredicate(format: "identifier BEGINSWITH 'episode_' AND label CONTAINS %@", title))
            .firstMatch
        XCTAssertTrue(row.waitForExistence(timeout: 10), title)
        row.tap()
        XCTAssertTrue(AppLauncher.element("reader", in: app).waitForExistence(timeout: 10), "the reader opens")
    }

    @MainActor
    private func webText(containing text: String, in app: XCUIApplication) -> XCUIElement {
        app.webViews.staticTexts.matching(NSPredicate(format: "label CONTAINS %@", text)).firstMatch
    }

    @MainActor
    func testAnAtomPostIsReadWithoutScriptAndItsLinkOpensTheBrowser() throws {
        let app = try added("/atom.xml")
        open("Full post", in: app)
        XCTAssertTrue(webText(containing: "A paragraph with a handler", in: app).waitForExistence(timeout: 10))
        XCTAssertFalse(webText(containing: FakeFeedServer.canary, in: app).exists, "no script ran")
        XCTAssertFalse(AppLauncher.element("reader_summary", in: app).exists, "a full post has no summary banner")

        let link = app.webViews.links["A link out"]
        XCTAssertTrue(link.waitForExistence(timeout: 5))
        link.tap()
        let close = app.buttons["Close"]
        XCTAssertTrue(close.waitForExistence(timeout: 10), "the in-app browser opens")
        close.tap()
        XCTAssertTrue(AppLauncher.element("reader", in: app).waitForExistence(timeout: 5), "back in the reader")
        XCTAssertFalse(webText(containing: FakeFeedServer.canary, in: app).exists)
        AppLauncher.element("reader_done", in: app).tap()
    }

    @MainActor
    func testASummaryOnlyPostOffersTheWeb() throws {
        let app = try added("/atom.xml")
        open("Summary post", in: app)
        XCTAssertTrue(AppLauncher.element("reader_summary", in: app).waitForExistence(timeout: 5))
        XCTAssertTrue(webText(containing: "Only the start", in: app).waitForExistence(timeout: 10))
        AppLauncher.element("reader_summary_open", in: app).tap()
        XCTAssertTrue(app.buttons["Close"].waitForExistence(timeout: 10), "the full post on the web")
    }

    @MainActor
    func testAnRssBlogIsRead() throws {
        let app = try added("/rss-blog.xml")
        XCTAssertTrue(app.staticTexts["Fake Letters"].waitForExistence(timeout: 10))
        open("A letter", in: app)
        XCTAssertTrue(webText(containing: "The whole letter", in: app).waitForExistence(timeout: 10))
    }
}
