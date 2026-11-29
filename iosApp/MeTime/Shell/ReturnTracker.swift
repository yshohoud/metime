import SwiftUI

/// Decides when a scene becoming active is a real return from the background (T134). The first
/// return after a cold launch counts, because the shell appears while the scene is already active
/// and never sees that first activation; Control Center and Notification Center don't count.
struct ReturnTracker {
    private var wasBackgrounded = false

    /// Returns true when the 24-hour check should run for this phase change.
    mutating func phaseChanged(to phase: ScenePhase) -> Bool {
        switch phase {
        case .background:
            wasBackgrounded = true
            return false
        case .active:
            defer { wasBackgrounded = false }
            return wasBackgrounded
        default:
            return false
        }
    }
}
