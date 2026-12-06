@preconcurrency import MeTimeCore
import SwiftUI

/// The full player (feature 005 T036, FR-042): artwork, titles, a scrubber with elapsed and remaining
/// time, back 15 s and forward 30 s, play/pause, speed and "Mark as finished". Every control has a
/// VoiceOver label; text follows Dynamic Type.
struct FullPlayerSheet: View {
    let player: AudioPlayerController
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var typeSize
    /// The scrubber's place while it's being dragged, so ticks don't fight the finger.
    @State private var scrubbing: Double?

    var body: some View {
        NavigationStack {
            if let stream = player.display {
                ScrollView {
                    VStack(spacing: Tokens.Spacing.l) {
                        PlayerArtwork(address: stream.artworkUrl, size: typeSize.isAccessibilitySize ? 160 : 280)
                        VStack(spacing: Tokens.Spacing.xxs) {
                            Text(stream.title).font(.title3.weight(.semibold)).multilineTextAlignment(.center)
                            Text(stream.showTitle).font(.subheadline).foregroundStyle(.secondary)
                        }
                        scrubber
                        controls
                        if player.isVideo {
                            // The video's picture again, after its full-screen view was closed.
                            Button {
                                dismiss()
                                player.showsVideo = true
                            } label: {
                                Label(String(localized: "Show video"), systemImage: "play.rectangle")
                            }
                            .accessibilityIdentifier("player_show_video")
                        }
                        HStack {
                            speed
                            Spacer()
                            // FR-042: the user can stop; the place is kept.
                            Button {
                                player.stop()
                                dismiss()
                            } label: {
                                Label(String(localized: "Stop"), systemImage: "stop.circle")
                            }
                            .accessibilityIdentifier("player_stop")
                            Spacer()
                            Button {
                                player.markFinished()
                                dismiss()
                            } label: {
                                Label(String(localized: "Mark as finished"), systemImage: "checkmark.circle")
                            }
                            .accessibilityIdentifier("player_mark_finished")
                        }
                    }
                    .padding(Tokens.Spacing.m)
                }
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(String(localized: "Close"), systemImage: "chevron.down") { dismiss() }
                    }
                }
            } else {
                // The episode ended or was stopped while the sheet was up.
                Color.clear.onAppear { dismiss() }
            }
        }
    }

    private var scrubber: some View {
        let duration = max(player.duration ?? 0, 1)
        let shown = scrubbing ?? player.position
        return VStack(spacing: Tokens.Spacing.xxs) {
            Slider(
                value: Binding(get: { min(shown, duration) }, set: { scrubbing = $0 }),
                in: 0...duration
            ) { editing in
                if !editing, let target = scrubbing {
                    player.seek(to: target)
                    scrubbing = nil
                }
            }
            .disabled(player.duration == nil)
            .accessibilityLabel(String(localized: "Position"))
            .accessibilityValue(Self.time(shown))
            // VoiceOver's swipe up and down move by the skip buttons' steps and seek at once.
            .accessibilityAdjustableAction { direction in
                scrubbing = nil
                switch direction {
                case .increment: player.skip(by: 30)
                case .decrement: player.skip(by: -15)
                @unknown default: break
                }
            }
            HStack {
                Text(Self.time(shown)).accessibilityHidden(true)
                Spacer()
                Text("-" + Self.time(max(duration - shown, 0))).accessibilityHidden(true)
            }
            .font(.caption.monospacedDigit())
            .foregroundStyle(.secondary)
        }
    }

    private var controls: some View {
        HStack(spacing: Tokens.Spacing.xl) {
            Button { player.skip(by: -15) } label: { Image(systemName: "gobackward.15").font(.title) }
                .accessibilityLabel(String(localized: "Back 15 seconds"))
            Button(action: player.togglePlay) {
                Image(systemName: player.isPlaying ? "pause.circle.fill" : "play.circle.fill").font(.system(size: 64))
            }
            .accessibilityLabel(player.isPlaying ? String(localized: "Pause") : String(localized: "Play"))
            .accessibilityIdentifier("player_play")
            Button { player.skip(by: 30) } label: { Image(systemName: "goforward.30").font(.title) }
                .accessibilityLabel(String(localized: "Forward 30 seconds"))
        }
    }

    private var speed: some View {
        Menu {
            ForEach(AudioPlayerController.rates, id: \.self) { rate in
                Button(Self.rate(rate)) { player.setRate(rate) }
            }
        } label: {
            Text(Self.rate(player.rate)).font(.body.monospacedDigit())
        }
        .accessibilityLabel(String(localized: "Playback speed"))
        .accessibilityValue(Self.rate(player.rate))
    }

    static func rate(_ rate: Float) -> String {
        rate.formatted(.number.precision(.fractionLength(0...2))) + "×"
    }

    static func time(_ seconds: Double) -> String {
        Duration.seconds(max(seconds, 0)).formatted(.time(pattern: seconds >= 3_600 ? .hourMinuteSecond : .minuteSecond))
    }
}
