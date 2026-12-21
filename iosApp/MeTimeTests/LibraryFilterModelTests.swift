@preconcurrency import MeTimeCore
import Foundation
import Testing
@testable import MeTime

/// The Library's filters while reads are under way (feature 002, FR-020).
@MainActor
struct LibraryFilterModelTests {
    /// A started core whose library holds one article, and the Library's model with it loaded.
    private func open() async throws -> (AppCore, LibraryFeedModel) {
        let root = FileManager.default.temporaryDirectory.appendingPathComponent("filters-\(UUID())").path
        let core = AppCore(
            platform: IosPlatformServicesKt.iosPlatformServices(
                root: root,
                version: "0",
                build: "0",
                clock: IosPlatformServicesKt.offsetSystemClock(offsetMillis: 0),
                diagnostics: NoDiagnostics.shared,
                databaseDrivers: NativeDatabaseDriverFactory(),
                lookup: LookupPlatform(pictures: ImageIOPictureProcessor(), hasSystemLinkPreview: false),
                keychain: nil
            ),
            schema: DefaultLibrarySchema.shared
        )
        _ = try await core.start()
        _ = try await core.items.add(item: NewItem(
            kind: ItemKindArticle.shared, source: "web", url: "https://example.com/a", title: "An article",
            thumbnailUrl: nil, durationSeconds: nil
        ))
        let model = LibraryFeedModel(feed: core.libraryFeed)
        await model.loadFirst()
        return (core, model)
    }

    @Test func clearingAFilterThatMatchedNothingNeverLooksLikeAnEmptyLibrary() async throws {
        let (core, model) = try await open()
        defer { core.close() }
        model.show(LibraryFilter.companion.NONE.toggling(type: .video))
        await model.showing?.value
        #expect(model.nothingMatches)

        model.show(LibraryFilter.companion.NONE)
        // Before the read: still the filtered answer, with the filters on screen.
        #expect(!model.isEmptyLibrary)
        #expect(model.showsFilters)
        await model.showing?.value
        #expect(model.items.count == 1)
        #expect(!model.nothingMatches)
    }

    /// A window among the unknown lengths is below every known one, whenever its item was saved, so a
    /// reload must reach it and not stop at another window's older item of known length.
    @Test func reloadingReachesTheWindowAmongTheUnknownLengths() async throws {
        let (core, model) = try await open()
        defer { core.close() }
        for number in 0..<70 {
            _ = try await core.items.add(item: NewItem(
                kind: ItemKindVideo.shared, source: "youtube", url: "https://example.com/\(number)",
                title: "Video \(number)", thumbnailUrl: nil, durationSeconds: 60
            ))
        }
        for number in 70..<200 {
            _ = try await core.items.add(item: NewItem(
                kind: ItemKindVideo.shared, source: "youtube", url: "https://example.com/\(number)",
                title: "Video \(number)", thumbnailUrl: nil, durationSeconds: nil
            ))
        }
        model.show(LibraryFilter.companion.NONE.toggling(length: .under10Min))
        await model.showing?.value
        // 70 known, then 130 unknown and the article.
        while model.items.count < 201, let last = model.items.last {
            let before = model.items.count
            await model.loadMore(after: last)
            try #require(model.items.count > before)
        }
        let deep = model.items[180].id
        model.setTop(model.items[69].listKey, window: UUID())
        model.setTop(model.items[180].listKey, window: UUID())
        await model.reload()
        #expect(model.items.contains { $0.id == deep })
    }

    /// Each choice stops the read before it, which must neither fill the list nor show an error.
    @Test func quickChoicesEndWithTheLastOne() async throws {
        let (core, model) = try await open()
        defer { core.close() }
        let video = LibraryFilter.companion.NONE.toggling(type: .video)
        let article = LibraryFilter.companion.NONE.toggling(type: .article)
        var reads: [Task<Void, Never>] = []
        for filter in [article, video, article] {
            model.show(filter)
            if let read = model.showing { reads.append(read) }
        }
        for read in reads { await read.value }
        #expect(model.filter == article)
        #expect(model.items.count == 1)
        #expect(model.error == nil)
    }
}
