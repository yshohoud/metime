@testable import MeTime
import Nuke
import XCTest

/// T021 (erase part): a picture still downloading when Erase starts never lands in the cache
/// (FR-009a). Runs in the app process, so it uses the app's real pipeline settings.
@MainActor
final class PicturesTests: XCTestCase {
    func testShuttingDownBeforeEraseLeavesNoPictureBehind() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        let request = try XCTUnwrap(Pictures.request(server.base + "/slow/1.jpg"))
        let download = Task { try? await pipeline.image(for: request) }
        for _ in 0..<50 where server.requests.isEmpty {
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertFalse(server.requests.isEmpty, "the download started")

        // What AppModel.eraseAll does, then what the core's erase does to the folder.
        Pictures.shutDown(pipeline)
        try? FileManager.default.removeItem(at: directory)
        try await Task.sleep(for: .seconds(5))
        _ = await download.value

        let left = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        XCTAssertEqual(left, [], "nothing written after the erase")
    }

    func testOversizedResponsesAreRefused() async throws {
        let server = try LocalPictureServer()
        defer { server.stop() }
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        let request = try XCTUnwrap(Pictures.request(server.base + "/big/1.jpg"))
        do {
            _ = try await pipeline.image(for: request)
            XCTFail("a 6 MB picture should be refused")
        } catch {
            // Expected: over the 5 MB limit.
        }
        Pictures.shutDown(pipeline)
    }
}
