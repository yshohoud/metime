import SwiftUI

struct PlaylistsEmptyState: View {
    var body: some View {
        EmptyStateView(
            identifier: "empty_playlists",
            illustration: "Illustration-playlists",
            headline: String(localized: "Playlists for every mood"),
            message: String(localized: "Group what you’ve saved into playlists, like Sunday morning or Long reads."),
            nextStep: String(localized: "Start by saving something you’d like to enjoy later.")
        )
    }
}
