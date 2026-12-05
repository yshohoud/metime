@preconcurrency import MeTimeCore
import UIKit

/// The sources' own apps on this device (feature 004, research R3, FR-012). Each probe scheme is
/// listed in `LSApplicationQueriesSchemes` (project.yml); AppDeclarationsTests checks every app
/// the core knows is declared (research R10).
@MainActor
enum ExternalApps {
    /// Whether [app] is installed. Decides whether to offer "Open in <app>", and whether an item
    /// opens in its app when "Open items in their apps" is on (FR-055).
    static func isInstalled(_ app: ExternalApp) -> Bool {
        if let fake = BuildOverrides.fakeInstalledApps { return fake.contains(app.id) }
        guard let probe = URL(string: "\(app.iosProbeScheme)://") else { return false }
        return UIApplication.shared.canOpenURL(probe)
    }

    /// Opens [address] in the app that handles it as a universal link; false when no app does
    /// (never falls back to a browser silently).
    static func open(_ address: String) async -> Bool {
        guard let url = URL(string: address), url.scheme == "https" else { return false }
        return await UIApplication.shared.open(url, options: [.universalLinksOnly: true])
    }
}
