@preconcurrency import MeTimeCore
import SwiftUI
import UIKit

/// Which export to run.
enum ExportKind: String, Identifiable {
    /// The whole library (FR-020).
    case library
    /// "Export what can be read" after a failed migration or a repair (FR-010, T100).
    case salvage
    var id: String { rawValue }
}

/// Runs an export and shows its progress, then the share sheet with the finished file (T099,
/// FR-020, FR-021). Closing the sheet cancels the export, which deletes the unfinished file.
struct ExportSheet: View {
    let kind: ExportKind
    let onDone: () -> Void

    @Environment(AppModel.self) private var app
    @State private var written = 0
    @State private var total = 0
    @State private var finished: URL?
    @State private var skipped = 0
    @State private var acknowledged = false
    @State private var failure: ExportFailure?

    var body: some View {
        NavigationStack {
            Group {
                if finished != nil, skipped > 0, !acknowledged {
                    // Salvage: say what couldn't be included before sharing (T147).
                    VStack(alignment: .leading, spacing: 12) {
                        Text(String(localized: "\(skipped) entries couldn’t be read or included. Everything else is in the file."))
                        Button(String(localized: "Share")) { acknowledged = true }
                            .buttonStyle(.borderedProminent)
                            .accessibilityIdentifier("button_export_share")
                    }
                    .padding()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .accessibilityIdentifier("dialog_export_skipped")
                } else if let finished {
                    ActivityView(url: finished, onComplete: onDone)
                        .accessibilityIdentifier("sheet_share")
                } else if let failure {
                    failed(failure)
                } else {
                    progress
                }
            }
            .navigationTitle(finished == nil ? String(localized: "Exporting your library") : "")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if finished == nil {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(failure == nil ? String(localized: "Cancel") : String(localized: "OK"), action: onDone)
                            .accessibilityIdentifier("button_export_cancel")
                    }
                }
            }
        }
        .presentationDetents([.medium, .large])
        .interactiveDismissDisabled(finished == nil && failure == nil)
        .task { await run() }
    }

    private var progress: some View {
        VStack(spacing: 12) {
            if total > 0 {
                ProgressView(value: Double(written), total: Double(total))
                Text(String(localized: "\(written) of \(total) items"))
                    .font(.subheadline)
                    .foregroundStyle(.readableSecondary)
            } else {
                ProgressView()
                Text(String(localized: "Getting ready…")).font(.subheadline).foregroundStyle(.readableSecondary)
            }
        }
        .padding()
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier("dialog_export")
    }

    private func failed(_ failure: ExportFailure) -> some View {
        let message =
            switch failure {
            case .notEnoughSpace: String(localized: "There isn’t enough free space on your device. Free up some space and try again.")
            case .libraryUnreadable: String(localized: "Your library couldn’t be read, so nothing was exported.")
            default: String(localized: "Something went wrong while writing the file. Nothing was saved. Try again.")
            }
        return VStack(alignment: .leading, spacing: 8) {
            Text(String(localized: "Export didn’t finish")).font(.headline)
            Text(message)
        }
        .padding()
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityIdentifier("dialog_export_failed")
    }

    private func run() async {
        let core = app.core
        let updates = kind == .salvage ? core.export.salvageExport() : core.export.export()
        for await update in updates {
            switch onEnum(of: update) {
            case .writing(let writing):
                written = Int(writing.itemsWritten)
                total = Int(writing.totalItems)
            case .completed(let completed):
                skipped = Int(completed.skipped)
                finished = URL(fileURLWithPath: completed.path)
            case .failed(let failed):
                failure = failed.reason
            }
        }
    }
}

/// The system share sheet for one file.
struct ActivityView: UIViewControllerRepresentable {
    let url: URL
    let onComplete: () -> Void

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in onComplete() }
        return controller
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
