// Generated from design/tokens.json by ./gradlew generateTokens. Don't edit.
import CoreGraphics

enum Tokens {
    static let brandSeed: UInt32 = 0xFF515EE7

    enum Spacing {
        static let xxs: CGFloat = 4
        static let xs: CGFloat = 8
        static let s: CGFloat = 12
        static let m: CGFloat = 16
        static let l: CGFloat = 24
        static let xl: CGFloat = 32
        static let xxl: CGFloat = 48
    }

    enum Radius {
        static let s: CGFloat = 8
        static let m: CGFloat = 16
        static let l: CGFloat = 28
        static let xl: CGFloat = 40
    }

    enum Layout {
        static let readableWidth: CGFloat = 640
        static let illustrationSize: CGFloat = 180
    }

    enum Links {
        static let privacyPolicy = "https://example.com/metime/privacy"
        static let support = "https://example.com/metime/support"
    }

    enum Motion {
        static let short: Double = 0.15
        static let medium: Double = 0.3
        static let long: Double = 0.5
        static let entranceStagger: Double = 0.06
    }
}
