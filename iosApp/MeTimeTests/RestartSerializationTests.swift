import Foundation
import Testing
@testable import MeTime

/// T137: restarts never overlap, and each one leaves a single live core.
@MainActor
struct RestartSerializationTests {
    /// Records when each restart's file step starts and ends.
    final class Recorder: @unchecked Sendable {
        private let lock = NSLock()
        private(set) var events: [String] = []

        func record(_ event: String) {
            lock.lock()
            events.append(event)
            lock.unlock()
        }
    }

    @Test func concurrentRestartsRunOneAfterTheOther() async {
        let model = AppModel()
        await model.start()
        let recorder = Recorder()
        async let first: Error? = model.restartCore {
            recorder.record("start 1")
            Thread.sleep(forTimeInterval: 0.3)
            recorder.record("end 1")
        }
        async let second: Error? = model.restartCore {
            recorder.record("start 2")
            Thread.sleep(forTimeInterval: 0.3)
            recorder.record("end 2")
        }
        _ = await (first, second)
        let events = recorder.events
        #expect(events.count == 4)
        // Each start is immediately followed by its own end: no overlap.
        #expect(events[0].hasPrefix("start") && events[1] == events[0].replacingOccurrences(of: "start", with: "end"))
        #expect(events[2].hasPrefix("start") && events[3] == events[2].replacingOccurrences(of: "start", with: "end"))
        #expect(model.core.isLibraryOpen)
    }
}
