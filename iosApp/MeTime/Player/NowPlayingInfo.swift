@preconcurrency import MediaPlayer
@preconcurrency import MeTimeCore
import UIKit

/// The lock screen, Control Centre and headphone controls (feature 005 T035, FR-041): what's
/// playing, and play, pause, skip back 15 s, forward 30 s, scrubbing and speed.
@MainActor
final class NowPlayingInfo {
    private var artworkFor: String?
    private var artwork: MPMediaItemArtwork?

    func attach(to player: AudioPlayerController) {
        let commands = MPRemoteCommandCenter.shared()
        /// Runs [action] when an episode is loaded; otherwise there's nothing to act on (US1 review).
        typealias Action = @MainActor (AudioPlayerController, MPRemoteCommandEvent) -> MPRemoteCommandHandlerStatus
        func handle(_ command: MPRemoteCommand, _ action: @escaping Action) {
            command.addTarget { [weak player] event in
                MainActor.assumeIsolated {
                    guard let player, player.isLoaded else { return .noActionableNowPlayingItem }
                    return action(player, event)
                }
            }
        }
        handle(commands.playCommand) { player, _ in player.resume(); return .success }
        handle(commands.pauseCommand) { player, _ in player.pause(); return .success }
        handle(commands.togglePlayPauseCommand) { player, _ in player.togglePlay(); return .success }
        commands.skipBackwardCommand.preferredIntervals = [15]
        handle(commands.skipBackwardCommand) { player, _ in player.skip(by: -15); return .success }
        commands.skipForwardCommand.preferredIntervals = [30]
        handle(commands.skipForwardCommand) { player, _ in player.skip(by: 30); return .success }
        handle(commands.changePlaybackPositionCommand) { player, event in
            guard let event = event as? MPChangePlaybackPositionCommandEvent else { return .commandFailed }
            player.seek(to: event.positionTime)
            return .success
        }
        commands.changePlaybackRateCommand.supportedPlaybackRates = AudioPlayerController.rates.map { NSNumber(value: $0) }
        handle(commands.changePlaybackRateCommand) { player, event in
            guard let event = event as? MPChangePlaybackRateCommandEvent else { return .commandFailed }
            player.setRate(event.playbackRate)
            return .success
        }
        // Track changes and likes aren't offered: one episode at a time, no queue yet.
        commands.nextTrackCommand.isEnabled = false
        commands.previousTrackCommand.isEnabled = false
    }

    func update(from player: AudioPlayerController) {
        guard let stream = player.current else { return clear() }
        var info: [String: Any] = [
            MPMediaItemPropertyTitle: stream.title,
            MPMediaItemPropertyAlbumTitle: stream.showTitle,
            MPMediaItemPropertyArtist: stream.showTitle,
            MPNowPlayingInfoPropertyElapsedPlaybackTime: player.position,
            MPNowPlayingInfoPropertyPlaybackRate: player.isPlaying ? Double(player.rate) : 0.0,
            MPNowPlayingInfoPropertyDefaultPlaybackRate: Double(player.rate),
            MPNowPlayingInfoPropertyMediaType: stream.kind == .video
                ? MPNowPlayingInfoMediaType.video.rawValue
                : MPNowPlayingInfoMediaType.audio.rawValue
        ]
        if let duration = player.duration { info[MPMediaItemPropertyPlaybackDuration] = duration }
        if let artwork, artworkFor == stream.artworkUrl { info[MPMediaItemPropertyArtwork] = artwork }
        MPNowPlayingInfoCenter.default().nowPlayingInfo = info
        MPNowPlayingInfoCenter.default().playbackState = player.isPlaying ? .playing : .paused
        loadArtwork(stream.artworkUrl)
    }

    func clear() {
        MPNowPlayingInfoCenter.default().nowPlayingInfo = nil
        MPNowPlayingInfoCenter.default().playbackState = .stopped
    }

    /// The show's picture, through the app's picture pipeline (its cache and limits).
    private func loadArtwork(_ address: String?) {
        guard address != artworkFor else { return }
        artworkFor = address
        artwork = nil
        guard let address, let request = Pictures.request(address), let pipeline = AppModel.current?.pictures else { return }
        Task {
            do {
                let image = try await pipeline.image(for: request)
                guard artworkFor == address else { return }
                artwork = MPMediaItemArtwork(boundsSize: image.size) { _ in image }
                if var info = MPNowPlayingInfoCenter.default().nowPlayingInfo {
                    info[MPMediaItemPropertyArtwork] = artwork
                    MPNowPlayingInfoCenter.default().nowPlayingInfo = info
                }
            } catch {
                // No artwork on the lock screen; everything else works.
                AppModel.log.error("Lock-screen artwork: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }
}
