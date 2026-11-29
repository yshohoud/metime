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

    private var requested = false

    /// True while the SDK is running.
    var isStarted: Bool { lock.withLock { running } }

    /// True once the core asked to start, even when this build has no DSN, so the no-network test
    /// catches a start request in builds that couldn't send anything (T154).
    var wasStartRequested: Bool { lock.withLock { requested } }

    func start(config: DiagnosticsConfig) {
        lock.withLock { requested = true }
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
            // Closing never uploads what's queued: turning diagnostics off deletes it instead (T143).
            options.shutdownTimeInterval = 0
            // Only launch and screen-load timings (what the disclosure names). File, network, Core Data
            // and interaction tracing could describe files or requests (T140).
            options.enableFileIOTracing = false
            options.enableNetworkTracking = false
            options.enableNetworkBreadcrumbs = false
            options.enableCoreDataTracing = false
            options.enableUserInteractionTracing = false
            options.enableCaptureFailedRequests = false
            options.beforeSendSpan = { span in
                guard usage, SentryBridge.keptSpanOperations.contains(where: { span.operation.hasPrefix($0) }) else { return nil }
                span.spanDescription = span.spanDescription.map { DiagnosticsScrubber.shared.scrubText(text: $0) }
                return span
            }
            options.beforeSend = { event in
                SentryBridge.filter(event, crash: crash, usage: usage, installId: installId)
            }
        }
    }

    static let keptSpanOperations = ["app.start", "ui.load"]

    func stop() {
        let wasRunning = lock.withLock {
            defer {
                running = false
                requested = false
            }
            return running
        }
        if wasRunning { SentrySDK.close() }
        // Delete events that were queued but not yet sent, and Sentry's own install ID kept in the
        // same folder, so a later opt-in can't be linked to this one (T140, T143). Also after Erase.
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
        event.stripIdentity()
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

private extension Event {
    /// Removes identifiers Sentry adds itself: the device ID and the app's device hash, and binary
    /// paths in threads and loaded images, which contain the install's container ID (T140).
    func stripIdentity() {
        user = nil
        if var contexts = context {
            contexts["device"]?["id"] = nil
            contexts["app"]?["device_app_hash"] = nil
            context = contexts
        }
        threads?.forEach { thread in
            thread.stacktrace?.frames.forEach { $0.package = $0.package.map { ($0 as NSString).lastPathComponent } }
        }
        debugMeta?.forEach { image in
            image.codeFile = image.codeFile.map { ($0 as NSString).lastPathComponent }
        }
    }
}
