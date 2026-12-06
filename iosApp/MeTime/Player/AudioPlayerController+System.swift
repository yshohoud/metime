@preconcurrency import AVFoundation
@preconcurrency import MeTimeCore
import Foundation
import UIKit

/// The player and the system: the audio session, calls and headphones (scenario 1.11), and what to
/// tell the user when an episode can't play.
extension AudioPlayerController {
    /// What the player screens show about the episode.
    struct Display: Equatable {
        let title: String
        let showTitle: String
        let artworkUrl: String?
    }

    /// The loader that answers the feed host's challenge, when the show has credentials (R5, R9).
    func signIn(for stream: PlayPlanStream) -> AuthenticatingLoader? {
        guard let host = stream.signInHost else { return nil }
        let entry = Keychain().get(showId: stream.showId)
        guard entry.status == .ok, let username = entry.username, let password = entry.password else { return nil }
        return AuthenticatingLoader(host: host, username: username, password: password)
    }

    /// Whether [episodeId] is the episode loaded.
    func isLoaded(episodeId: String) -> Bool { current?.session.episodeId == episodeId }

    func skip(by seconds: Double) { seek(to: position + seconds) }

    static let rates: [Float] = [0.8, 1.0, 1.2, 1.5, 1.75, 2.0]
    /// Waiting for data this long counts as a pause: no listening time while stalled (FR-045).
    static let stallSeconds: Double = 10

    /// Offline, even when AVFoundation wraps the URL error in its own (US1 review).
    static func isOffline(_ error: NSError?) -> Bool {
        var next = error
        while let error = next {
            if error.domain == NSURLErrorDomain, LookupHTTP.offlineCodes.contains(URLError.Code(rawValue: error.code)) {
                return true
            }
            next = error.userInfo[NSUnderlyingErrorKey] as? NSError
        }
        return false
    }

    // MARK: - The audio session

    func activateAudioSession(video: Bool) {
        let audio = AVAudioSession.sharedInstance()
        do {
            try audio.setCategory(.playback, mode: video ? .moviePlayback : .spokenAudio, policy: .longFormAudio)
            try audio.setActive(true)
        } catch let error as NSError {
            // Playing still works in the foreground; the lock screen and background may not.
            Self.log.error("Audio session: \(error.code, privacy: .public)")
        }
    }

    /// Other apps' audio may resume once MeTime stops.
    func deactivateAudioSession() {
        do {
            try AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
        } catch let error as NSError {
            Self.log.error("Audio session off: \(error.code, privacy: .public)")
        }
    }

    func observeSystem() {
        let center = NotificationCenter.default
        interruptionObserver = center.addObserver(
            forName: AVAudioSession.interruptionNotification, object: nil, queue: .main
        ) { [weak self] note in
            let info = note.userInfo
            let type = (info?[AVAudioSessionInterruptionTypeKey] as? UInt).flatMap(AVAudioSession.InterruptionType.init)
            let options = (info?[AVAudioSessionInterruptionOptionKey] as? UInt)
                .map(AVAudioSession.InterruptionOptions.init) ?? []
            MainActor.assumeIsolated { self?.interrupted(type, resume: options.contains(.shouldResume)) }
        }
        routeObserver = center.addObserver(
            forName: AVAudioSession.routeChangeNotification, object: nil, queue: .main
        ) { [weak self] note in
            let reason = (note.userInfo?[AVAudioSessionRouteChangeReasonKey] as? UInt)
                .flatMap(AVAudioSession.RouteChangeReason.init)
            // Headphones out: pause, as every player does (scenario 1.11).
            if reason == .oldDeviceUnavailable { MainActor.assumeIsolated { self?.pause() } }
        }
        // Video is foreground only (research R9): paused as the user's own pause, so the buttons
        // and the lock screen say so (T076 review). Audio goes on.
        backgroundObserver = center.addObserver(
            forName: UIApplication.didEnterBackgroundNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated {
                guard let self, self.isVideo else { return }
                self.pause()
            }
        }
    }

    func interrupted(_ type: AVAudioSession.InterruptionType?, resume: Bool) {
        switch type {
        case .began:
            // What the user wanted, not what the player is doing now: the system may already have paused it.
            pausedByInterruption = isPlaying
        case .ended:
            if pausedByInterruption && resume { self.resume() }
            if pausedByInterruption && !resume { pause() }
            pausedByInterruption = false
        case .none: break
        @unknown default: break
        }
    }

    static func text(_ reason: NotPlayableReason) -> String {
        switch reason {
        case .noFile: String(localized: "This episode has no file to play.")
        case .unsupported: String(localized: "MeTime can't play this kind of file.")
        case .notFound: String(localized: "This episode is no longer in the show.")
        case .storage: String(localized: "Couldn't play the episode. Try again.")
        }
    }
}
