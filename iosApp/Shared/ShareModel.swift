@preconcurrency import MeTimeCore
import Foundation
import os
import UIKit
import UniformTypeIdentifiers

/// The Share Extension's logic (contracts/share-entry.md): reads what the sharing app gave into a
/// `SharePayload`, saves it through `CaptureCore`, and says what to show. Kept apart from the view
/// so it's tested in the app's test bundle.
@MainActor
final class ShareModel {
    /// What the confirmation card says (FR-006).
    enum Message: Equatable {
        case saved, alreadySaved, noLink, unsupportedLink, outOfSpace, storageError

        var isProblem: Bool { self != .saved && self != .alreadySaved }

        var text: String {
            switch self {
            case .saved: String(localized: "Saved to Me Time")
            case .alreadySaved: String(localized: "Item was already in Me Time")
            case .noLink: String(localized: "Me Time can only save links for now. There's no link in what was shared.")
            case .unsupportedLink:
                String(localized: "Me Time can't save this link. It needs to be a web address (starting with https).")
            case .outOfSpace: String(localized: "Not saved. Your device is out of storage. Free up some space and share again.")
            case .storageError: String(localized: "Not saved. Me Time couldn't write to its library. Try sharing again.")
            }
        }

        static func of(_ outcome: CaptureOutcome) -> Message {
            switch onEnum(of: outcome) {
            case .saved, .queued: .saved
            case .alreadySaved: .alreadySaved
            case .noLink: .noLink
            case .unsupportedLink: .unsupportedLink
            case .failed(let failed): failed.reason == .outOfSpace ? .outOfSpace : .storageError
            }
        }
    }

    nonisolated static let log = Logger(subsystem: "com.shohoud.metime", category: "share")

    /// The largest preview picture taken from the sharing app.
    private static let previewMaxBytes = 10 * 1_024 * 1_024

    private let core: CaptureCore?
    private let appGroup: String?
    private let version: String
    /// The first lookup's download, when the extension started one.
    private var lookup: ExtensionLookup?

    init(core: CaptureCore?, appGroup: String?, version: String) {
        self.core = core
        self.appGroup = appGroup
        self.version = version
    }

    /// The extension's own core, in the App Group container; nil when the container is missing.
    static func makeCore(appGroup: String?) -> CaptureCore? {
        guard let appGroup, let root = IosPlatformServicesKt.iosStorageRoot(appGroupId: appGroup) else { return nil }
        let info = Bundle.main.infoDictionary
        let platform = IosPlatformServicesKt.iosPlatformServices(
            root: root,
            version: info?["CFBundleShortVersionString"] as? String ?? "0",
            build: info?["CFBundleVersion"] as? String ?? "0",
            clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
            diagnostics: NoDiagnostics.shared,
            databaseDrivers: NativeDatabaseDriverFactory(),
            lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: true),
            // The Share Extension never needs the Keychain (research R5).
            keychain: nil
        )
        return CaptureCore(platform: platform, testAddresses: testAddresses)
    }

    /// Debug builds: the UI tests' local http server is looked up as it is, as in the app.
    private static var testAddresses: (any TestPictureAddresses)? {
        #if DEBUG
        LocalTestAddresses()
        #else
        nil
        #endif
    }

    /// Saves the share and starts its first lookup in the background. Never throws: every outcome
    /// is a message (Constitution XI); unexpected errors are logged by type.
    func save(_ payload: SharePayload) async -> Message {
        guard let core else { return .storageError }
        let outcome: CaptureOutcome
        do {
            outcome = try await core.capture(payload: payload, deadlineMillis: 700)
        } catch {
            Self.log.error("Saving a share failed: \(String(describing: type(of: error)), privacy: .public)")
            return .storageError
        }
        let message = Message.of(outcome)
        if !message.isProblem { SharedNames.postLibraryChanged() }
        if case .saved(let saved) = onEnum(of: outcome) { await startLookup(itemId: saved.itemId) }
        return message
    }

    /// Lets go of the library once any save still applying is done, waiting at most two seconds:
    /// the extension mustn't hold the library or its lock once it's closed (re-review M3, batch 3
    /// review M2). A save still running then finishes from the inbox when MeTime next opens.
    func finishSaving() async {
        guard let core else { return }
        // A quick first lookup is kept here, while the extension is open (batch 3 re-review); a slow
        // one carries on in the background and wakes the app.
        await lookup?.wait(seconds: 2)
        let closing = Task {
            do {
                try await core.closeAndWait()
            } catch {
                Self.log.error("Closing the library failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
        let limit = Task {
            try await Task.sleep(for: .seconds(2))
            closing.cancel()
        }
        await closing.value
        limit.cancel()
    }

    private func startLookup(itemId: String) async {
        guard let core, let appGroup else { return }
        do {
            guard let request = try await core.backgroundLookupRequest(itemId: itemId) else { return }
            let lookup = ExtensionLookup(core: core, request: request)
            self.lookup = lookup
            try BackgroundLookupSession.start(request, appGroup: appGroup, version: version, delegate: lookup)
        } catch {
            // The app runs the lookup when it next runs; the item is saved either way.
            Self.log.error("Couldn't start the first lookup: \(String(describing: type(of: error)), privacy: .public)")
        }
    }

    /// Reads the shared items into a payload: the web URL, the text, the title, and the sharing
    /// app's preview picture (research.md R6a). Files and non-web URLs are left out.
    static func payload(from items: [NSExtensionItem]) async -> SharePayload {
        var url: String?
        var texts: [String] = []
        var preview: Data?
        let subject = items.lazy.compactMap { $0.attributedTitle?.string }.first
        texts += items.compactMap { $0.attributedContentText?.string }.filter { !$0.isEmpty }
        for provider in items.flatMap({ $0.attachments ?? [] }) {
            if url == nil, let shared = await loadURL(provider), ["http", "https"].contains(shared.scheme?.lowercased()) {
                url = shared.absoluteString
                if preview == nil { preview = await loadPreview(provider) }
            } else if let text = await loadText(provider) {
                texts.append(text)
            }
        }
        let text = texts.isEmpty ? nil : texts.joined(separator: "\n")
        let sharedPreview = preview.map { SharedPreview(title: nil, image: $0.toKotlinByteArray()) }
        return SharePayload(url: url, text: text, subject: subject, reportedApp: nil, preview: sharedPreview)
    }

    private static func loadURL(_ provider: NSItemProvider) async -> URL? {
        guard provider.hasItemConformingToTypeIdentifier(UTType.url.identifier) else { return nil }
        return await withCheckedContinuation { continuation in
            _ = provider.loadObject(ofClass: URL.self) { url, _ in continuation.resume(returning: url) }
        }
    }

    private static func loadText(_ provider: NSItemProvider) async -> String? {
        guard provider.hasItemConformingToTypeIdentifier(UTType.plainText.identifier) else { return nil }
        return await withCheckedContinuation { continuation in
            _ = provider.loadObject(ofClass: String.self) { text, _ in continuation.resume(returning: text) }
        }
    }

    private static func loadPreview(_ provider: NSItemProvider) async -> Data? {
        await withCheckedContinuation { continuation in
            provider.loadPreviewImage(options: nil) { item, _ in
                let data = (item as? UIImage)?.jpegData(compressionQuality: 0.9) ?? (item as? Data)
                continuation.resume(returning: data.flatMap { $0.count <= previewMaxBytes ? $0 : nil })
            }
        }
    }
}

#if DEBUG
/// The UI tests' local server (http to this device), kept as it is by lookups in debug builds.
final class LocalTestAddresses: TestPictureAddresses {
    func allows(address: String) -> Bool {
        address.wholeMatch(of: /http:\/\/(127\.0\.0\.1|localhost)(:[0-9]+)?\/.*/) != nil
    }
}
#endif
