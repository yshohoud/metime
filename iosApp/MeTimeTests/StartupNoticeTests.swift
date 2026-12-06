@preconcurrency import MeTimeCore
import Testing
@testable import MeTime

/// T129: the repair report maps to the right message fields.
struct StartupNoticeTests {
    private func report(recovered: TableCounts, skipped: TableCounts) -> RecoveryReport {
        RecoveryReport(
            quarantinedAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0),
            recovered: recovered,
            skipped: skipped,
            timedOut: false,
            incomplete: []
        )
    }

    private func counts(items: Int32 = 0, notes: Int32 = 0, playlists: Int32 = 0, settings: Int32 = 0) -> TableCounts {
        TableCounts(
            items: items, notes: notes, playlists: playlists, playlistEntries: 0, engagementEvents: 0, settings: settings,
            shows: 0, episodes: 0
        )
    }

    @Test func lostKindsAreNamed() {
        let report = RecoveryReport(
            quarantinedAt: KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: 0),
            recovered: counts(items: 4),
            skipped: counts(),
            timedOut: false,
            incomplete: [RecoveredKind.notes, RecoveredKind.history]
        )
        #expect(StartupNotice(report: report) == .recovered(items: 4, playlists: 0, notes: 0, skipped: 0, lost: [.notes, .history]))
    }

    @Test func countsGoToTheMatchingFields() {
        let notice = StartupNotice(report: report(recovered: counts(items: 12, notes: 5, playlists: 2), skipped: counts(items: 3)))
        #expect(notice == .recovered(items: 12, playlists: 2, notes: 5, skipped: 3))
    }

    @Test func nothingRecoveredMeansStartedFresh() {
        #expect(StartupNotice(report: report(recovered: counts(), skipped: counts(items: 9))) == .startedFresh)
    }

    @Test func settingsAloneStillMeanStartedFresh() {
        #expect(StartupNotice(report: report(recovered: counts(settings: 2), skipped: counts(items: 9))) == .startedFresh)
    }
}
