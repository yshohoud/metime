import AVFoundation
@preconcurrency import MeTimeCore
import Foundation
import UIKit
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

        private(set) var startedAt: [Int64] = []
        private(set) var stoppedAt: Int64?

        func started(atSeconds: Int64) {
            facts.append(.started)
            startedAt.append(atSeconds)
        }
        func position(seconds: Int64, durationSeconds: KotlinLong?) { facts.append(.position) }
        func paused(atSeconds: Int64) { facts.append(.paused) }
        func ended() { facts.append(.ended) }
        func failed(kind: PlaybackFailure) { facts.append(.failed(kind)) }
        func stopped(atSeconds: Int64) {
            facts.append(.stopped)
            stoppedAt = atSeconds
        }
        func markFinished() { facts.append(.finished) }

        func count(_ fact: Fact) -> Int { facts.filter { $0 == fact }.count }
    }

    private let controller = AudioPlayerController()

    /// Far longer than any wait below, so a clip ending by itself (which AVPlayer reports as a pause)
    /// can never pass for the pause a test expects (review).
    static let long = 120

    /// Waits up to [seconds] for [condition], checking every 50 ms. Returns as soon as it holds, so the
    /// limit only matters when something is wrong: generous, because a busy CI simulator can take
    /// several seconds to start `AVPlayer` (CLEANUP.md, iOS CI flakiness).
    private func eventually(_ seconds: Double = 30, _ condition: () -> Bool) async throws -> Bool {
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
        let facts = try await playing(seconds: Self.long)
        controller.togglePlay()
        #expect(try await eventually { facts.count(.paused) == 1 })
        #expect(controller.isPlaying == false)
        controller.stop()
        #expect(facts.facts.last == .stopped)
    }

    @Test
    func aVideoPausesInTheBackgroundAndAudioGoesOn() async throws {
        // T076 review (research R9): video plays only on screen, and the controls say it's paused.
        let video = RecordedFacts()
        controller.load(try Self.silence(seconds: Self.long), facts: video, startAt: 0, video: true)
        #expect(try await eventually { video.count(.started) == 1 }, "\(video.facts)")
        NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        #expect(controller.isPlaying == false)
        #expect(try await eventually { video.count(.paused) == 1 }, "\(video.facts)")
        let audio = try await playing(seconds: Self.long)
        NotificationCenter.default.post(name: UIApplication.didEnterBackgroundNotification, object: nil)
        #expect(controller.isPlaying == true)
        #expect(audio.count(.paused) == 0)
        controller.stop()
    }

    @Test
    func theProgressIsReportedWhilePlaying() async throws {
        let facts = try await playing(seconds: Self.long)
        #expect(try await eventually(15) { facts.count(.position) >= 1 })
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
        let first = try await playing(seconds: Self.long)
        let second = try await playing(seconds: Self.long)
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
        let facts = try await playing(seconds: Self.long)
        NotificationCenter.default.post(
            name: AVAudioSession.routeChangeNotification, object: nil,
            userInfo: [AVAudioSessionRouteChangeReasonKey: AVAudioSession.RouteChangeReason.oldDeviceUnavailable.rawValue]
        )
        #expect(try await eventually { facts.count(.paused) == 1 })
        controller.stop()
    }

    @Test
    func anInterruptionThatEndsWithResumePlaysAgain() async throws {
        let facts = try await playing(seconds: Self.long)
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

    /// US1 review: playing resumes from the saved place, and a stop before it's reached keeps it.
    @Test
    func playingResumesFromTheSavedPlace() async throws {
        let facts = RecordedFacts()
        controller.load(try Self.silence(seconds: 30), facts: facts, startAt: 12)
        #expect(try await eventually { facts.count(.started) == 1 }, "\(facts.facts)")
        #expect(facts.startedAt.first ?? 0 >= 12)
        controller.stop()
        #expect(facts.stoppedAt ?? 0 >= 12)
    }

    @Test
    func aStopBeforeTheSavedPlaceIsReachedKeepsIt() async throws {
        let facts = RecordedFacts()
        controller.load(try Self.silence(seconds: 30), facts: facts, startAt: 12)
        controller.stop()
        #expect(facts.stoppedAt == 12)
    }

    /// US1 review: a failure mid-episode is reported and offline is recognised through wrapping.
    @Test
    func offlineIsRecognisedWhenWrapped() {
        let underlying = NSError(domain: NSURLErrorDomain, code: NSURLErrorNotConnectedToInternet)
        let wrapped = NSError(domain: AVFoundationErrorDomain, code: -11_800, userInfo: [NSUnderlyingErrorKey: underlying])
        #expect(AudioPlayerController.isOffline(wrapped))
        #expect(!AudioPlayerController.isOffline(NSError(domain: AVFoundationErrorDomain, code: -11_800)))
        #expect(!AudioPlayerController.isOffline(NSError(domain: "Other", code: NSURLErrorNotConnectedToInternet)))
    }

    @Test
    func aPauseByTheSystemDuringACallStillResumes() async throws {
        let facts = try await playing(seconds: Self.long)
        // The system's pause arrives before the interruption's start (the order isn't guaranteed).
        controller.player.pause()
        #expect(try await eventually { facts.count(.paused) == 1 })
        NotificationCenter.default.post(
            name: AVAudioSession.interruptionNotification, object: nil,
            userInfo: [AVAudioSessionInterruptionTypeKey: AVAudioSession.InterruptionType.began.rawValue]
        )
        NotificationCenter.default.post(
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
