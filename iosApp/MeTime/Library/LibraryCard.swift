@preconcurrency import MeTimeCore
import Nuke
import NukeUI
import SwiftUI

/// One item, artwork first (FR-005–FR-010): a 16:9 picture with the length badge, progress bar and
/// finished or unavailable marks, then the source icon beside the title and a details row. Tinted
/// with colours from its picture, worked out once (`CardColors`). One VoiceOver entry (FR-017).
/// Only unavailable items react to a tap (FR-013, FR-014).
struct LibraryCard: View {
    let item: FeedItem
    /// The core's time; saved-time labels are worked out from it (FR-005).
    let now: Int64
    let pipeline: ImagePipeline
    let colors: CardColors
    let onUnavailable: () -> Void
    /// A web picture was shown for an item whose picture isn't kept yet (feature 003, FR-015b).
    var onPictureNotKept: () -> Void = {}
    /// Feature 003 US6: Delete from the context menu or VoiceOver's actions (FR-028).
    var onDelete: (() -> Void)?
    /// Feature 004: a tap (or VoiceOver's "Open") opens the item (FR-001).
    var onOpen: (() -> Void)?
    /// Feature 004: Mark as finished (true) or not finished (false) from the menu (FR-040).
    var onMarkFinished: ((Bool) -> Void)?
    /// Feature 005: "Mark all as seen" on a show's card (FR-004).
    var onMarkAllSeen: (() -> Void)?
    var onSignIn: (() -> Void)?
    /// Feature 005: "Follow blog or podcast" on a web link whose page announces a feed (scenario 5.3).
    var onFollow: (() -> Void)?

    @Environment(\.colorScheme) private var scheme
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var typeSize
    @State private var palettes: ThemePalettes?
    @State private var needsColours = false
    @State private var shown = false

    private var saved: SavedAgo {
        now > 0 ? FeedItemMapperKt.savedAgo(savedAt: item.savedAt, now: now) : item.savedAgo
    }

    private var isUnavailable: Bool {
        if case .unavailable = onEnum(of: item.availability) { true } else { false }
    }

    var body: some View {
        // Colours already worked out show at once: no fade for something that didn't just arrive.
        let both = palettes
            ?? CardPictureSource.colourKey(item).flatMap { colors.remembered(pictureAddress: $0) }.map(ThemePalettes.init)
            ?? ThemePalettes(colors.forKind(kind: item.kind))
        let palette = both.resolved(for: scheme)
        VStack(alignment: .leading, spacing: 0) {
            if item.show != nil { ShowStack(palette: both.light) }
            CardPicture(
                item: item,
                palette: palette,
                // The light palette's primary pair is vivid and meets AA; the dark one's is pale.
                placeholder: both.light,
                pipeline: pipeline,
                isUnavailable: isUnavailable,
                onShown: { image, kept in
                    shown = true
                    learnColours(from: image)
                    if !kept { onPictureNotKept() }
                },
                onFailed: { shown = false }
            )
            HStack(alignment: .top, spacing: Tokens.Spacing.s) {
                // Brand logos fill the whole box in their own colours; MeTime's glyphs sit inside it, tinted.
                let brand = item.source.icon.isBrandLogo
                let size = brand ? CardText.sourceIconSize : CardText.sourceGlyphSize
                Image(CardText.sourceAsset(item.source.icon))
                    .renderingMode(brand ? .original : .template)
                    .resizable()
                    .frame(width: size, height: size)
                    .padding((CardText.sourceIconSize - size) / 2)
                VStack(alignment: .leading, spacing: Tokens.Spacing.xxs) {
                    Text(CardText.title(item))
                        .font(.headline)
                        // Three lines, then an ellipsis; from the largest standard text sizes up, the
                        // whole title (narrow iPad columns otherwise cut it short).
                        .lineLimit(typeSize >= .xxLarge ? nil : 3)
                        .multilineTextAlignment(.leading)
                    if let show = item.show {
                        Text(String(localized: "\(CardText.showKind(show)) · \(CardText.showCount(show))"))
                            .font(.footnote)
                    } else {
                        Text(String(localized: "\(CardText.kind(item.kind)) · \(CardText.saved(saved))"))
                            .font(.footnote)
                    }
                }
                Spacer(minLength: 0)
                if item.hasNotes {
                    Image(systemName: "note.text")
                        .font(.footnote)
                }
            }
            .foregroundStyle(palette.onContainer)
            .padding(Tokens.Spacing.s)
        }
        .background(palette.container)
        // From the kind's colours to the picture's when they arrive (FR-015); at once with reduced motion.
        .animation(reduceMotion ? nil : .easeInOut(duration: Tokens.Motion.medium), value: palettes)
        .clipShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
        // A hairline edge on top, so a white picture doesn't run into the feed's background.
        .overlay {
            RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous)
                .strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.5)
                .allowsHitTesting(false)
        }
        .contentShape(RoundedRectangle(cornerRadius: Tokens.Radius.m, style: .continuous))
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(CardText.label(item, saved: saved))
        .accessibilityIdentifier("feed_item_\(item.id)")
        .modifier(CardTap(isUnavailable: isUnavailable, explain: onUnavailable, open: onOpen))
        .modifier(CardMenu(
            state: item.state,
            // A show isn't finished as a whole: its episodes are (FR-004).
            onMarkFinished: item.show == nil ? onMarkFinished : nil,
            onMarkAllSeen: (item.show?.newCount ?? 0) > 0 ? onMarkAllSeen : nil,
            onSignIn: item.show?.needsSignIn == true ? onSignIn : nil,
            signInFailed: item.show?.hasCredentials == true,
            onFollow: item.followableFeed != nil ? onFollow : nil,
            onDelete: onDelete
        ))
        #if DEBUG
        .overlay(alignment: .topLeading) { PictureShownMarker(id: item.id, shown: shown) }
        #endif
        .task(id: CardPictureSource.colourKey(item)) { await loadKnownColours() }
    }

    /// Colours already worked out for this picture: memory at once, then disk off the main thread.
    private func loadKnownColours() async {
        guard let address = CardPictureSource.colourKey(item) else {
            palettes = nil
            return
        }
        if let remembered = colors.remembered(pictureAddress: address) {
            palettes = ThemePalettes(remembered)
            return
        }
        needsColours = true
        let colors = colors
        let known = await Task.detached(priority: .utility) { colors.known(pictureAddress: address) }.value
        if let known {
            palettes = ThemePalettes(known)
            needsColours = false
        }
    }

    private func learnColours(from image: UIImage) {
        guard needsColours, let address = CardPictureSource.colourKey(item), let sample = PixelSample(image) else { return }
        needsColours = false
        Task {
            do {
                let learned = try await colors.learn(
                    pictureAddress: address, pixels: sample.pixels, width: sample.width, height: sample.height
                )
                palettes = ThemePalettes(learned)
            } catch {
                AppModel.log.error("Card colours failed: \(String(describing: type(of: error)), privacy: .public)")
            }
        }
    }
}

private struct CardPicture: View {
    let item: FeedItem
    let palette: ThemePalette
    /// Behind the kind's glyph when there's no picture: vivid in light and dark, like artwork.
    let placeholder: ThemePalette
    let pipeline: ImagePipeline
    let isUnavailable: Bool
    let onShown: (UIImage, _ kept: Bool) -> Void
    let onFailed: () -> Void

    var body: some View {
        ZStack {
            placeholder.primary
            // The kind's glyph stays underneath, so a missing or slow picture never leaves a hole.
            // Media shows the play button there instead.
            if !CardText.isPlayable(item) {
                Image(CardText.kindAsset(item.kind))
                    .renderingMode(.template)
                    .resizable()
                    .frame(width: 48, height: 48)
                    .foregroundStyle(placeholder.onPrimary)
            }
            if let source = CardPictureSource(item), let request = Pictures.request(source.address) {
                LazyImage(request: request) { state in
                    if let image = state.image {
                        image.resizable().scaledToFill()
                    }
                }
                .pipeline(pipeline)
                .onCompletion { result in
                    switch result {
                    case .success(let response): onShown(response.image, source.kept)
                    case .failure: onFailed()
                    }
                }
                .grayscale(isUnavailable ? 1 : 0)
            }
            if CardText.isPlayable(item) { PlayButton() }
        }
        .frame(maxWidth: .infinity)
        .aspectRatio(16 / 9, contentMode: .fit)
        .clipped()
        .overlay(alignment: .bottomTrailing) {
            if let length = item.length {
                Badge(text: CardText.badge(length)).padding(Tokens.Spacing.xs)
            }
        }
        .overlay(alignment: .topTrailing) {
            if case .finished = onEnum(of: item.progress) {
                Image(systemName: "checkmark.circle.fill")
                    .font(.title3)
                    .foregroundStyle(.white, Badge.scrim)
                    .padding(Tokens.Spacing.xs)
            }
        }
        .overlay(alignment: .topLeading) {
            if isUnavailable {
                Badge(text: String(localized: "Unavailable")).padding(Tokens.Spacing.xs)
            } else if let show = item.show, show.needsSignIn {
                // Before the new count: nothing more arrives until the user signs in (FR-022).
                Badge(text: show.hasCredentials ? String(localized: "Sign-in failed") : String(localized: "Sign in"))
                    .padding(Tokens.Spacing.xs)
            } else if let show = item.show, show.newCount > 0 {
                Badge(text: String(localized: "\(Int(show.newCount)) new")).padding(Tokens.Spacing.xs)
            }
        }
        .overlay(alignment: .bottom) {
            if case .partial(let partial) = onEnum(of: item.progress), let fraction = partial.fraction?.doubleValue {
                ProgressBar(fraction: fraction, colour: palette.primary)
            }
        }
    }
}

/// Two thin layers above a show's picture, as a stack of episodes (research R12): the card reads as a
/// collection at a glance. Decorative: the label says "Podcast" or "Blog".
private struct ShowStack: View {
    let palette: ThemePalette

    var body: some View {
        VStack(spacing: 2) {
            palette.primary.opacity(0.45)
                .frame(height: 4)
                .padding(.horizontal, Tokens.Spacing.l)
            palette.primary.opacity(0.7)
                .frame(height: 4)
                .padding(.horizontal, Tokens.Spacing.s)
        }
        .padding(.top, 2)
        .padding(.bottom, 2)
        .accessibilityHidden(true)
    }
}

/// Where a card's picture comes from (feature 003, FR-015b): the picture kept with the item when its
/// file is there, else the web address. A kept file can be missing after a restore: then the web
/// address is used and the picture is kept again.
struct CardPictureSource {
    let address: String
    let kept: Bool

    init?(_ item: FeedItem) {
        if let path = item.keptPicturePath, FileManager.default.fileExists(atPath: path) {
            address = URL(fileURLWithPath: path).absoluteString
            kept = true
        } else if let web = item.pictureAddress {
            address = web
            kept = false
        } else {
            return nil
        }
    }

    /// The name a picture's remembered colours are kept under.
    static func colourKey(_ item: FeedItem) -> String? { item.pictureAddress ?? item.keptPicturePath }
}

/// A play button over videos, episodes and media files, as in feed apps (decorative: the card's label
/// already says what it is, and opening items comes later, FR-013).
private struct PlayButton: View {
    var body: some View {
        Image(systemName: "play.fill")
            .font(.system(size: 24, weight: .semibold))
            .foregroundStyle(.white)
            .frame(width: 56, height: 56)
            .background(Badge.scrim, in: Circle())
            .accessibilityHidden(true)
    }
}

/// Light text on a dark scrim: readable over any picture (white on 70 % black is at least 8:1).
private struct Badge: View {
    static let scrim = Color.black.opacity(0.7)
    let text: String

    var body: some View {
        Text(text)
            .font(.caption.weight(.semibold).monospacedDigit())
            .foregroundStyle(.white)
            .padding(.horizontal, Tokens.Spacing.xs)
            .padding(.vertical, 2)
            .background(Self.scrim, in: RoundedRectangle(cornerRadius: Tokens.Radius.s, style: .continuous))
            // Named so UI tests can recognise it: the contrast audit intermittently reports it as
            // "nearly passed", judging the white text against the picture around the scrim's rounded
            // corners. The audits skip it, so a change to these colours needs a contrast check by hand.
            // VoiceOver never reaches it: the card's own label already speaks the length.
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("card_badge")
    }
}

/// A thin bar along the picture's bottom edge; the track keeps it visible on light pictures. It fills
/// from the leading edge, so right-to-left languages mirror it, as on Android.
private struct ProgressBar: View {
    let fraction: Double
    let colour: Color

    var body: some View {
        GeometryReader { geometry in
            ZStack(alignment: .leading) {
                Badge.scrim
                colour.frame(width: geometry.size.width * min(max(fraction, 0), 1))
            }
        }
        .frame(height: 4)
    }
}

/// A picture downsampled to at most 128 px a side, ARGB row by row, for `CardColors.learn`.
private struct PixelSample {
    let pixels: KotlinIntArray
    let width: Int32
    let height: Int32

    init?(_ image: UIImage) {
        guard let cgImage = image.cgImage, cgImage.width > 0, cgImage.height > 0 else { return nil }
        let scale = min(1, 128 / CGFloat(max(cgImage.width, cgImage.height)))
        let width = max(1, Int(CGFloat(cgImage.width) * scale))
        let height = max(1, Int(CGFloat(cgImage.height) * scale))
        var buffer = [UInt32](repeating: 0, count: width * height)
        let drawn: Bool = buffer.withUnsafeMutableBytes { bytes in
            guard let space = CGColorSpace(name: CGColorSpace.sRGB),
                  let context = CGContext(
                      data: bytes.baseAddress, width: width, height: height, bitsPerComponent: 8,
                      bytesPerRow: width * 4, space: space,
                      bitmapInfo: CGImageAlphaInfo.premultipliedFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue
                  ) else { return false }
            context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))
            return true
        }
        guard drawn else { return nil }
        let pixels = KotlinIntArray(size: Int32(buffer.count))
        // Little-endian premultiplied-first is ARGB in each 32-bit value, the order the core expects.
        for (index, value) in buffer.enumerated() { pixels.set(index: Int32(index), value: Int32(bitPattern: value)) }
        self.pixels = pixels
        self.width = Int32(width)
        self.height = Int32(height)
    }
}

#if DEBUG
/// UI tests only (debug builds with `-metime-test-markers YES`): says whether a card's picture is on
/// screen, since the card itself is one element. Never present otherwise, so VoiceOver never sees it.
private struct PictureShownMarker: View {
    let id: String
    let shown: Bool

    var body: some View {
        if DebugOverrides.showsTestMarkers && shown {
            Color.clear
                .frame(width: 1, height: 1)
                .accessibilityElement()
                .accessibilityLabel(Text(verbatim: "picture"))
                .accessibilityIdentifier("picture_shown_\(id)")
        }
    }
}
#endif
