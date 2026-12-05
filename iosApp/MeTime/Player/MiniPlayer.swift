@preconcurrency import MeTimeCore
import NukeUI
import SwiftUI

/// The episode playing, above the tab bar (feature 005 T036, FR-042): artwork, titles, play/pause and
/// skip forward. A tap opens the full player.
struct MiniPlayer: View {
    @Environment(AppModel.self) private var app
    let player: AudioPlayerController
    let onExpand: () -> Void

    var body: some View {
        if let stream = player.current {
            HStack(spacing: Tokens.Spacing.s) {
                // A button, so VoiceOver can reach the full player (US1 review).
                Button(action: onExpand) {
                    HStack(spacing: Tokens.Spacing.s) {
                        PlayerArtwork(address: stream.artworkUrl, size: 36)
                        VStack(alignment: .leading, spacing: 0) {
                            Text(stream.title).font(.subheadline.weight(.semibold)).lineLimit(1)
                            Text(stream.showTitle).font(.caption).foregroundStyle(.secondary).lineLimit(1)
                        }
                        Spacer(minLength: 0)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(stream.title), \(stream.showTitle)")
                .accessibilityHint(String(localized: "Opens the player"))
                .accessibilityIdentifier("mini_player_open")
                Button(action: player.togglePlay) {
                    Image(systemName: player.isPlaying ? "pause.fill" : "play.fill")
                        .font(.title3)
                        .frame(width: 44, height: 44)
                }
                .accessibilityLabel(player.isPlaying ? String(localized: "Pause") : String(localized: "Play"))
                .accessibilityIdentifier("mini_player_play")
                Button { player.skip(by: 30) } label: {
                    Image(systemName: "goforward.30").font(.title3).frame(width: 44, height: 44)
                }
                .accessibilityLabel(String(localized: "Forward 30 seconds"))
            }
            .padding(.horizontal, Tokens.Spacing.s)
            .accessibilityElement(children: .contain)
            .accessibilityAction(named: Text(String(localized: "Stop"))) { player.stop() }
            .accessibilityIdentifier("mini_player")
        }
    }
}

/// A show's or episode's picture, square, through the app's picture pipeline; a glyph when there's none.
struct PlayerArtwork: View {
    @Environment(AppModel.self) private var app
    let address: String?
    let size: CGFloat

    var body: some View {
        ZStack {
            Color.secondary.opacity(0.2)
            Image(systemName: "waveform").foregroundStyle(.secondary)
            if let address, let request = Pictures.request(address) {
                LazyImage(request: request) { state in
                    if let image = state.image { image.resizable().scaledToFill() }
                }
                .pipeline(app.pictures)
            }
        }
        .frame(width: size, height: size)
        .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.s, style: .continuous))
        .accessibilityHidden(true)
    }
}
