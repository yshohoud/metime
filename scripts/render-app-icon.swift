// Renders design/app-icon.svg to the iOS 1024x1024 app icon (opaque PNG, as App Store Connect requires).
// Usage: swift scripts/render-app-icon.swift
import AppKit

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
let source = root.appendingPathComponent("design/app-icon.svg")
let output = root.appendingPathComponent("iosApp/MeTime/Resources/Assets.xcassets/AppIcon.appiconset/AppIcon-1024.png")
let side = 1024

guard let image = NSImage(contentsOf: source) else {
    FileHandle.standardError.write(Data("Could not read \(source.path)\n".utf8))
    exit(1)
}
guard let sRGB = CGColorSpace(name: CGColorSpace.sRGB), let context = CGContext(
    data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0,
    space: sRGB, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue
) else {
    FileHandle.standardError.write(Data("Could not create the bitmap\n".utf8))
    exit(1)
}
NSGraphicsContext.saveGraphicsState()
NSGraphicsContext.current = NSGraphicsContext(cgContext: context, flipped: false)
image.draw(in: NSRect(x: 0, y: 0, width: side, height: side))
NSGraphicsContext.restoreGraphicsState()
guard let rendered = context.makeImage(),
      let png = NSBitmapImageRep(cgImage: rendered).representation(using: .png, properties: [:]) else {
    FileHandle.standardError.write(Data("Could not encode the PNG\n".utf8))
    exit(1)
}
do {
    try png.write(to: output)
} catch let error as CocoaError {
    FileHandle.standardError.write(Data("Could not write \(output.path): \(error.localizedDescription)\n".utf8))
    exit(1)
}
print("Wrote \(output.path)")
