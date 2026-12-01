import Testing
import UIKit
@testable import MeTime

/// Feature 003 T006, CLEANUP.md: library writes that can happen as the app leaves the screen run
/// inside a background task, so iOS doesn't suspend the app mid-write in the shared App Group
/// container (0xdead10cc).
@MainActor
struct BackgroundSuspensionTests {
    final class FakeRunner: BackgroundTaskRunner {
        var events: [String] = []
        var expiration: (@MainActor () -> Void)?

        func begin(_ name: String, expiration: @escaping @MainActor () -> Void) -> UIBackgroundTaskIdentifier {
            events.append("begin \(name)")
            self.expiration = expiration
            return UIBackgroundTaskIdentifier(rawValue: 7)
        }

        func end(_ identifier: UIBackgroundTaskIdentifier) {
            events.append("end \(identifier.rawValue)")
        }
    }

    @Test func theWorkRunsInsideABackgroundTaskThatEndsAfterIt() async {
        let runner = FakeRunner()
        let previous = BackgroundWork.runner
        BackgroundWork.runner = runner
        defer { BackgroundWork.runner = previous }

        await BackgroundWork.run("write") { runner.events.append("work") }.value

        #expect(runner.events == ["begin write", "work", "end 7"])
    }

    @Test func runningOutOfBackgroundTimeCancelsTheWork() async {
        let runner = FakeRunner()
        let previous = BackgroundWork.runner
        BackgroundWork.runner = runner
        defer { BackgroundWork.runner = previous }

        let task = BackgroundWork.run("slow") {
            while !Task.isCancelled { await Task.yield() }
            runner.events.append("stopped")
        }
        runner.expiration?()
        await task.value

        #expect(runner.events == ["begin slow", "end 7", "stopped"])
    }

    @Test func workThatCantBeCancelledKeepsRunningButTheTaskEnds() async {
        let runner = FakeRunner()
        let previous = BackgroundWork.runner
        BackgroundWork.runner = runner
        defer { BackgroundWork.runner = previous }

        var release: CheckedContinuation<Void, Never>?
        let task = BackgroundWork.run("open", cancelOnExpiry: false) {
            await withCheckedContinuation { release = $0 }
            runner.events.append(Task.isCancelled ? "cancelled" : "finished")
        }
        while release == nil { await Task.yield() }
        runner.expiration?()
        release?.resume()
        await task.value

        #expect(runner.events == ["begin open", "end 7", "finished"])
    }
}
