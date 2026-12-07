import CoreText
import SwiftUI

/// Pixelify Sans (SIL OFL 1.1, art/fonts), the game's only typeface: it matches the pixel art.
/// The TTFs ship in RRNet's resources and are registered at first use, so the apps need no
/// Info.plist entries. Use `.font(.px(.caption, .bold))` or `.font(.px(size: 20, .bold))`.
public enum PixelFont {
    private static let registered: Bool = {
        for name in ["Regular", "Medium", "SemiBold", "Bold"] {
            if let url = Bundle.module.url(forResource: "PixelifySans-\(name)", withExtension: "ttf", subdirectory: "Fonts") {
                CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
            }
        }
        return true
    }()

    /// Pixelify Sans draws "fi", "fl", "ff", "ffi" and "ffl" as ligatures that read as an "A" ("3 more All a bracket",
    /// "Arst", "ConAguration"). Core Text turns optional ligatures off when the tracking isn't zero, so every SwiftUI
    /// screen gets this much tracking (`pixelText()` at each app's root; far below a pixel at any size). Tracking,
    /// unlike a `Font` built from a CTFont with the `liga` feature off, keeps `.px`'s Dynamic Type scaling and the
    /// screens' `dynamicTypeSize` caps. Measurements with Core Text pass `kCTLigatureAttributeName: 0` instead.
    public static let ligaturesOffTracking: CGFloat = 0.001

    /// Call before creating text that names the font directly (SpriteKit labels).
    public static func register() { _ = registered }

    /// PostScript name for a weight (the four static weights we ship).
    public static func name(_ weight: Font.Weight) -> String {
        register()
        switch weight {
        case .bold, .heavy, .black: return "PixelifySans-Bold"
        case .semibold: return "PixelifySans-SemiBold"
        case .medium: return "PixelifySans-Medium"
        default: return "PixelifySans-Regular"
        }
    }

    /// Default point size of each text style (Dynamic Type scales from here).
    static func size(_ style: Font.TextStyle) -> CGFloat {
        switch style {
        case .largeTitle: return 34
        case .title: return 28
        case .title2: return 22
        case .title3: return 20
        case .headline, .body: return 17
        case .callout: return 16
        case .subheadline: return 15
        case .footnote: return 13
        case .caption: return 12
        case .caption2: return 11
        @unknown default: return 17
        }
    }
}

public extension View {
    /// Pixelify Sans without its ligatures for every text inside (sheets and covers included): apply once at the
    /// app's root. A `Text` with its own `.tracking` keeps it (and has no ligatures either); use `.tracking`, not
    /// `.kerning`: SwiftUI lets this tracking win over a kerning.
    func pixelText() -> some View { tracking(PixelFont.ligaturesOffTracking) }
}

public extension Font {
    /// Pixelify Sans at a text style's size, scaling with Dynamic Type.
    static func px(_ style: Font.TextStyle, _ weight: Font.Weight? = nil) -> Font {
        let w = weight ?? (style == .headline ? .semibold : .regular)
        return .custom(PixelFont.name(w), size: PixelFont.size(style), relativeTo: style)
    }

    /// Pixelify Sans at a fixed size (scales with Dynamic Type relative to body).
    static func px(size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        .custom(PixelFont.name(weight), size: size, relativeTo: .body)
    }
}
