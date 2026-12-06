@preconcurrency import AVFoundation
@preconcurrency import MeTimeCore
import Observation
import os
import UIKit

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
///
/// Two kinds of "playing": [isPlaying] is what the user asked for (the Pause button, resuming after
/// a call); the facts follow what AVPlayer actually does, so a long stall isn't counted as listening.
@MainActor
@Observable
final class AudioPlayerController {
    /// The episode loaded in the player, playing or paused.
    private(set) var current: PlayPlanStream? {
        didSet { display = current.map { Display(title: $0.title, showTitle: $0.showTitle, artworkUrl: $0.artworkUrl) } }
    }

    /// Set with [current]; snapshots set it alone through [preview].
    private(set) var display: Display?
    /// The user wants it playing (the Play/Pause buttons show this).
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

    @ObservationIgnored let player = AVPlayer()
    @ObservationIgnored private var session: (any EpisodeFacts)?
    @ObservationIgnored private var item: AVPlayerItem?
    @ObservationIgnored private var loader: AuthenticatingLoader?
    @ObservationIgnored private var timeObserver: Any?
    @ObservationIgnored private var statusObservation: NSKeyValueObservation?
    @ObservationIgnored private var itemObservation: NSKeyValueObservation?
    @ObservationIgnored private var itemObservers: [NSObjectProtocol] = []
    @ObservationIgnored var interruptionObserver: NSObjectProtocol?
    @ObservationIgnored var routeObserver: NSObjectProtocol?
    @ObservationIgnored var backgroundObserver: NSObjectProtocol?
    /// The loaded episode is a video: it plays only while MeTime is on screen (research R9).
    @ObservationIgnored private(set) var isVideo = false
    @ObservationIgnored private let lockScreen = NowPlayingInfo()
    /// Whether the session was last told it's playing.
    @ObservationIgnored private var reportedPlaying = false
    /// Until the saved place is reached, ticks would report the wrong position (US1 review).
    @ObservationIgnored private var seeking = false
    @ObservationIgnored private var startAt: Double = 0
    @ObservationIgnored private var stall: Task<Void, Never>?
    /// Set while a call has paused playback, so its end can resume (scenario 1.11).
    @ObservationIgnored var pausedByInterruption = false

    static let log = Logger(subsystem: "com.shohoud.metime", category: "player")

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
        load(url, facts: stream.session, startAt: stream.startAtSeconds, video: stream.kind == .video, signIn: signIn(for: stream))
    }

    /// Loads and plays [url], reporting to [facts]. Tests call it directly, with recorded facts.
    func load(_ url: URL, facts: any EpisodeFacts, startAt: Int64, video: Bool = false, signIn: AuthenticatingLoader? = nil) {
        stopCurrent()
        activateAudioSession(video: video)
        session = facts
        self.startAt = Double(startAt)
        position = Double(startAt)
        duration = nil
        seeking = startAt > 0
        // No cookies: a tracking redirect's cookie never comes back on a later play (F6, US1 review).
        let asset = AVURLAsset(url: url, options: [AVURLAssetHTTPCookiesKey: [HTTPCookie]()])
        // The resource loader holds its delegate weakly: kept here while the item plays.
        loader = signIn
        if let signIn { asset.resourceLoader.setDelegate(signIn, queue: signIn.queue) }
        let item = AVPlayerItem(asset: asset)
        self.item = item
        observe(item)
        player.replaceCurrentItem(with: item)
        isPlaying = true
        // From the start, play at once; a saved place is sought once the item is ready.
        if !seeking { player.playImmediately(atRate: rate) }
        showsVideo = video
        isVideo = video
        lockScreen.update(from: self)
    }

    /// Whether an episode is loaded, playing or paused.
    var isLoaded: Bool { session != nil }

    func togglePlay() {
        guard isLoaded else { return }
        if isPlaying { pause() } else { resume() }
    }

    func pause() {
        guard isLoaded else { return }
        isPlaying = false
        player.pause()
        lockScreen.update(from: self)
    }

    func resume() {
        // Video plays only while MeTime is on screen (research R9): the lock screen or a headset
        // can't start it in the background (T099 review).
        guard isLoaded, !(isVideo && UIApplication.shared.applicationState == .background) else { return }
        isPlaying = true
        if !seeking { player.playImmediately(atRate: rate) }
        lockScreen.update(from: self)
    }

    func seek(to seconds: Double) {
        guard isLoaded, !seeking else { return }
        let target = max(0, min(seconds, duration ?? seconds))
        position = target
        player.seek(to: CMTime(seconds: target, preferredTimescale: 600))
        lockScreen.update(from: self)
    }

    func setRate(_ newRate: Float) {
        rate = newRate
        // Changing the rate of a paused player would start it.
        if isPlaying, !seeking { player.rate = newRate }
        lockScreen.update(from: self)
    }

    /// The user closed the player: the place is saved; near the end it counts as finished.
    func stop() {
        stopCurrent()
        lockScreen.clear()
        deactivateAudioSession()
    }

    /// "Mark as finished" in the player or on the playing episode's row (FR-032).
    func markFinished() {
        session?.markFinished()
        unload()
        lockScreen.clear()
        deactivateAudioSession()
    }

    private func stopCurrent() {
        guard let session else { return }
        // Before the saved place was reached, the place is still where it started.
        session.stopped(atSeconds: Int64(seeking ? startAt : position))
        unload()
    }

    private func unload() {
        session = nil
        current = nil
        item = nil
        loader = nil
        isPlaying = false
        reportedPlaying = false
        seeking = false
        showsVideo = false
        stall?.cancel()
        stall = nil
        statusObservation = nil
        itemObservation = nil
        itemObservers.forEach(NotificationCenter.default.removeObserver)
        itemObservers = []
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
            Task { @MainActor in self?.statusChanged(status, of: item) }
        }
        itemObservation = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            let status = item.status
            let error = item.error as NSError?
            Task { @MainActor in self?.itemStatusChanged(status, error: error, of: item) }
        }
        let center = NotificationCenter.default
        itemObservers = [
            center.addObserver(forName: AVPlayerItem.didPlayToEndTimeNotification, object: item, queue: .main) { [weak self] _ in
                MainActor.assumeIsolated { self?.ended(item) }
            },
            center.addObserver(forName: AVPlayerItem.failedToPlayToEndTimeNotification, object: item, queue: .main) { [weak self] note in
                let error = note.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? NSError
                MainActor.assumeIsolated { self?.failed(error, of: item) }
            }
        ]
    }

    /// Callbacks from an item that's since been replaced change nothing (US1 review).
    private func isCurrent(_ item: AVPlayerItem) -> Bool { self.item === item && session != nil }

    private func tick(_ time: CMTime) {
        guard let session, !seeking, time.isNumeric else { return }
        position = time.seconds
        let length = player.currentItem?.duration
        if let length, length.isNumeric, length.seconds > 0 { duration = length.seconds }
        if reportedPlaying {
            session.position(seconds: Int64(position), durationSeconds: duration.map { KotlinLong(value: Int64($0)) })
        }
        lockScreen.update(from: self)
    }

    private func itemStatusChanged(_ status: AVPlayerItem.Status, error: NSError?, of item: AVPlayerItem) {
        guard isCurrent(item) else { return }
        switch status {
        case .readyToPlay where seeking:
            // The saved place first, then play (US1 review: a seek before ready can be lost).
            let start = CMTime(seconds: startAt, preferredTimescale: 600)
            player.seek(to: start, toleranceBefore: .zero, toleranceAfter: .zero) { [weak self] _ in
                Task { @MainActor in self?.reachedStart(of: item) }
            }
        case .failed: failed(error, of: item)
        default: break
        }
    }

    private func reachedStart(of item: AVPlayerItem) {
        guard isCurrent(item), seeking else { return }
        seeking = false
        position = startAt
        if isPlaying { player.playImmediately(atRate: rate) }
    }

    private func statusChanged(_ status: AVPlayer.TimeControlStatus, of item: AVPlayerItem) {
        guard isCurrent(item) else { return }
        switch status {
        case .playing:
            stall?.cancel()
            stall = nil
            report(playing: true)
        case .paused:
            stall?.cancel()
            stall = nil
            // What the user wants doesn't change here: a call's pause must still resume (US1 review).
            report(playing: false)
        case .waitingToPlayAtSpecifiedRate:
            // Buffering: still playing for the user; after a while, not for listening time.
            guard reportedPlaying, stall == nil else { break }
            stall = Task { [weak self] in
                do {
                    try await Task.sleep(for: .seconds(Self.stallSeconds))
                } catch {
                    return // Cancelled: it played again, or stopped.
                }
                guard let self, self.isCurrent(item) else { return }
                self.report(playing: false)
            }
        @unknown default: break
        }
        lockScreen.update(from: self)
    }

    private func report(playing: Bool) {
        guard let session, playing != reportedPlaying else { return }
        reportedPlaying = playing
        if playing { session.started(atSeconds: Int64(position)) } else { session.paused(atSeconds: Int64(position)) }
    }

    private func ended(_ item: AVPlayerItem) {
        guard isCurrent(item) else { return }
        session?.ended()
        unload()
        lockScreen.clear()
        deactivateAudioSession()
    }

    private func failed(_ error: NSError?, of item: AVPlayerItem) {
        guard isCurrent(item) else { return }
        let offline = Self.isOffline(error)
        Self.log.error("Playback failed: \(error?.domain ?? "", privacy: .public) \(error?.code ?? 0, privacy: .public)")
        report(playing: false)
        session?.failed(kind: offline ? .network : .unsupported)
        unload()
        lockScreen.clear()
        message = offline
            ? String(localized: "You're offline. Try again when you're connected.")
            : String(localized: "This episode couldn't be played.")
    }
}

extension AudioPlayerController {
    /// Snapshots (T040): the player screens as if [display] were loaded at [position] of [duration].
    func preview(_ display: Display, position: Double, duration: Double) {
        self.display = display
        self.position = position
        self.duration = duration
    }
}
