// Cuts design/app-icon.jpg into the iOS 1024x1024 app icon (opaque PNG, as App Store Connect requires),
// the Android adaptive icon's picture layer (one WebP per density) and the iOS launch picture.
// Usage: swift scripts/render-app-icon.swift   (needs cwebp: brew install webp)
import AppKit

/// A square of the picture, in its pixels, from its top left corner.
struct Crop {
    let centerX: CGFloat
    let centerY: CGFloat
    let side: CGFloat

    var rect: CGRect { CGRect(x: centerX - side / 2, y: centerY - side / 2, width: side, height: side) }
}

/// The picture's white rounded tile. Outside it is a grey shadow, which the icons replace with white.
/// The tile's white, which also fills around it.
let tileRect = CGRect(x: 103, y: 103, width: 818, height: 818)
let tileCornerRadius: CGFloat = 164
let tileWhite = CGColor(srgbRed: 1, green: 254 / 255, blue: 1, alpha: 1)
/// The icons trim the tile's soft edge, so no seam shows against the white around it.
let iconTileInset: CGFloat = 4

/// The swirl with a little white around it; iOS rounds the corners off.
let visibleCrop = Crop(centerX: 512, centerY: 511, side: 760)
/// Android shows only the middle 72 of the layer's 108 dp, masked to a circle: the swirl fits a 750 px circle.
let androidVisibleSide: CGFloat = 750
let androidCrop = Crop(centerX: 512, centerY: 511, side: androidVisibleSide * 108 / 72)
let androidDensities: [String: CGFloat] = ["mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4]

/// The iOS launch screen shows the picture's whole rounded tile on navy. Android's splash screen shows the
/// launcher icon.
let tileCrop = Crop(centerX: tileRect.midX, centerY: tileRect.midY, side: tileRect.width)
let iosSplashTileSide: CGFloat = 220

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
let source = root.appendingPathComponent("design/app-icon.jpg")
let iosOutput = root.appendingPathComponent(
    "iosApp/MeTime/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png"
)
let iosSplash = root.appendingPathComponent(
    "iosApp/MeTime/Resources/Assets.xcassets/LaunchPicture.imageset"
)
let androidResources = root.appendingPathComponent("androidApp/src/main/res")

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data("\(message)\n".utf8))
    exit(1)
}

/// Draws the picture's tile so that `crop` fills a `side` × `side` bitmap; outside the tile is `fill`,
/// or transparent without one.
func draw(_ picture: CGImage, crop: Crop, side: Int, tileClip: CGPath, fill: CGColor?) -> CGImage {
    guard let sRGB = CGColorSpace(name: CGColorSpace.sRGB),
          let context = CGContext(
              data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0, space: sRGB,
              bitmapInfo: (fill == nil ? CGImageAlphaInfo.premultipliedLast : .noneSkipLast).rawValue
          )
    else { fail("Could not create the bitmap") }
    context.interpolationQuality = .high
    if let fill {
        context.setFillColor(fill)
        context.fill(CGRect(x: 0, y: 0, width: side, height: side))
    }
    let height = CGFloat(picture.height)
    let scale = CGFloat(side) / crop.side
    // Core Graphics counts from the bottom left; the crops count from the top left.
    context.scaleBy(x: scale, y: scale)
    context.translateBy(x: -crop.rect.minX, y: -(height - crop.rect.maxY))
    context.addPath(tileClip)
    context.clip()
    context.draw(picture, in: CGRect(x: 0, y: 0, width: CGFloat(picture.width), height: height))
    guard let image = context.makeImage() else { fail("Could not draw the picture") }
    return image
}

/// A rounded square in the picture's bottom-left coordinates.
func roundedPath(_ rect: CGRect, radius: CGFloat, pictureHeight: CGFloat) -> CGPath {
    let flipped = CGRect(x: rect.minX, y: pictureHeight - rect.maxY, width: rect.width, height: rect.height)
    return CGPath(roundedRect: flipped, cornerWidth: radius, cornerHeight: radius, transform: nil)
}

func png(_ image: CGImage) -> Data {
    guard let data = NSBitmapImageRep(cgImage: image).representation(using: .png, properties: [:]) else {
        fail("Could not encode the PNG")
    }
    return data
}

/// The icons: the tile on white, so no shadow shows when the system rounds them.
func renderIcon(_ picture: CGImage, crop: Crop, side: Int) -> Data {
    let tile = roundedPath(
        tileRect.insetBy(dx: iconTileInset, dy: iconTileInset), radius: tileCornerRadius - iconTileInset,
        pictureHeight: CGFloat(picture.height)
    )
    return png(draw(picture, crop: crop, side: side, tileClip: tile, fill: tileWhite))
}

/// The splash tile, `tileSide` wide in the middle of a transparent square `side` wide.
func renderTile(_ picture: CGImage, crop: Crop, cornerRadius: CGFloat, tileSide: CGFloat, side: Int) -> Data {
    let tile = roundedPath(crop.rect, radius: cornerRadius, pictureHeight: CGFloat(picture.height))
    let canvas = crop.side * CGFloat(side) / tileSide
    let padded = Crop(centerX: crop.centerX, centerY: crop.centerY, side: canvas)
    return png(draw(picture, crop: padded, side: side, tileClip: tile, fill: nil))
}

func writeWebP(_ png: Data, to output: URL) throws {
    let temporary = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).png")
    try png.write(to: temporary)
    defer { try? FileManager.default.removeItem(at: temporary) }
    let cwebp = Process()
    cwebp.executableURL = URL(fileURLWithPath: "/usr/bin/env")
    cwebp.arguments = ["cwebp", "-quiet", "-q", "90", "-m", "6", temporary.path, "-o", output.path]
    do {
        try cwebp.run()
    } catch let error as CocoaError {
        fail("Could not run cwebp (install it with: brew install webp): \(error.localizedDescription)")
    }
    cwebp.waitUntilExit()
    guard cwebp.terminationStatus == 0 else { fail("cwebp failed with status \(cwebp.terminationStatus)") }
}

guard let data = try? Data(contentsOf: source), let picture = NSBitmapImageRep(data: data)?.cgImage else {
    fail("Could not read \(source.path)")
}
// Every crop above is in the pixels of a 1024 px picture.
guard picture.width == 1024, picture.height == 1024 else {
    fail("\(source.lastPathComponent) must be 1024 x 1024 px; the crops in this script are measured for that size")
}
do {
    try renderIcon(picture, crop: visibleCrop, side: 1024).write(to: iosOutput)
    print("Wrote \(iosOutput.path)")
    for scale in 1 ... 3 {
        let side = iosSplashTileSide * CGFloat(scale)
        let output = iosSplash.appendingPathComponent("LaunchPicture@\(scale)x.png")
        let tile = renderTile(
            picture, crop: tileCrop, cornerRadius: tileCornerRadius, tileSide: side, side: Int(side)
        )
        try tile.write(to: output)
        print("Wrote \(output.path)")
    }
    for (density, scale) in androidDensities {
        let icon = androidResources.appendingPathComponent("mipmap-\(density)/ic_launcher_foreground.webp")
        try FileManager.default.createDirectory(
            at: icon.deletingLastPathComponent(), withIntermediateDirectories: true
        )
        try writeWebP(renderIcon(picture, crop: androidCrop, side: Int(108 * scale)), to: icon)
        print("Wrote \(icon.path)")
    }
} catch let error as CocoaError {
    fail("Could not write the icons: \(error.localizedDescription)")
}
