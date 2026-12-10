@preconcurrency import MeTimeCore
import Testing
import UIKit
@testable import MeTime

/// What a card calls an item, and the glyph it shows without a picture.
struct CardTextTests {
    @Test
    func everySourceIconHasAnAsset() {
        for icon in SourceIcon.allCases {
            #expect(UIImage(named: CardText.sourceAsset(icon)) != nil, "\(icon)")
        }
    }

    @Test
    func aYouTubePlaylistIsCalledThatNotALink() {
        #expect(CardText.kind(ItemKindPlaylist.shared) == "YouTube Playlist")
        #expect(CardText.kindAsset(ItemKindPlaylist.shared) == "Source-generic-video")
        #expect(UIImage(named: CardText.kindAsset(ItemKindPlaylist.shared)) != nil)
    }
}
