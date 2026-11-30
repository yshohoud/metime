import XCTest

/// T033, SC-001 and SC-002: opening the Library with the 10,000-item sample (and its bundled
/// pictures) and scrolling it. Targets on the reference devices: first cards within 1 s, and a
/// scroll hitch ratio that keeps dropped frames under 1 %. Xcode records a baseline per device.
final class LibraryPerformanceTests: XCTestCase {
    @MainActor
    func testScrollingTheSampleLibrary() {
        let app = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        let feed = AppLauncher.element("library_feed", in: app)
        XCTAssertTrue(feed.waitForExistence(timeout: 30))

        let options = XCTMeasureOptions()
        options.iterationCount = 5
        options.invocationOptions = [.manuallyStop]
        measure(metrics: [XCTOSSignpostMetric.scrollingAndDecelerationMetric], options: options) {
            feed.swipeUp(velocity: .fast)
            feed.swipeUp(velocity: .fast)
            feed.swipeUp(velocity: .fast)
            stopMeasuring()
            feed.swipeDown(velocity: .fast)
            feed.swipeDown(velocity: .fast)
            feed.swipeDown(velocity: .fast)
        }
    }

    /// The `LibraryFirstPage` signpost, from opening the Library to its first cards.
    @MainActor
    func testTimeToFirstCards() {
        let setup = AppLauncher.launch(freshInstall: true, loadSample: true, keepSidebar: false)
        XCTAssertTrue(AppLauncher.element("library_feed", in: setup).waitForExistence(timeout: 30))
        setup.terminate()

        let firstPage = XCTOSSignpostMetric(subsystem: "com.shohoud.metime", category: "library", name: "LibraryFirstPage")
        let options = XCTMeasureOptions()
        options.iterationCount = 5
        measure(metrics: [firstPage], options: options) {
            let app = AppLauncher.launch(keepSidebar: false)
            XCTAssertTrue(AppLauncher.element("library_feed", in: app).waitForExistence(timeout: 10))
            app.terminate()
        }
    }
}
