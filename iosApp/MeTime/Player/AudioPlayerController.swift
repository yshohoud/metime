@preconcurrency import AVFoundation
@preconcurrency import MeTimeCore
import Observation
import os

/// What the player tells the core about one episode (the core's `ListeningSession`); tests record them.
@MainActor
protocol EpisodeFacts: AnyObject {
    func started(atSeconds: Int64)
    func position(seconds: Int64, durationSeconds: KotlinLong?)
    func paused(atSeconds: Int64)
    func ended()
    func failed(kind: PlaybackFailure)
    func stopped(atSeconds: Int64)
    func markFinished()
}

extension ListeningSession: EpisodeFacts {}

/// MeTime's own player for episodes (feature 005 T034, research R8, R9): one `AVPlayer` for the
/// app, audio in the background and on the lock screen. It reports facts to the episode's
/// `ListeningSession`; the core decides what they mean (progress, finished, time spent).
@MainActor
@Observable
final class AudioPlayerController {
    /// The episode loaded in the player, playing or paused.
    private(set) var current: PlayPlanStream? {
        didSet { display = current.map { Display(title: $0.title, showTitle: $0.showTitle, artworkUrl: $0.artworkUrl) } }
    }

    /// What the player screens show about the episode.
    struct Display: Equatable {
        let title: String
        let showTitle: String
        let artworkUrl: String?
    }

    /// Set with [current]; snapshots set it alone through [preview].
    private(set) var display: Display?
    private(set) var isPlaying = false
    /// Seconds into the episode, about once a second.
    private(set) var position: Double = 0
    /// The player's length, once known.
    private(set) var duration: Double?
    private(set) var rate: Float = 1.0
    /// A video episode shows full screen (scenario 1.10).
    var showsVideo = false
    /// Something to tell the user: an episode that can't play, a failed stream.
    var message: String?

    static let rates: [Float] = [0.8, 1.0, 1.2, 1.5, 1.75, 2.0]

    @ObservationIgnored let player = AVPlayer()
    @ObservationIgnored private var session: (any EpisodeFacts)?
    @ObservationIgnored private var timeObserver: Any?
    @ObservationIgnored private var statusObservation: NSKeyValueObservation?
    @ObservationIgnored private var itemObservation: NSKeyValueObservation?
    @ObservationIgnored private var endObserver: NSObjectProtocol?
    @ObservationIgnored private var interruptionObserver: NSObjectProtocol?
    @ObservationIgnored private var routeObserver: NSObjectProtocol?
    @ObservationIgnored private let lockScreen = NowPlayingInfo()
    /// Set while playback is paused by the system (a call), so its end can resume (scenario 1.11).
    @ObservationIgnored private var pausedByInterruption = false

    private static let log = Logger(subsystem: "com.shohoud.metime", category: "player")

    init() {
        player.automaticallyWaitsToMinimizeStalling = true
        observeSystem()
        lockScreen.attach(to: self)
    }

    /// Plays [episodeId] from its saved place; another episode playing stops first (FR-044).
    func play(episodeId: String, core: AppCore) async {
        stopCurrent()
        let plan: PlayPlan
        do {
            plan = try await core.listening.play(episodeId: episodeId)
        } catch {
            Self.log.error("Play failed: \(String(describing: type(of: error)), privacy: .public)")
            message = String(localized: "Couldn't play the episode. Try again.")
            return
        }
        switch onEnum(of: plan) {
        case .notPlayable(let refused): message = Self.text(refused.reason)
        case .stream(let stream): start(stream)
        }
    }

    private func start(_ stream: PlayPlanStream) {
        guard let url = URL(string: stream.mediaUrl) else {
            message = String(localized: "This episode's file can't be played.")
            return
        }
        current = stream
        load(url, facts: stream.session, startAt: stream.startAtSeconds, video: stream.kind == .video)
    }

    /// Loads and plays [url], reporting to [facts]. Tests call it directly, with recorded facts.
    func load(_ url: URL, facts: any EpisodeFacts, startAt: Int64, video: Bool = false) {
        stopCurrent()
        activateAudioSession(video: video)
        session = facts
        position = Double(startAt)
        duration = nil
        let item = AVPlayerItem(asset: AVURLAsset(url: url))
        observe(item)
        player.replaceCurrentItem(with: item)
        player.seek(to: CMTime(seconds: Double(startAt), preferredTimescale: 1))
        player.playImmediately(atRate: rate)
        showsVideo = video
        lockScreen.update(from: self)
    }

    /// Snapshots (T040): the player screens as if [display] were loaded at [position] of [duration].
    func preview(_ display: Display, position: Double, duration: Double) {
        self.display = display
        self.position = position
        self.duration = duration
    }

    /// Whether an episode is loaded, playing or paused.
    var isLoaded: Bool { session != nil }

    func togglePlay() {
        guard isLoaded else { return }
        if isPlaying { player.pause() } else { player.playImmediately(atRate: rate) }
    }

    func skip(by seconds: Double) { seek(to: position + seconds) }

    func seek(to seconds: Double) {
        guard isLoaded else { return }
        let target = max(0, min(seconds, duration ?? seconds))
        position = target
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600))
        lockScreen.update(from: self)
    }

    func setRate(_ newRate: Float) {
        rate = newRate
        // Changing the rate of a paused player would start it.
        if isPlaying { player.rate = newRate }
        lockScreen.update(from: self)
    }

    /// The user closed the player: the place is saved; near the end it counts as finished.
    func stop() {
        stopCurrent()
        lockScreen.clear()
    }

    /// "Mark as finished" in the player (FR-032).
    func markFinished() {
        session?.markFinished()
        unload()
        lockScreen.clear()
    }

    private func stopCurrent() {
        guard let session else { return }
        session.stopped(atSeconds: Int64(position))
        unload()
    }

    private func unload() {
        session = nil
        current = nil
        isPlaying = false
        showsVideo = false
        statusObservation = nil
        itemObservation = nil
        if let endObserver { NotificationCenter.default.removeObserver(endObserver) }
        endObserver = nil
        player.replaceCurrentItem(with: nil)
    }

    // MARK: - Facts from AVFoundation

    private func observe(_ item: AVPlayerItem) {
        if timeObserver == nil {
            timeObserver = player.addPeriodicTimeObserver(
                forInterval: CMTime(seconds: 1, preferredTimescale: 1), queue: .main
            ) { [weak self] time in
                MainActor.assumeIsolated { self?.tick(time) }
            }
        }
        statusObservation = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            let status = player.timeControlStatus
            Task { @MainActor in self?.statusChanged(status) }
        }
        itemObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            let failed = item.status == .failed
            let code = (item.error as NSError?)?.code
            Task { @MainActor in if failed { self?.failed(code: code) } }
        }
        endObserver = NotificationCenter.default.addObserver(
            forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.ended() }
        }
    }

    private func tick(_ time: CMTime) {
        guard let session, time.isNumeric else { return }
        position = time.seconds
        let length = player.currentItem?.duration
        if let length, length.isNumeric, length.seconds > 0 { duration = length.seconds }
        if isPlaying {
            session.position(seconds: Int64(position), durationSeconds: duration.map { KotlinLong(value: Int64($0)) })
        }
        lockScreen.update(from: self)
    }

    private func statusChanged(_ status: AVPlayer.TimeControlStatus) {
        guard let session else { return }
        switch status {
        case .playing:
            if !isPlaying { session.started(atSeconds: Int64(position)) }
            isPlaying = true
        case .paused:
            if isPlaying { session.paused(atSeconds: Int64(position)) }
            isPlaying = false
        case .waitingToPlayAtSpecifiedRate: break // Buffering: still playing as far as the user is concerned.
        @unknown default: break
        }
        lockScreen.update(from: self)
    }

    private func ended() {
        session?.ended()
        unload()
        lockScreen.clear()
    }

    private func failed(code: Int?) {
        Self.log.error("Playback failed: \(code ?? 0, privacy: .public)")
        let offline = code == NSURLErrorNotConnectedToInternet || code == NSURLErrorNetworkConnectionLost
        session?.failed(kind: offline ? .network : .unsupported)
        unload()
        lockScreen.clear()
        message = offline
            ? String(localized: "You're offline. The episode will play when you're back online.")
            : String(localized: "This episode couldn't be played.")
    }

    // MARK: - The audio session

    private func activateAudioSession(video: Bool) {
        let audio = AVAudioSession.sharedInstance()
        do {
            try audio.setCategory(.playback, mode: video ? .moviePlayback : .spokenAudio, policy: .longFormAudio)
            try audio.setActive(true)
        } catch let error as NSError {
            // Playing still works in the foreground; the lock screen and background may not.
            Self.log.error("Audio session: \(error.code, privacy: .public)")
        }
    }

    private func observeSystem() {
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
            if reason == .oldDeviceUnavailable { MainActor.assumeIsolated { self?.player.pause() } }
        }
    }

    private func interrupted(_ type: AVAudioSession.InterruptionType?, resume: Bool) {
        switch type {
        case .began:
            pausedByInterruption = isPlaying
        case .ended:
            if pausedByInterruption && resume { player.playImmediately(atRate: rate) }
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
