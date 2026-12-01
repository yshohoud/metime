import Foundation

/// Names the app and its Share Extension agree on (feature 003, research.md R7, R11).
enum SharedNames {
    /// Posted by the extension after it saved, so the running app refreshes the Library.
    static let libraryChanged = "app.metime.library-changed"
    /// The background download session both processes use for the first details lookup.
    static let backgroundSession = "app.metime.details-lookup.background"
    /// The background refresh task that runs due lookups.
    static let refreshTask = "app.metime.details-lookup"

    static var appGroupId: String? {
        (Bundle.main.object(forInfoDictionaryKey: "MeTimeAppGroup") as? String).flatMap { $0.isEmpty ? nil : $0 }
    }

    /// Runs `handler` on the main actor each time any process posts `libraryChanged` (research.md
    /// R11). A Darwin notification carries no data and its callback can't capture context, so
    /// handlers are kept here.
    @MainActor
    static func observeLibraryChanged(_ handler: @escaping @MainActor () async -> Void) {
        if LibraryChangedHandlers.all.isEmpty {
            CFNotificationCenterAddObserver(
                CFNotificationCenterGetDarwinNotifyCenter(),
                nil,
                { _, _, _, _, _ in
                    Task { @MainActor in
                        for handler in LibraryChangedHandlers.all { await handler() }
                    }
                },
                libraryChanged as CFString,
                nil,
                .deliverImmediately
            )
        }
        LibraryChangedHandlers.all.append(handler)
    }

    /// Tells the other process the library changed (a Darwin notification carries no data).
    static func postLibraryChanged() {
        CFNotificationCenterPostNotification(
            CFNotificationCenterGetDarwinNotifyCenter(),
            CFNotificationName(libraryChanged as CFString),
            nil,
            nil,
            true
        )
    }
}

@MainActor
private enum LibraryChangedHandlers {
    static var all: [@MainActor () async -> Void] = []
}
