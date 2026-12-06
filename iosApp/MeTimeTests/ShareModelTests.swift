@preconcurrency import MeTimeCore
import Foundation
import Testing
import UIKit
import UniformTypeIdentifiers
@testable import MeTime

/// Feature 003 T034: the Share Extension's model reads what was shared, saves it through
/// `CaptureCore` and says the right thing (contracts/share-entry.md).
@MainActor
struct ShareModelTests {
    private func temporaryRoot() -> String {
        FileManager.default.temporaryDirectory.appendingPathComponent("share-model-\(UUID())").path
    }

    private func platform(_ root: String) -> PlatformServices {
        IosPlatformServicesKt.iosPlatformServices(
            root: root,
            version: "0",
            build: "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
            diagnostics: NoDiagnostics.shared,
            databaseDrivers: NativeDatabaseDriverFactory(),
            lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: true),
            keychain: nil
        )
    }

    /// A library created and closed by the app, as on a phone where MeTime has been opened before.
    private func appLibrary(_ root: String) async throws {
        let app = AppCore(platform: platform(root), schema: DefaultLibrarySchema.shared)
        _ = try await app.start()
        app.close()
    }

    private func item(url: URL? = nil, text: String? = nil, title: String? = nil) -> NSExtensionItem {
        let item = NSExtensionItem()
        var providers: [NSItemProvider] = []
        if let url { providers.append(NSItemProvider(object: url as NSURL)) }
        if let text { providers.append(NSItemProvider(object: text as NSString)) }
        item.attachments = providers
        item.attributedTitle = title.map { NSAttributedString(string: $0) }
        return item
    }

    private func link(_ url: String) -> SharePayload {
        SharePayload(url: url, text: nil, subject: nil, reportedApp: nil, preview: nil)
    }

    private func text(_ text: String) -> SharePayload {
        SharePayload(url: nil, text: text, subject: nil, reportedApp: nil, preview: nil)
    }

    @Test func aWebLinkTextAndTitleBecomeThePayload() async {
        let payload = await ShareModel.payload(
            from: [item(url: URL(string: "https://example.com/a")!, text: "Watch this", title: "A title")]
        )
        #expect(payload.url == "https://example.com/a")
        #expect(payload.text == "Watch this")
        #expect(payload.subject == "A title")
    }

    @Test func fileURLsAreLeftOut() async {
        let payload = await ShareModel.payload(from: [item(url: URL(fileURLWithPath: "/private/var/mobile/a.pdf"))])
        #expect(payload.url == nil)
    }

    @Test func savingIntoTheAppsLibrary() async throws {
        let root = temporaryRoot()
        try await appLibrary(root)
        let core = CaptureCore(platform: platform(root), testAddresses: nil)
        defer { core.close() }
        let model = ShareModel(core: core, appGroup: nil, version: "0")
        #expect(await model.save(link("https://example.com/a")) == .saved)
        #expect(await model.save(link("https://example.com/a")) == .alreadySaved)
        #expect(await model.save(text("no link")) == .noLink)
        #expect(await model.save(text("ftp://a.example/f")) == .unsupportedLink)
        await model.finishSaving()
    }

    @Test func withoutTheAppGroupNothingIsSavedAndTheUserIsTold() async {
        let model = ShareModel(core: nil, appGroup: nil, version: "0")
        #expect(await model.save(SharePayload(url: "https://example.com/a", text: nil, subject: nil, reportedApp: nil, preview: nil))
            == .storageError)
    }

    @Test func everyMessageHasItsText() {
        let all: [ShareModel.Message] = [.saved, .alreadySaved, .noLink, .unsupportedLink, .outOfSpace, .storageError]
        #expect(Set(all.map(\.text)).count == all.count)
        #expect(ShareModel.Message.saved.text == "Saved to Me Time")
        #expect(ShareModel.Message.alreadySaved.text == "Item was already in Me Time")
        #expect(!ShareModel.Message.saved.isProblem && ShareModel.Message.noLink.isProblem)
    }
}
