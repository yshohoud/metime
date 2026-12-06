@preconcurrency import MeTimeCore
import Foundation

/// The show screen's list and pull-to-refresh rules (feature 005, T076 review).
enum ShowChecks {
    /// Never the same episode twice: the list's ids must be unique.
    static func unique(_ list: [Episode]) -> [Episode] {
        var seen = Set<String>()
        return list.filter { seen.insert($0.id).inserted }
    }

    /// Returns when the check asked for at [asked] is done, or after 30 s (the request's own limit).
    static func wait(for statuses: SkieSwiftFlow<CheckStatus>, since asked: Int64) async {
        await withTaskGroup(of: Void.self) { group in
            group.addTask {
                // The flow may still hold an earlier result, or miss "Checking" when a check ends at
                // once (offline): this check's result is the one done since it was asked for.
                var started = false
                for await next in statuses {
                    if next is CheckStatusChecking { started = true }
                    if let done = next as? CheckStatusDone, done.at >= asked { return }
                    if started, next is CheckStatusIdle { return }
                }
            }
            group.addTask {
                do {
                    try await Task.sleep(for: .seconds(30))
                } catch {
                    return // Cancelled: the check ended first.
                }
            }
            await group.next()
            group.cancelAll()
        }
    }
}
