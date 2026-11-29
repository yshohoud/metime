import SwiftUI
import Testing
@testable import MeTime

/// T134: the 24-hour check runs on every real return to the foreground, including the first one
/// after a cold launch, and never for Control Center or Notification Center.
struct ReturnTrackerTests {
    @Test func theFirstReturnAfterAColdLaunchIsChecked() {
        var tracker = ReturnTracker()
        // The shell appears while the scene is already active: no phase change is seen at first.
        #expect(tracker.phaseChanged(to: .inactive) == false)
        #expect(tracker.phaseChanged(to: .background) == false)
        #expect(tracker.phaseChanged(to: .inactive) == false)
        #expect(tracker.phaseChanged(to: .active) == true)
    }

    @Test func controlCenterIsNotAReturn() {
        var tracker = ReturnTracker()
        #expect(tracker.phaseChanged(to: .inactive) == false)
        #expect(tracker.phaseChanged(to: .active) == false)
    }

    @Test func eachReturnIsCheckedOnce() {
        var tracker = ReturnTracker()
        _ = tracker.phaseChanged(to: .background)
        #expect(tracker.phaseChanged(to: .active) == true)
        #expect(tracker.phaseChanged(to: .active) == false)
    }
}
