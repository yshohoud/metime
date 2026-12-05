import AVKit
import SwiftUI

/// A video episode, full screen (feature 005 T037, scenario 1.10). It shows the app's one player, so
/// the same session gets the same facts as for audio; closing it keeps the episode loaded.
struct VideoPlayerView: UIViewControllerRepresentable {
    let player: AVPlayer

    func makeUIViewController(context: Context) -> AVPlayerViewController {
        let controller = AVPlayerViewController()
        controller.player = player
        // Video plays in the foreground only (research R9).
        controller.allowsPictureInPicturePlayback = false
        controller.canStartPictureInPictureAutomaticallyFromInline = false
        return controller
    }

    func updateUIViewController(_ controller: AVPlayerViewController, context: Context) {
        if controller.player !== player { controller.player = player }
    }
}
