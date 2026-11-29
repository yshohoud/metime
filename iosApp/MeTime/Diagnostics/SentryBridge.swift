@preconcurrency import MeTimeCore
import Foundation
import os
import Sentry

/// Opt-in crash reports and usage diagnostics through Sentry (T078, research.md R11). The SDK runs
/// only between `start` and `stop`; with both settings off it is never initialized (SC-008). Every
/// event is filtered to what the user agreed to and scrubbed before sending (FR-025).
final class SentryBridge: DiagnosticsBridge, @unchecked Sendable {
    /// One per process: restarting the core mustn't start a second SDK.
    static let shared = SentryBridge(dsn: Bundle.main.object(forInfoDictionaryKey: "MeTimeSentryDSN") as? String ?? "")

    private let dsn: String
    private let lock = NSLock()
    private var running = false
    private static let log = Logger(subsystem: "com.shohoud.metime", category: "diagnostics")

    /// Where Sentry queues unsent events; deleted by `stop`.
    private static let cacheDirectory: URL? =
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?.appendingPathComponent("sentry")

    init(dsn: String) {
        self.dsn = dsn.trimmingCharacters(in: .whitespaces)
    }

    /// True while the SDK is running (used by the no-network test, T076).
    var isStarted: Bool { lock.withLock { running } }

    func start(config: DiagnosticsConfig) {
        guard !dsn.isEmpty else { return }
        let crash = config.crashReports
        let usage = config.usageDiagnostics
        let installId = config.installId
        lock.withLock {
            // Crash handlers are set at start, so a change of choice means a fresh start.
            if running { SentrySDK.close() }
            running = true
        }
        SentrySDK.start { options in
            options.dsn = self.dsn
            if let cache = Self.cacheDirectory { options.cacheDirectoryPath = cache.path }
            options.sendDefaultPii = false
            options.enableCrashHandler = crash
            options.enableAppHangTracking = crash
            options.tracesSampleRate = usage ? 0.2 : nil
            options.enableAutoSessionTracking = false
            options.attachScreenshot = false
            options.attachViewHierarchy = false
            // Breadcrumbs from the system and the UI can carry content; none are collected.
            options.maxBreadcrumbs = 0
            options.beforeSend = { event in
                SentryBridge.filter(event, crash: crash, usage: usage, installId: installId)
            }
        }
    }

    func stop() {
        let wasRunning = lock.withLock {
            defer { running = false }
            return running
        }
        guard wasRunning else { return }
        SentrySDK.close()
        // Delete events that were queued but not yet sent.
        if let outbox = Self.cacheDirectory {
            do {
                if FileManager.default.fileExists(atPath: outbox.path) {
                    try FileManager.default.removeItem(at: outbox)
                }
            } catch let error as CocoaError {
                Self.log.error("Couldn't delete queued diagnostics: \(error.code.rawValue, privacy: .public)")
            } catch {
                Self.log.error("Couldn't delete queued diagnostics: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }

    private static func filter(_ event: Event, crash: Bool, usage: Bool, installId: String) -> Event? {
        let crashed = event.level == .fatal ||
            event.exceptions?.contains { $0.mechanism?.handled?.boolValue == false } == true
        guard crashed ? crash : usage else { return nil }
        let clean = DiagnosticsScrubber.shared.scrub(event: event.diagnosticEvent)
        event.apply(clean)
        // The random install ID is added after scrubbing (it looks like an ID, which the scrubber removes).
        var tags = event.tags ?? [:]
        tags["install_id"] = installId
        event.tags = tags
        return event
    }
}

private extension Event {
    var diagnosticEvent: DiagnosticEvent {
        DiagnosticEvent(
            message: message?.formatted,
            exceptions: (exceptions ?? []).map { exception in
                DiagnosticEvent.Exception(
                    type: exception.type ?? "",
                    value: exception.value ?? "",
                    frames: (exception.stacktrace?.frames ?? []).map {
                        DiagnosticEvent.Frame(function: $0.function ?? "", fileName: $0.fileName, absolutePath: $0.package)
                    }
                )
            },
            breadcrumbs: (breadcrumbs ?? []).map { $0.message ?? "" },
            tags: tags ?? [:],
            extras: (extra ?? [:]).mapValues { String(describing: $0) },
            userId: user?.userId,
            ipAddress: user?.ipAddress,
            device: nil
        )
    }

    func apply(_ clean: DiagnosticEvent) {
        message = clean.message.map { SentryMessage(formatted: $0) }
        for (target, scrubbed) in zip(exceptions ?? [], clean.exceptions) {
            target.value = scrubbed.value
            // The package is the binary's full path on the device; keep only its name.
            target.stacktrace?.frames.forEach { $0.package = $0.package.map { ($0 as NSString).lastPathComponent } }
        }
        breadcrumbs = nil
        tags = clean.tags
        extra = clean.extras
        user = nil
        request = nil
        serverName = nil
    }
}
