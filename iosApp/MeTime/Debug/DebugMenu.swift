#if DEBUG
@preconcurrency import MeTimeCore
import Observation
import SwiftUI

/// Settings row that opens the debug menu. Compiled only into debug builds (T052).
struct DebugMenuEntry: View {
    var body: some View {
        Section {
            // A push, not a sheet: sheets attached to Form rows don't present reliably.
            NavigationLink(String("Debug menu (debug builds only)")) { DebugMenu() }
                .accessibilityIdentifier("debug_menu_entry")
        }
    }
}

private struct DebugMenu: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var movedClock = DebugOverrides.clockOffsetHours != 0
    @State private var simulated = DebugOverrides.simulatedStartup
    @State private var lastCapture = String("None yet")

    private func loadLastCapture() async {
        do {
            guard let last = try await model.core.capture.lastCapture() else { return }
            lastCapture = String(
                "Source \(last.source), kind \(last.kind), shared from \(last.sharingApp ?? "unknown") "
                    + "(\(last.basis ?? "-")), picture from \(last.pictureStep ?? "none yet")"
            )
        } catch {
            lastCapture = String("Couldn't read: \(Swift.type(of: error))")
        }
    }

    var body: some View {
        Form {
            // First, so UI tests find these rows without scrolling (lists create rows lazily).
            Section(String("Privacy check")) {
                Text(String("Network requests: \(NetworkRecorder.count)"))
                    .accessibilityIdentifier("debug_network_requests")
                Text(String("Diagnostics: \(SentryBridge.shared.wasStartRequested ? "requested" : "not requested")"))
                    .accessibilityIdentifier("debug_diagnostics_state")
                Text(String("Hosts: \(NetworkRecorder.hosts.joined(separator: ","))"))
                    .accessibilityIdentifier("debug_network_hosts")
            }
            Section {
                Toggle(String("Move clock forward 25 hours"), isOn: $movedClock)
                    .onChange(of: movedClock) { _, moved in
                        DebugOverrides.clockOffsetHours = moved ? 25 : 0
                        restart()
                    }
            }
            Section(String("Simulate startup state")) {
                Picker(String("State"), selection: $simulated) {
                    Text(String("None (real startup)")).tag(String?.none)
                    ForEach(DebugOverrides.simulations, id: \.self) { Text($0).tag(String?.some($0)) }
                }
                .pickerStyle(.inline)
                .onChange(of: simulated) { _, value in
                    DebugOverrides.simulatedStartup = value
                    restart()
                }
            }
            // Feature 003 T084 (quickstart scenario 7): what the last share was recognised as;
            // never its link or title.
            Section(String("Last capture")) {
                Text(lastCapture)
                    .accessibilityIdentifier("debug_last_capture")
                    .task { await loadLastCapture() }
            }
            Section(String("Library")) {
                Button(String("Load sample library (10,000 items)")) {
                    restart(reporting: String("Sample library loaded"), then: DebugFiles.copySampleLibrary)
                }
                Button(String("Add sample item")) { addSampleItem() }
                    .accessibilityIdentifier("debug_add_sample_item")
                Button(String("Corrupt library (damage a page range)")) { restart(then: DebugFiles.damagePages) }
                Button(String("Destroy library (overwrite the header)")) { restart(then: DebugFiles.destroyHeader) }
            }
            Section {
                Button(String("Reset debug settings"), role: .destructive) {
                    DebugOverrides.clockOffsetHours = 0
                    DebugOverrides.simulatedStartup = nil
                    restart()
                }
            }
        }
        .navigationTitle(String("Debug menu"))
    }

    /// Adds one item through the core while the Library is open, to check it appears at the top
    /// without moving what's on screen (feature 002 T017, FR-004).
    private func addSampleItem() {
        let core = model.core
        dismiss()
        guard core.isLibraryOpen else {
            DebugResults.shared.show(String("Debug action failed"), String("The library isn’t open."))
            return
        }
        let item = DebugSampleItems.next()
        Task {
            do {
                _ = try await core.items.add(item: item)
            } catch {
                DebugResults.shared.show(String("Debug action failed"), error.localizedDescription)
            }
        }
    }

    /// Restarts the core with `action` applied while it is closed. With a `title`, reports the reopened
    /// library's counts. Damage actions show the app's own repair message instead. Failures are always
    /// reported (Constitution XI).
    private func restart(reporting title: String? = nil, then action: @escaping @Sendable (URL) throws -> Void = { _ in }) {
        guard let root = AppModel.storageRoot else {
            DebugResults.shared.show(String("Debug action failed"), String("The App Group container isn't available"))
            return
        }
        let library = URL(fileURLWithPath: root).appendingPathComponent("library.db")
        let model = model
        dismiss()
        Task {
            let failure = await model.restartCore { try action(library) }
            if let failure {
                DebugResults.shared.show(String("Debug action failed"), failure.localizedDescription)
                return
            }
            guard let title else { return }
            guard model.core.isLibraryOpen else {
                DebugResults.shared.show(String("Debug action failed"), String("The library didn’t open after the change."))
                return
            }
            do {
                let counts = try await model.core.libraryCounts()
                DebugResults.shared.show(
                    title,
                    String(
                        """
                        The library now holds \(Int(counts.items).formatted()) items, \(Int(counts.playlists).formatted()) \
                        playlists and \(Int(counts.notes).formatted()) notes.
                        """
                    )
                )
            } catch {
                DebugResults.shared.show(String("Debug action failed"), error.localizedDescription)
            }
        }
    }
}

/// The latest debug action result, shown over every screen by `debugResultAlert()`.
@MainActor
@Observable
final class DebugResults {
    static let shared = DebugResults()

    struct Message: Identifiable {
        let id = UUID()
        let title: String
        let body: String
    }

    var message: Message?

    func show(_ title: String, _ body: String) {
        message = Message(title: title, body: body)
    }
}

extension View {
    func debugResultAlert() -> some View {
        modifier(DebugResultAlert())
    }
}

private struct DebugResultAlert: ViewModifier {
    @Bindable private var results = DebugResults.shared

    func body(content: Content) -> some View {
        content.alert(
            results.message?.title ?? "",
            isPresented: Binding(get: { results.message != nil }, set: { if !$0 { results.message = nil } }),
            presenting: results.message
        ) { _ in
            Button(String("OK"), role: .cancel) { results.message = nil }
        } message: { message in
            Text(message.body)
        }
    }
}

/// File operations behind the debug menu's library actions.
enum DebugFiles {
    private static let pageSize = 4096

    struct NotBundled: LocalizedError {
        var errorDescription: String? { String("The sample library isn’t bundled. Build the Debug configuration.") }
    }

    static func copySampleLibrary(to library: URL) throws {
        guard let sample = Bundle.main.url(forResource: "sample-library-10k", withExtension: "db") else {
            throw NotBundled()
        }
        // Copy to a temporary file first, so a failed copy leaves the current library untouched.
        let folder = library.deletingLastPathComponent()
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let temp = URL(fileURLWithPath: library.path + ".sample-tmp")
        defer {
            do {
                if FileManager.default.fileExists(atPath: temp.path) { try FileManager.default.removeItem(at: temp) }
            } catch {
                AppModel.log.error("Temp cleanup failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
        try FileManager.default.copyItem(at: sample, to: temp)
        for suffix in ["-wal", "-shm"] {
            let file = URL(fileURLWithPath: library.path + suffix)
            if FileManager.default.fileExists(atPath: file.path) { try FileManager.default.removeItem(at: file) }
        }
        if FileManager.default.fileExists(atPath: library.path) {
            _ = try FileManager.default.replaceItemAt(library, withItemAt: temp)
        } else {
            try FileManager.default.moveItem(at: temp, to: library)
        }
    }

    static func damagePages(of library: URL) throws {
        try overwrite(library) { handle, size in
            let pages = Int(size) / pageSize
            let garbage = Data((0..<pageSize).map { UInt8(truncatingIfNeeded: $0 &* 31 &+ 7) })
            for page in (pages / 2)..<min(pages, pages / 2 + 3) {
                try handle.seek(toOffset: UInt64(page * pageSize))
                try handle.write(contentsOf: garbage)
            }
        }
    }

    static func destroyHeader(of library: URL) throws {
        try overwrite(library) { handle, _ in
            try handle.write(contentsOf: Data(repeating: 0x42, count: 100))
        }
    }

    private static func overwrite(_ library: URL, _ body: (FileHandle, UInt64) throws -> Void) throws {
        let handle = try FileHandle(forUpdating: library)
        defer {
            do {
                try handle.close()
            } catch {
                AppModel.log.error("Close failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
        let size = try handle.seekToEnd()
        try handle.seek(toOffset: 0)
        try body(handle, size)
    }
}
#endif

#if DEBUG
/// Items for "Add sample item": a different kind each time, with a bundled sample picture.
@MainActor
enum DebugSampleItems {
    private struct Sample {
        let kind: ItemKind
        let source: String
        let title: String
        let isMedia: Bool
    }

    private static var counter = 0

    private static let samples = [
        Sample(kind: ItemKindVideo.shared, source: "youtube", title: "Debug sample: a new video", isMedia: true),
        Sample(kind: ItemKindPodcastEpisode.shared, source: "podcast", title: "Debug sample: a new episode", isMedia: true),
        Sample(kind: ItemKindArticle.shared, source: "web", title: "Debug sample: a new article", isMedia: false),
        Sample(kind: ItemKindLink.shared, source: "threads", title: "Debug sample: a new link", isMedia: false)
    ]

    static func next() -> NewItem {
        defer { counter += 1 }
        let sample = samples[counter % samples.count]
        return NewItem(
            kind: sample.kind,
            source: sample.source,
            url: "https://example.com/debug/\(UUID().uuidString.lowercased())",
            title: sample.title,
            thumbnailUrl: String(format: "metime-sample://p%02d", counter % 24 + 1),
            durationSeconds: sample.isMedia ? KotlinLong(value: 540) : nil
        )
    }
}
#endif
