@preconcurrency import MeTimeCore
import SwiftUI

/// Chooses what to show for the current startup phase.
struct RootView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.scenePhase) private var scenePhase
    @State private var returns = ReturnTracker()

    var body: some View {
        @Bindable var model = model
        content
            .alert(String(localized: "Erase didn’t finish"), isPresented: $model.eraseFailed) {
                Button(String(localized: "OK"), role: .cancel) {}
            } message: {
                Text(String(localized: "Me Time couldn’t finish erasing. It will finish the next time you open the app."))
            }
            .onChange(of: model.phase, initial: true) { _, phase in
                switch phase {
                case .loading, .ready: break
                case .repairing, .migrationFailed, .unexpectedError, .repairNeedsSpace: model.splash.end()
                }
            }
            // "Try opening MeTime again" (T136): coming back after a failed start retries it.
            .onChange(of: scenePhase) { _, phase in
                guard returns.phaseChanged(to: phase) else { return }
                switch model.phase {
                case .unexpectedError, .repairNeedsSpace:
                    Task { await model.restartCore() }
                default:
                    break
                }
            }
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
            UnexpectedErrorView { Task { await model.restartCore() } }
        case let .repairNeedsSpace(neededBytes):
            RepairNeedsSpaceView(neededBytes: neededBytes) { Task { await model.restartCore() } }
        case .ready where model.splash.isHolding:
            LaunchView().task { await model.splash.wait() }
        case let .ready(initialArea, notice):
            ShellView(initialArea: initialArea, notice: notice)
                .id(ObjectIdentifier(model.core))
        }
    }
}

/// Matches the launch screen while the core starts, and for a moment after (`SplashHold`).
private struct LaunchView: View {
    var body: some View {
        ZStack {
            Color("LaunchBackground")
            Image("LaunchPicture").accessibilityHidden(true)
        }
        .ignoresSafeArea()
    }
}
