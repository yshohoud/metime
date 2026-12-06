import Foundation
import MeTimeCore
import Testing
@testable import MeTime

/// Feature 003 T005, CLEANUP.md: the library lives in the App Group container the Share Extension
/// also opens. A missing container is a visible startup failure, never a silent fallback to a folder
/// the extension can't see; and development builds never share a release build's container.
@MainActor
struct AppGroupTests {
    @Test func aMissingAppGroupContainerGivesNoStorageRoot() {
        #expect(IosPlatformServicesKt.iosStorageRoot(appGroupId: "group.invalid.metime.tests") == nil)
    }

    @Test func theAppsOwnAppGroupContainerIsAvailable() throws {
        let root = try #require(AppModel.storageRoot)
        #expect(root.hasSuffix("/metime"))
    }

    @Test func aMissingContainerMakesOpeningTheLibraryFail() async throws {
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: FileManager.default.temporaryDirectory.appendingPathComponent("app-group-test-\(UUID())").path,
            version: "0",
            build: "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
            diagnostics: NoDiagnostics.shared,
            databaseDrivers: MissingAppGroupDriverFactory(),
            lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: true),
            keychain: nil
        )
        let core = AppCore(platform: platform, schema: DefaultLibrarySchema.shared)
        defer { core.close() }
        do {
            _ = try await core.start()
            Issue.record("Opening the library must fail without the App Group container")
        } catch {
            // Expected: startup reports the failure, so the app shows "MeTime couldn't start".
        }
    }

    @Test func debugBuildsHaveTheirOwnAppGroupAndBundleId() {
        // Tests run against the Debug configuration (Config/MeTime.xcconfig), so a development build
        // installs beside a release build and never opens its library.
        #expect(AppModel.appGroupId == "group.com.shohoud.metime.debug")
        #expect(Bundle.main.bundleIdentifier == "com.shohoud.metime.debug")
    }
}
