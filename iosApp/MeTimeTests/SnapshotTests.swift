import SnapshotTesting
import SwiftUI
import Testing
import UIKit
@testable import MeTime

/// T057: every screen in light, dark, the largest accessibility text size, right-to-left, and on
/// iPhone and iPad. Reference images live in `__Snapshots__/`; a visual change fails until it is
/// re-recorded (set `SNAPSHOT_TESTING_RECORD=all`) and reviewed.
@MainActor
@Suite(.serialized)
struct SnapshotTests {
    struct Variant: CustomStringConvertible, @unchecked Sendable {
        let name: String
        let device: ViewImageConfig
        let style: UIUserInterfaceStyle
        let size: UIContentSizeCategory
        let direction: UITraitEnvironmentLayoutDirection

        var description: String { name }

        var traits: UITraitCollection {
            UITraitCollection { traits in
                traits.userInterfaceStyle = style
                traits.preferredContentSizeCategory = size
                traits.layoutDirection = direction
            }
        }
    }

    nonisolated static let variants: [Variant] = [
        Variant(name: "iphone-light", device: .iPhone13, style: .light, size: .large, direction: .leftToRight),
        Variant(name: "iphone-dark", device: .iPhone13, style: .dark, size: .large, direction: .leftToRight),
        Variant(name: "iphone-ax5", device: .iPhone13, style: .light, size: .accessibilityExtraExtraExtraLarge, direction: .leftToRight),
        Variant(name: "iphone-rtl", device: .iPhone13, style: .light, size: .large, direction: .rightToLeft),
        Variant(name: "ipad-light", device: .iPadPro11, style: .light, size: .large, direction: .leftToRight),
        Variant(name: "ipad-dark", device: .iPadPro11, style: .dark, size: .large, direction: .leftToRight)
    ]

    static let screens: [(String, @MainActor @Sendable () -> AnyView)] = [
        ("library", { AnyView(LibraryEmptyState()) }),
        ("library-low-storage", { AnyView(VStack(spacing: 0) { LowStorageBanner {}; LibraryEmptyState() }) }),
        ("playlists", { AnyView(PlaylistsEmptyState()) }),
        ("insights", { AnyView(InsightsEmptyState()) }),
        ("settings", {
            AnyView(SettingsView(model: SettingsModel(storageBytes: 48_300_000), followsCore: false).environment(AppModel()))
        }),
        ("repairing", { AnyView(RepairProgressView(processed: 1_200, total: 4_000)) }),
        ("migration-failed", { AnyView(MigrationFailedView()) }),
        ("could-not-start", { AnyView(UnexpectedErrorView {}) }),
        ("needs-space", { AnyView(RepairNeedsSpaceView(neededBytes: 120 * 1_024 * 1_024) {}) })
    ]

    /// References are recorded on CI's iPhone 17 simulator, the one place they're compared: other
    /// machines render text a little differently. CI sets METIME_SNAPSHOTS=1 (via TEST_RUNNER_); set
    /// it locally to compare anyway. Re-record by running the iOS workflow with record_snapshots.
    nonisolated static var isReferenceHost: Bool {
        let env = ProcessInfo.processInfo.environment
        return env["METIME_SNAPSHOTS"] == "1" && (env["SIMULATOR_MODEL_IDENTIFIER"]?.hasPrefix("iPhone") ?? false)
    }

    @Test(.enabled(if: isReferenceHost, "snapshots are compared on the iPhone simulator only"), arguments: variants)
    func everyScreen(_ variant: Variant) {
        for (name, make) in Self.screens {
            let view = make()
                .meTimeTheme()
                // Entrance motion would capture a half-faded frame.
                .environment(\.entranceMotionEnabled, false)
                .environment(\.layoutDirection, variant.direction == .rightToLeft ? .rightToLeft : .leftToRight)
            let controller = UIHostingController(rootView: view)
            assertSnapshot(
                of: controller,
                as: .image(on: variant.device, precision: 0.99, perceptualPrecision: 0.98, traits: variant.traits),
                named: "\(name)-\(variant.name)"
            )
        }
    }
}
