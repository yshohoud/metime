@preconcurrency import MeTimeCore
import SwiftUI

/// The content-colour engine's palettes as SwiftUI colours (T063). Every pair meets WCAG AA by
/// construction (FR-015b). Only tints and plain backgrounds use them: system materials such as
/// Liquid Glass are never overridden.
struct ThemePalette: Equatable {
    let background: Color
    let onBackground: Color
    let surface: Color
    let onSurface: Color
    let primary: Color
    let onPrimary: Color
    let container: Color
    let onContainer: Color

    init(_ palette: Palette) {
        background = Color(argb: palette.background)
        onBackground = Color(argb: palette.onBackground)
        surface = Color(argb: palette.surface)
        onSurface = Color(argb: palette.onSurface)
        primary = Color(argb: palette.primary)
        onPrimary = Color(argb: palette.onPrimary)
        container = Color(argb: palette.container)
        onContainer = Color(argb: palette.onContainer)
    }
}

struct ThemePalettes: Equatable {
    let light: ThemePalette
    let dark: ThemePalette

    init(_ palettes: ContentPalettes) {
        light = ThemePalette(palettes.light)
        dark = ThemePalette(palettes.dark)
    }

    func resolved(for scheme: ColorScheme) -> ThemePalette { scheme == .dark ? dark : light }

    /// The brand palettes from `Tokens.brandSeed`, built once.
    static let brand = ThemePalettes(ContentColorEngine(brandSeed: Int32(bitPattern: Tokens.brandSeed)).brand)
}

extension Color {
    init(argb: Int32) {
        let value = UInt32(bitPattern: argb)
        self.init(
            .sRGB,
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255,
            opacity: Double((value >> 24) & 0xFF) / 255
        )
    }
}

private struct PaletteKey: EnvironmentKey {
    static let defaultValue = ThemePalettes.brand.light
}

extension EnvironmentValues {
    /// The palette in use for the current colour scheme.
    var palette: ThemePalette {
        get { self[PaletteKey.self] }
        set { self[PaletteKey.self] = newValue }
    }
}

private struct MeTimeTheme: ViewModifier {
    let palettes: ThemePalettes
    @Environment(\.colorScheme) private var colorScheme

    func body(content: Content) -> some View {
        let palette = palettes.resolved(for: colorScheme)
        content
            .environment(\.palette, palette)
            .tint(palette.primary)
    }
}

extension View {
    /// Applies the MeTime palette for the current light or dark appearance (FR-012).
    func meTimeTheme(_ palettes: ThemePalettes = .brand) -> some View {
        modifier(MeTimeTheme(palettes: palettes))
    }
}
