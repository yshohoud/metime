@preconcurrency import MeTimeCore
import Foundation
import Testing
@testable import MeTime

/// T072 (US3, research.md R11): a share saved by another process (here a second `CaptureCore` on
/// the same library, as the Share Extension) followed by the `app.metime.library-changed` Darwin
/// notification shows up in the open Library without a refresh.
@MainActor
struct LibraryChangedNotificationTests {
    @Test func aShareSavedElsewhereAppearsInTheOpenLibrary() async throws {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("changed-\(UUID())").path
        func platform() -> PlatformServices {
            IosPlatformServicesKt.iosPlatformServices(
                root: root,
                version: "0",
                build: "0",
                clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
                diagnostics: NoDiagnostics.shared,
                databaseDrivers: NativeDatabaseDriverFactory(),
                lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: false),
                keychain: nil
            )
        }
        let app = AppCore(platform: platform(), schema: DefaultLibrarySchema.shared)
        _ = try await app.start()
        defer { app.close() }
        let model = LibraryFeedModel(feed: app.libraryFeed)
        await model.loadFirst()
        #expect(model.items.isEmpty)
        let watching = Task { await model.watchChanges() }
        defer { watching.cancel() }
        // What the app registers at launch (AppModel.observeLibraryChangedElsewhere). Handlers stay
        // registered for the process; once this core is closed this one does nothing.
        SharedNames.observeLibraryChanged {
            do {
                try await app.libraryChangedElsewhere()
            } catch {
                Issue.record(error)
            }
        }

        // The "extension": its own core and connection on the same library.
        let extensionCore = CaptureCore(platform: platform(), testAddresses: nil)
        _ = try await extensionCore.capture(
            payload: SharePayload(
                url: "https://example.com/elsewhere", text: nil, subject: "Shared elsewhere", reportedApp: nil, preview: nil
            ),
            deadlineMillis: 2_000
        )
        try await extensionCore.closeAndWait()
        SharedNames.postLibraryChanged()

        for _ in 0..<100 where model.items.isEmpty { try await Task.sleep(for: .milliseconds(50)) }
        #expect(model.items.first?.title == "Shared elsewhere")
    }
}
