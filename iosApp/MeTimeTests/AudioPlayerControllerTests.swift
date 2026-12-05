import AVFoundation
@preconcurrency import MeTimeCore
import Foundation
import Testing
@testable import MeTime

/// Feature 005 T039 (research R8): the player sends the core the right facts for play, pause, the
/// end, a failure, an interruption and headphones coming out, and a second episode stops the first.
/// A real `AVPlayer` plays short silent files; the facts are recorded instead of sent to a core.
@MainActor
@Suite(.serialized)
struct AudioPlayerControllerTests {
    enum Fact: Equatable {
        case started, position, paused, ended, failed(PlaybackFailure), stopped, finished
    }

    @MainActor
    final class RecordedFacts: EpisodeFacts {
        private(set) var facts: [Fact] = []

        func started(atSeconds: Int64) { facts.append(.started) }
        func position(seconds: Int64, durationSeconds: KotlinLong?) { facts.append(.position) }
        func paused(atSeconds: Int64) { facts.append(.paused) }
        func ended() { facts.append(.ended) }
        func failed(kind: PlaybackFailure) { facts.append(.failed(kind)) }
        func stopped(atSeconds: Int64) { facts.append(.stopped) }
        func markFinished() { facts.append(.finished) }

        func count(_ fact: Fact) -> Int { facts.filter { $0 == fact }.count }
    }

    private let controller = AudioPlayerController()

    /// Waits up to [seconds] for [condition], checking every 50 ms.
    private func eventually(_ seconds: Double = 5, _ condition: () -> Bool) async throws -> Bool {
        let deadline = Date().addingTimeInterval(seconds)
        while Date() < deadline {
            if condition() { return true }
            try await Task.sleep(for: .milliseconds(50))
        }
        return condition()
    }

    private func playing(seconds: Int) async throws -> RecordedFacts {
        let facts = RecordedFacts()
        controller.load(try Self.silence(seconds: seconds), facts: facts, startAt: 0)
        #expect(try await eventually { facts.count(.started) == 1 }, "\(facts.facts)")
        return facts
    }

    @Test
    func playThenPauseSendsStartedThenPaused() async throws {
        let facts = try await playing(seconds: 20)
        controller.togglePlay()
        #expect(try await eventually { facts.count(.paused) == 1 })
        #expect(controller.isPlaying == false)
        controller.stop()
        #expect(facts.facts.last == .stopped)
    }

    @Test
    func theProgressIsReportedWhilePlaying() async throws {
        let facts = try await playing(seconds: 20)
        #expect(try await eventually(4) { facts.count(.position) >= 1 })
        controller.stop()
    }

    @Test
    func theEndIsReportedAndTheEpisodeUnloads() async throws {
        let facts = try await playing(seconds: 1)
        #expect(try await eventually { facts.count(.ended) == 1 }, "\(facts.facts)")
        #expect(controller.isLoaded == false)
        #expect(facts.count(.stopped) == 0, "the end isn't also a stop")
    }

    @Test
    func aSecondEpisodeStopsTheFirst() async throws {
        let first = try await playing(seconds: 20)
        let second = try await playing(seconds: 20)
        #expect(first.facts.last == .stopped)
        #expect(second.count(.stopped) == 0)
        controller.stop()
    }

    @Test
    func aFileThatCantPlayIsReported() async throws {
        let facts = RecordedFacts()
        let broken = FileManager.default.temporaryDirectory.appendingPathComponent("broken-\(UUID()).wav")
        try Data("not audio".utf8).write(to: broken)
        controller.load(broken, facts: facts, startAt: 0)
        #expect(try await eventually { facts.count(.failed(.unsupported)) == 1 }, "\(facts.facts)")
        #expect(controller.message != nil)
        #expect(controller.isLoaded == false)
    }

    @Test
    func headphonesComingOutPause() async throws {
        let facts = try await playing(seconds: 20)
        NotificationCenter.default.post(
            name: AVAudioSession.routeChangeNotification, object: nil,
            userInfo: [AVAudioSessionRouteChangeReasonKey: AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue]
        )
        #expect(try await eventually { facts.count(.paused) == 1 })
        controller.stop()
    }

    @Test
    func anInterruptionThatEndsWithResumePlaysAgain() async throws {
        let facts = try await playing(seconds: 20)
        let center = NotificationCenter.default
        center.post(
            name: AVAudioSession.interruptionNotification, object: nil,
            userInfo: [AVAudioSessionInterruptionTypeKey: AVAudioSession.InterruptionType.began.rawValue]
        )
        // The system pauses the player during a call.
        controller.player.pause()
        #expect(try await eventually { facts.count(.paused) == 1 })
        center.post(
            name: AVAudioSession.interruptionNotification, object: nil,
            userInfo: [
                AVAudioSessionInterruptionTypeKey: AVAudioSession.InterruptionType.ended.rawValue,
                AVAudioSessionInterruptionOptionKey: AVAudioSession.InterruptionOptions.shouldResume.rawValue
            ]
        )
        #expect(try await eventually { facts.count(.started) == 2 }, "\(facts.facts)")
        controller.stop()
    }

    /// [seconds] of 8 kHz 8-bit mono silence, as a WAV file.
    static func silence(seconds: Int) throws -> URL {
        let rate = 8_000
        let samples = rate * seconds
        var data = Data("RIFF".utf8)
        func append<T: FixedWidthInteger>(_ value: T) { withUnsafeBytes(of: value.littleEndian) { data.append(contentsOf: $0) } }
        append(UInt32(36 + samples))
        data.append(Data("WAVEfmt ".utf8))
        append(UInt32(16))
        append(UInt16(1))
        append(UInt16(1))
        append(UInt32(rate))
        append(UInt32(rate))
        append(UInt16(1))
        append(UInt16(8))
        data.append(Data("data".utf8))
        append(UInt32(samples))
        data.append(Data(repeating: 128, count: samples))
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("silence-\(seconds)-\(UUID()).wav")
        try data.write(to: url)
        return url
    }
}
