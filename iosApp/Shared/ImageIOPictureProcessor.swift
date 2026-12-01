import Foundation
import ImageIO
import MeTimeCore
import UniformTypeIdentifiers

/// Kept pictures on iOS (feature 003, FR-015b): ImageIO reads the size first and refuses pictures
/// over a pixel limit, makes a downsampled thumbnail at card size and encodes JPEG. Used by the app
/// and the Share Extension.
final class ImageIOPictureProcessor: NSObject, PictureProcessor {
    /// Larger pictures are refused rather than decoded (Constitution X): 100 megapixels.
    private static let maxPixels = 100_000_000
    private static let quality = 0.82

    func cardJpeg(encoded: KotlinByteArray, maxSide: Int32) -> KotlinByteArray? {
        let data = encoded.toData()
        let options = [kCGImageSourceShouldCache: false] as CFDictionary
        guard let source = CGImageSourceCreateWithData(data as CFData, options),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int,
              let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width * height <= Self.maxPixels
        else { return nil }
        let thumbnailOptions = [
            kCGImageSourceCreateThumbnailFromImageAlways: true,
            kCGImageSourceCreateThumbnailWithTransform: true,
            kCGImageSourceThumbnailMaxPixelSize: min(Int(maxSide), max(width, height)),
        ] as CFDictionary
        guard let thumbnail = CGImageSourceCreateThumbnailAtIndex(source, 0, thumbnailOptions) else { return nil }
        let output = NSMutableData()
        guard let destination = CGImageDestinationCreateWithData(output, UTType.jpeg.identifier as CFString, 1, nil)
        else { return nil }
        CGImageDestinationAddImage(destination, thumbnail, [kCGImageDestinationLossyCompressionQuality: Self.quality] as CFDictionary)
        guard CGImageDestinationFinalize(destination) else { return nil }
        return (output as Data).toKotlinByteArray()
    }
}

extension KotlinByteArray {
    func toData() -> Data { Bytes.shared.toData(bytes: self) }
}

extension Data {
    func toKotlinByteArray() -> KotlinByteArray { Bytes.shared.fromData(data: self) }
}
