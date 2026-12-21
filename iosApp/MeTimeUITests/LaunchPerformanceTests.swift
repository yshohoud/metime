import XCTest

/// T104, SC-001: launch time with the 10,000-item sample library (target: ready in 2 seconds cold
/// on a recent phone). Each iteration is a new process; the 1-second return from the background is
/// checked by hand (quickstart §9). Xcode records a baseline per device; a run that's much slower
/// than the baseline fails. Skipped on CI: no baseline is committed for its shared simulators, so
/// there it checked nothing, and XCTest intermittently collects no metric for one iteration.
final class LaunchPerformanceTests: XCTestCase {
    @MainActor
    func testLaunchWithTheSampleLibrary() throws {
        try XCTSkipIf(AppLauncher.isCI, "Launch time is measured locally and on devices (SC-001)")
        // Put the sample library in place once; the measured launches then open it as a user would.
        let setup = AppLauncher.launch(freshInstall: true, loadSample: true)
        XCTAssertTrue(AppLauncher.waitForShell(in: setup, timeout: 30))
        setup.terminate()

        let options = XCTMeasureOptions()
        options.iterationCount = 5
        measure(metrics: [XCTApplicationLaunchMetric(waitUntilResponsive: true)], options: options) {
            let app = XCUIApplication()
            app.launchArguments = AppLauncher.baseArguments // Without the splash picture's extra second (SC-001).
            app.launch()
            // Only checks the app came up; the launch time itself is the metric above. A simulator
            // can be slow to answer queries once the Library shows a screen of cards.
            // No terminate here: it raced the metric's collection (an iteration with no result),
            // and the next iteration's launch() ends this one.
            XCTAssertTrue(AppLauncher.waitForShell(in: app, timeout: 30))
        }
    }
}
