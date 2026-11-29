import SwiftUI

/// Dynamic Type text styles only, so every size follows the user's text size (FR-014). Headlines
/// are heavier and rounded for a more expressive look than the system default.
extension Font {
    static let meTimeDisplay = Font.system(.largeTitle, design: .rounded, weight: .heavy)
    static let meTimeHeadline = Font.system(.title, design: .rounded, weight: .heavy)
    static let meTimeTitle = Font.system(.title3, design: .rounded, weight: .bold)
    static let meTimeBody = Font.body
    static let meTimeLabel = Font.subheadline.weight(.semibold)
}
