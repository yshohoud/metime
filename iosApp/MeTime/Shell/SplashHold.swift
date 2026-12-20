import Observation

/// Keeps the splash picture up for a second after startup finishes, once per process: returning
/// to MeTime, another window or restarting the core doesn't wait. A process the system started in
/// the background still holds the first time a window opens.
@MainActor
@Observable
final class SplashHold {
    static let seconds = 1.0

    private(set) var isHolding: Bool
    private let seconds: Double

    init(seconds: Double = SplashHold.seconds) {
        self.seconds = seconds
        isHolding = seconds > 0
    }

    /// Waits out the hold. A window closed meanwhile leaves it to the next one.
    func wait() async {
        do {
            try await Task.sleep(for: .seconds(seconds))
        } catch is CancellationError {
            return // The window went away.
        } catch {
            assertionFailure("Task.sleep threw \(type(of: error))")
            return
        }
        end()
    }

    /// Ends the hold now: a repair's progress or a failure is never held back.
    func end() {
        isHolding = false
    }
}
