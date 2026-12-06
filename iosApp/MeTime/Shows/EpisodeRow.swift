@preconcurrency import MeTimeCore
import SwiftUI

/// One episode or post in a show's list (feature 005 T033, FR-030): title, date, length, a "new"
/// dot and how far it was played. A tap plays it, or opens a post in the reader; its menu marks it
/// finished, shows an episode's notes, or opens it on the web.
struct EpisodeRow: View {
    let episode: Episode
    let isBlog: Bool
    let onPlay: () -> Void
    let onFinished: (Bool) -> Void
    /// A playable episode's notes in the reader (T055); nil without any.
    var onNotes: (() -> Void)?

    private var isFinished: Bool { episode.state is ItemStateFinished }

    var body: some View {
        HStack(alignment: .top, spacing: Tokens.Spacing.s) {
            Circle()
                .fill(episode.isNew ? Color.accentColor : .clear)
                .frame(width: 8, height: 8)
                .padding(.top, 6)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: Tokens.Spacing.xxs) {
                Text(episode.title)
                    .font(.headline)
                    .foregroundStyle(isFinished ? .secondary : .primary)
                if let summary = episode.summary, !summary.isEmpty {
                    Text(summary).font(.subheadline).foregroundStyle(.secondary).lineLimit(2)
                }
                Text(details).font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
            if episode.isPlayable {
                Image(systemName: isFinished ? "checkmark.circle" : "play.circle")
                    .font(.title2)
                    .foregroundStyle(Color.accentColor)
                    .accessibilityHidden(true)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture(perform: onPlay)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityAddTraits(.isButton)
        .accessibilityAction { onPlay() }
        .accessibilityAction(named: Text(finishLabel)) { onFinished(!isFinished) }
        .accessibilityActions {
            if let onNotes { Button(String(localized: "Show notes"), action: onNotes) }
        }
        .accessibilityIdentifier("episode_\(episode.id)")
        .contextMenu {
            Button { onFinished(!isFinished) } label: {
                Label(finishLabel, systemImage: isFinished ? "circle" : "checkmark.circle")
            }
            if let onNotes {
                Button(action: onNotes) { Label(String(localized: "Show notes"), systemImage: "doc.text") }
                    .accessibilityIdentifier("episode_notes")
            }
            if let web = episode.webUrl, let url = URL(string: web) {
                Button { UIApplication.shared.open(url) } label: {
                    Label(String(localized: "Open in browser"), systemImage: "safari")
                }
            }
        }
    }

    private var finishLabel: String {
        isFinished ? String(localized: "Mark as not finished") : String(localized: "Mark as finished")
    }

    /// "12 Mar · 45 min · 10 min left" or "Finished".
    private var details: String {
        var parts: [String] = []
        if let published = episode.publishedAt?.int64Value {
            parts.append(Date(timeIntervalSince1970: TimeInterval(published) / 1_000).formatted(date: .abbreviated, time: .omitted))
        }
        if let length = episode.durationSeconds?.int64Value, length > 0 {
            parts.append(Self.minutes(length))
        }
        if !episode.inFeed {
            // Kept because it was used; the feed dropped it (FR-061).
            parts.append(String(localized: "No longer in the feed"))
        }
        if isFinished {
            parts.append(String(localized: "Finished"))
        } else if episode.progressSeconds > 0, let length = episode.durationSeconds?.int64Value, length > episode.progressSeconds {
            parts.append(String(localized: "\(Self.minutes(length - episode.progressSeconds)) left"))
        }
        return parts.joined(separator: " · ")
    }

    private var label: String {
        [
            episode.isNew ? String(localized: "New") : nil,
            episode.title,
            details,
            episode.isPlayable ? nil : (isBlog ? String(localized: "Post") : String(localized: "No audio file"))
        ]
        .compactMap { $0 }
        .joined(separator: ", ")
    }

    static func minutes(_ seconds: Int64) -> String {
        Duration.seconds(seconds).formatted(.units(allowed: [.hours, .minutes], width: .abbreviated))
    }
}
