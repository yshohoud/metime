#if DEBUG
import SwiftUI

/// Settings row that opens the debug menu. Compiled only into debug builds (T052).
struct DebugMenuEntry: View {
    @State private var isPresented = false

    var body: some View {
        Section {
            Button(String("Debug menu")) { isPresented = true }
                .accessibilityIdentifier("debug_menu_entry")
        } footer: {
            Text(String("Debug builds only"))
        }
        .sheet(isPresented: $isPresented) { DebugMenu() }
    }
}

private struct DebugMenu: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var movedClock = DebugOverrides.clockOffsetHours != 0
    @State private var simulated = DebugOverrides.simulatedStartup

    var body: some View {
        NavigationStack {
            Form {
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
                Section(String("Library")) {
                    Button(String("Load sample library (10,000 items)")) { restart(then: DebugFiles.copySampleLibrary) }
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
            .toolbar { Button(String("Done")) { dismiss() } }
        }
    }

    private func restart(then action: @escaping (URL) -> Void = { _ in }) {
        let library = URL(fileURLWithPath: AppModel.storageRoot).appendingPathComponent("library.db")
        dismiss()
        Task { await model.restartCore { action(library) } }
    }
}

/// File operations behind the debug menu's library actions.
enum DebugFiles {
    private static let pageSize = 4096

    static func copySampleLibrary(to library: URL) {
        guard let sample = Bundle.main.url(forResource: "sample-library-10k", withExtension: "db") else {
            AppModel.log.error("The sample library isn't bundled; build the Debug configuration")
            return
        }
        do {
            let folder = library.deletingLastPathComponent()
            try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
            for suffix in ["", "-wal", "-shm"] {
                let file = URL(fileURLWithPath: library.path + suffix)
                if FileManager.default.fileExists(atPath: file.path) { try FileManager.default.removeItem(at: file) }
            }
            try FileManager.default.copyItem(at: sample, to: library)
        } catch {
            AppModel.log.error("Couldn't load the sample library: \(error.localizedDescription, privacy: .public)")
        }
    }

    static func damagePages(of library: URL) {
        overwrite(library) { handle, size in
            let pages = Int(size) / pageSize
            let garbage = Data((0..<pageSize).map { UInt8(truncatingIfNeeded: $0 &* 31 &+ 7) })
            for page in (pages / 2)..<min(pages, pages / 2 + 3) {
                try handle.seek(toOffset: UInt64(page * pageSize))
                try handle.write(contentsOf: garbage)
            }
        }
    }

    static func destroyHeader(of library: URL) {
        overwrite(library) { handle, _ in
            try handle.write(contentsOf: Data(repeating: 0x42, count: 100))
        }
    }

    private static func overwrite(_ library: URL, _ body: (FileHandle, UInt64) throws -> Void) {
        do {
            let handle = try FileHandle(forUpdating: library)
            defer {
                do {
                    try handle.close()
                } catch {
                    AppModel.log.error("Close failed: \(error.localizedDescription, privacy: .public)")
                }
            }
            let size = try handle.seekToEnd()
            try handle.seek(toOffset: 0)
            try body(handle, size)
        } catch {
            AppModel.log.error("Debug file action failed: \(error.localizedDescription, privacy: .public)")
        }
    }
}
#endif
