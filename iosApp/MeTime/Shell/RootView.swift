@preconcurrency import MeTimeCore
import SwiftUI

/// Chooses what to show for the current startup phase.
struct RootView: View {
    @Environment(AppModel.self) private var model

    var body: some View {
        content
        #if DEBUG
            .debugResultAlert()
        #endif
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .loading:
            LaunchView()
        case let .repairing(processed, total):
            RepairProgressView(processed: processed, total: total)
        case .migrationFailed:
            MigrationFailedView()
        case .unexpectedError:
            UnexpectedErrorView()
        case let .ready(initialArea, notice):
            ShellView(initialArea: initialArea, notice: notice)
                .id(ObjectIdentifier(model.core))
        }
    }
}

/// Matches the launch screen while the core starts.
private struct LaunchView: View {
    var body: some View {
        Color("LaunchBackground").ignoresSafeArea()
    }
}
