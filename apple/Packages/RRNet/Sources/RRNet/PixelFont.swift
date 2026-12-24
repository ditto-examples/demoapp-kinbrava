import CoreText
import SwiftUI

/// Kinbrava Pixel uses Jersey 10 with custom arcade capitals and tabular digits (SIL OFL 1.1).
/// The TTFs ship in RRNet's resources and are registered at first use, so the apps need no
/// Info.plist entries. Use `.font(.px(.caption, .bold))` or `.font(.px(size: 20, .bold))`.
public enum PixelFont {
    private static let registered: Bool = {
        for name in ["KinbravaPixel-Regular", "KinbravaPixel-Bold"] {
            if let url = Bundle.module.url(forResource: name, withExtension: "ttf", subdirectory: "Fonts") {
                CTFontManagerRegisterFontsForURL(url as CFURL, .process, nil)
            }
        }
        return true
    }()

    /// Keep optional ligatures disabled in both SwiftUI and Core Text measurements.
    /// Nonzero tracking does this without changing Dynamic Type scaling.
    public static let ligaturesOffTracking: CGFloat = 0.001

    /// Call before creating text that names the font directly (SpriteKit labels).
    public static func register() { _ = registered }

    /// SwiftUI and SpriteKit share the same two registered faces.
    public static func name(_ weight: Font.Weight) -> String {
        register()
        return [.semibold, .bold, .heavy, .black].contains(weight) ? "KinbravaPixel-Bold" : "KinbravaPixel-Regular"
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
    /// Kinbrava Pixel without its ligatures for every text inside (sheets and covers included): apply once at the
    /// app's root. A `Text` with its own `.tracking` keeps it (and has no ligatures either); use `.tracking`, not
    /// `.kerning`: SwiftUI lets this tracking win over a kerning.
    func pixelText() -> some View { tracking(PixelFont.ligaturesOffTracking) }
}

public extension Font {
    /// Kinbrava Pixel at a text style's size, scaling with Dynamic Type.
    static func px(_ style: Font.TextStyle, _ weight: Font.Weight? = nil) -> Font {
        let w = weight ?? (style == .headline ? .semibold : .regular)
        return .custom(PixelFont.name(w), size: PixelFont.size(style), relativeTo: style)
    }

    /// Kinbrava Pixel at a fixed size (scales with Dynamic Type relative to body).
    static func px(size: CGFloat, _ weight: Font.Weight = .regular) -> Font {
        .custom(PixelFont.name(weight), size: size, relativeTo: .body)
    }
}
