@preconcurrency import MeTimeCore
import Foundation
import Observation
import os

/// Connects Settings to the core (T085): the saved settings, storage usage and their changes.
@MainActor
@Observable
final class SettingsModel {
    // On by default (Constitution III v2.0); the saved values arrive from the core.
    private(set) var crashReports = true
    private(set) var usageDiagnostics = true
    /// Feature 004 (FR-055): items open in their source app instead of in MeTime. Off by default.
    private(set) var openInSourceApp = false
    /// Nil until the first total arrives.
    private(set) var storageBytes: Int64?
    /// The privacy disclosure being shown, if any. Presented from the Form itself: sheets attached
    /// inside a Form section don't present reliably.
    var disclosure: Disclosure?
    /// Set when a choice couldn't be saved; Settings says so (FR-026, T144).
    var saveFailed = false

    private static let log = Logger(subsystem: "com.shohoud.metime", category: "settings")

    init(storageBytes: Int64? = nil) {
        self.storageBytes = storageBytes
    }

    /// Follows the saved settings until the view goes away.
    func observeSettings(of core: AppCore) async {
        guard core.isLibraryOpen else { return }
        for await settings in core.settings.current {
            crashReports = settings.crashReports.enabled
            usageDiagnostics = settings.usageDiagnostics.enabled
            openInSourceApp = settings.openInSourceApp
        }
    }

    /// Counts storage each time Settings opens, so the number is current (research.md R12).
    func countStorage(of core: AppCore) async {
        for await usage in core.storage.usage() {
            storageBytes = usage.totalBytes
        }
    }

    /// Saves a privacy choice. The toggles show the saved value, so a failed write leaves them as
    /// they were (FR-018). `consentedAt` is when the user confirmed the disclosure.
    func setCrashReports(_ enabled: Bool, consentedAt: Date?, core: AppCore) async {
        guard core.isLibraryOpen else { return }
        // Kotlin's Instant is immutable, so handing it to the core's thread is safe.
        nonisolated(unsafe) let instant = consentedAt.map(Self.instant)
        do {
            try await core.settings.setCrashReports(enabled: enabled, consentedAt: instant)
        } catch {
            Self.log.error("Couldn't save crash reports: \(String(describing: type(of: error)), privacy: .public)")
            saveFailed = true
        }
    }

    func setUsageDiagnostics(_ enabled: Bool, consentedAt: Date?, core: AppCore) async {
        guard core.isLibraryOpen else { return }
        nonisolated(unsafe) let instant = consentedAt.map(Self.instant)
        do {
            try await core.settings.setUsageDiagnostics(enabled: enabled, consentedAt: instant)
        } catch {
            Self.log.error("Couldn't save usage diagnostics: \(String(describing: type(of: error)), privacy: .public)")
            saveFailed = true
        }
    }

    func setOpenInSourceApp(_ enabled: Bool, core: AppCore) async {
        guard core.isLibraryOpen else { return }
        do {
            try await core.settings.setOpenInSourceApp(enabled: enabled)
        } catch {
            Self.log.error("Couldn't save opening items: \(String(describing: type(of: error)), privacy: .public)")
            saveFailed = true
        }
    }

    private static func instant(_ date: Date) -> KotlinInstant {
        KotlinInstant.companion.fromEpochMilliseconds(epochMilliseconds: Int64(date.timeIntervalSince1970 * 1_000))
    }
}
