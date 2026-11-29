@testable import MeTime
import Nuke
import XCTest

/// T021 (pipeline part, FR-009a, FR-018): the limits, thumbnails and erase behaviour of the app's
/// real picture pipeline. Runs in the app process with the picture tests' local server.
@MainActor
final class PicturesTests: XCTestCase {
    // swiftlint:disable:next implicitly_unwrapped_optional
    private var server: LocalPictureServer!
    private let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)

    override func setUp() async throws {
        server = try LocalPictureServer()
    }

    override func tearDown() async throws {
        server.stop()
        if FileManager.default.fileExists(atPath: directory.path) {
            try FileManager.default.removeItem(at: directory)
        }
    }

    private func isOverTheLimit(_ error: Error) -> Bool {
        if case .dataLoadingFailed(let underlying) = error as? ImagePipeline.Error {
            return (underlying as? URLError)?.code == .dataLengthExceedsMaximum
        }
        return false
    }

    func testOversizedResponsesAreRefusedDeclaredOrNot() async throws {
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        for path in ["/big/1.jpg", "/chunked/1.jpg"] {
            let request = try XCTUnwrap(Pictures.request(server.base + path))
            do {
                _ = try await pipeline.image(for: request)
                XCTFail("\(path): a picture over 5 MB should be refused")
            } catch {
                XCTAssertTrue(isOverTheLimit(error), "\(path): \(error)")
            }
        }
        Pictures.stop(pipeline)
    }

    func testPicturesAreDecodedAtCardSize() async throws {
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        let request = try XCTUnwrap(Pictures.request(server.base + "/large/1.jpg"))
        let image = try await pipeline.image(for: request)
        let side = max(image.size.width, image.size.height) * image.scale
        XCTAssertLessThanOrEqual(side, CGFloat(Pictures.maxDecodedPixels))
        Pictures.stop(pipeline)
    }

    func testAStoppedCacheRefusesLateWrites() async throws {
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        let cache = try XCTUnwrap(pipeline.configuration.dataCache as? ClosableDataCache)
        Pictures.stop(pipeline)
        // A download that finishes just after the stop, then the erase deletes the folder.
        cache.storeData(Data([1, 2, 3]), for: "late")
        try FileManager.default.removeItem(at: directory)
        cache.flush()
        try await Task.sleep(for: .seconds(2))
        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path), "nothing written after the stop")
    }

    func testRestartKeepsTheCacheButEraseEmptiesIt() async throws {
        let first = Pictures.pipeline(cacheDirectory: directory)
        let request = try XCTUnwrap(Pictures.request(server.base + "/ok/1.jpg"))
        _ = try await first.image(for: request)
        (first.configuration.dataCache as? ClosableDataCache)?.flush()
        Pictures.stop(first)
        let afterRestart = try FileManager.default.contentsOfDirectory(atPath: directory.path)
        XCTAssertFalse(afterRestart.isEmpty, "a restart keeps cached pictures")

        let second = Pictures.pipeline(cacheDirectory: directory)
        await Pictures.stopAndClear(second)
        let afterErase = (try? FileManager.default.contentsOfDirectory(atPath: directory.path)) ?? []
        XCTAssertTrue(afterErase.isEmpty, "erase empties the cache: \(afterErase)")
    }

    func testShuttingDownBeforeEraseLeavesNoPictureBehind() async throws {
        let pipeline = Pictures.pipeline(cacheDirectory: directory)
        let request = try XCTUnwrap(Pictures.request(server.base + "/slow/1.jpg"))
        let download = Task { try? await pipeline.image(for: request) }
        for _ in 0..<50 where server.requests.isEmpty {
            try await Task.sleep(for: .milliseconds(100))
        }
        XCTAssertFalse(server.requests.isEmpty, "the download started")

        // What AppModel.eraseAll does, then what the core's erase does to the folder.
        await Pictures.stopAndClear(pipeline)
        try FileManager.default.removeItem(at: directory)
        try await Task.sleep(for: .seconds(5))
        _ = await download.value

        XCTAssertFalse(FileManager.default.fileExists(atPath: directory.path), "nothing written after the erase")
    }
}
