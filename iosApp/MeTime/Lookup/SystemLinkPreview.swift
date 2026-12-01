@preconcurrency import MeTimeCore
import Foundation
import LinkPresentation
import UIKit

/// Step 3 of the details lookup on iOS (research.md R6b): the system link-preview service, given
/// nothing but the item's link. Runs in the app, never in the Share Extension.
@MainActor
enum SystemLinkPreview {
    static func fetch(_ address: String) async -> FetchResponse {
        guard let url = URL(string: address) else { return FetchResponseFailure(kind: .blockedRedirect) }
        let provider = LPMetadataProvider()
        provider.timeout = 10
        provider.shouldFetchSubresources = true
        do {
            let metadata = try await provider.startFetchingMetadata(for: url)
            let image = await loadImage(metadata.imageProvider)
            return FetchResponseSystemPreview(title: metadata.title, image: image?.toKotlinByteArray())
        } catch let error as LPError {
            return FetchResponseFailure(kind: error.code == .metadataFetchTimedOut ? .timeout : .network)
        } catch {
            AppModel.log.info("The system link preview failed: \(String(describing: type(of: error)), privacy: .public)")
            return FetchResponseFailure(kind: .network)
        }
    }

    private static func loadImage(_ provider: NSItemProvider?) async -> Data? {
        guard let provider, provider.canLoadObject(ofClass: UIImage.self) else { return nil }
        return await withCheckedContinuation { continuation in
            _ = provider.loadObject(ofClass: UIImage.self) { image, _ in
                continuation.resume(returning: (image as? UIImage)?.jpegData(compressionQuality: 0.9))
            }
        }
    }
}
