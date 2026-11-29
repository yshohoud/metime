import SwiftUI
import UIKit

extension ShapeStyle where Self == Color {
    /// Secondary text that keeps WCAG AA (4.5:1) on grouped backgrounds in light and dark, and
    /// isn't tinted inside buttons. The system's secondary falls just short (contrast audit).
    static var readableSecondary: Color {
        Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(white: 0.78, alpha: 1)
                : UIColor(white: 0.30, alpha: 1)
        })
    }
}

extension ShapeStyle where Self == Color {
    /// A red for destructive text that meets WCAG AA; system red is about 4:1 on white.
    static var readableDestructive: Color {
        Color(uiColor: UIColor { traits in
            traits.userInterfaceStyle == .dark
                ? UIColor(red: 1.0, green: 0.45, blue: 0.42, alpha: 1)
                : UIColor(red: 0.75, green: 0.11, blue: 0.11, alpha: 1)
        })
    }
}
