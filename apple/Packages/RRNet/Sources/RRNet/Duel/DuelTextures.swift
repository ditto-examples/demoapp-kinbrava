import CoreGraphics
import CoreText
import SpriteKit
import SwiftUI

/// The duel scene's textures (plan 2026-12-04 Task 9), each made once from the existing art loaders (`Portraits`,
/// `BackgroundArt`, `CardArt`, `UIArt`) and kept for the process. Pixel art draws with `.nearest`; portraits are drawn
/// round once (the SwiftUI `PortraitBadge`'s circle) and smoothed (`.linear`), as the SwiftUI badge smooths the small
/// sizes the duel uses. Plus the effects' white disc (decision 4), tinted by the sprite that draws it (Task 10).
@MainActor
enum DuelTextures {
    private static var cache: [String: SKTexture] = [:]
    private static var missing: Set<String> = []

    private static func cached(_ key: String, filtering: SKTextureFilteringMode, make: () -> CGImage?) -> SKTexture? {
        if let t = cache[key] { return t }
        if missing.contains(key) { return nil }
        guard let cg = make() else { missing.insert(key); return nil }
        let t = SKTexture(cgImage: cg)
        t.filteringMode = filtering
        cache[key] = t
        return t
    }

    /// An arena's backdrop (`background_arena_<id>`, by `ArenaStage.wing`).
    static func backdrop(wing: String) -> SKTexture? {
        cached("bg." + wing, filtering: .nearest) { BackgroundArt.cgImage(wing: wing) }
    }

    /// A card's picture (`card_<id>`), nil until the set is installed.
    static func cardArt(_ cardID: String) -> SKTexture? {
        cached("card." + cardID, filtering: .nearest) { CardArt.cgImage(cardID: cardID) }
    }

    /// A UI frame (`message_frame`, `card_frame_<kind>`, `you_card_frame`, `hero_card_frame`) with its 9-slice.
    static func ui(_ id: String) -> (texture: SKTexture, slice: UIArt.NineSlice)? {
        guard let slice = UIArt.nineSlice(id), let t = cached("ui." + id, filtering: .nearest, make: { UIArt.cgImage(id) }) else { return nil }
        return (t, slice)
    }

    /// A portrait cut round (nil when it isn't installed: the caller draws the coloured initial); `grey` without colour
    /// (made once, as the colour one).
    static func portrait(_ id: Int, grey: Bool = false) -> SKTexture? {
        cached("portrait.\(id)\(grey ? ".grey" : "")", filtering: .linear) {
            guard let cg = Portraits.cgImage(id) else { return nil }
            let side = min(cg.width, cg.height)
            guard let ctx = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            else { return nil }
            let box = CGRect(x: 0, y: 0, width: side, height: side)
            ctx.addEllipse(in: box)
            ctx.clip()
            ctx.interpolationQuality = .none
            ctx.draw(cg, in: CGRect(x: (side - cg.width) / 2, y: (side - cg.height) / 2, width: cg.width, height: cg.height))
            if grey {
                // A grey of no saturation over it in the saturation blend: the picture's lightness, no colour.
                ctx.setBlendMode(.saturation)
                ctx.setFillColor(CGColor(gray: 0.5, alpha: 1))
                ctx.fill(box)
            }
            return ctx.makeImage()
        }
    }

    /// `color` without its colour (its luminance as grey), for a portrait's ring and initial drawn grey.
    static func greyed(_ color: SKColor) -> SKColor {
        guard let c = color.cgColor.converted(to: CGColorSpaceCreateDeviceRGB(), intent: .defaultIntent, options: nil),
              let p = c.components, p.count >= 3 else { return color }
        let l = 0.2126 * p[0] + 0.7152 * p[1] + 0.0722 * p[2]
        return SKColor(red: l, green: l, blue: l, alpha: c.alpha)
    }

    /// The booth stage's art (plan 2026-12-04 Task 11, fix 1): the arena aspect-filled into `size` points and cut to a
    /// rounded rect of `corner`, drawn once at `pixelsPerPoint` with hard pixels, so the scene needs no crop node. Only the
    /// last one is kept (it is as big as the stage).
    static func roundedBackdrop(wing: String, size: CGSize, corner: CGFloat, pixelsPerPoint: CGFloat) -> SKTexture? {
        let key = "\(wing)|\(size.width)x\(size.height)|\(corner)|\(pixelsPerPoint)"
        if let last = lastRounded, last.key == key { return last.texture }
        guard let cg = BackgroundArt.cgImage(wing: wing), size.width > 0, size.height > 0 else { return nil }
        // At most 4096 pixels a side (a 13-inch iPad's stage at 2x is about 2000).
        let ppp = min(pixelsPerPoint, 4096 / max(size.width, size.height))
        let pw = Int(ceil(size.width * ppp)), ph = Int(ceil(size.height * ppp))
        guard let ctx = CGContext(data: nil, width: pw, height: ph, bitsPerComponent: 8, bytesPerRow: 0,
                                  space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return nil }
        let box = CGRect(x: 0, y: 0, width: pw, height: ph)
        let r = min(corner * ppp, box.width / 2, box.height / 2)
        ctx.addPath(CGPath(roundedRect: box, cornerWidth: r, cornerHeight: r, transform: nil))
        ctx.clip()
        ctx.interpolationQuality = .none
        let f = max(CGFloat(pw) / CGFloat(cg.width), CGFloat(ph) / CGFloat(cg.height))
        let w = CGFloat(cg.width) * f, h = CGFloat(cg.height) * f
        ctx.draw(cg, in: CGRect(x: (CGFloat(pw) - w) / 2, y: (CGFloat(ph) - h) / 2, width: w, height: h))
        guard let image = ctx.makeImage() else { return nil }
        let t = SKTexture(cgImage: image)
        t.filteringMode = .linear
        lastRounded = (key, t)
        return t
    }

    private static var lastRounded: (key: String, texture: SKTexture)?

    /// The effects' disc (decision 4): a white disc, 64 px, smoothed, tinted with `color` / `colorBlendFactor` 1.
    static var disc: SKTexture {
        cached("fx.disc", filtering: .linear) {
            let side = 64
            guard let ctx = CGContext(data: nil, width: side, height: side, bitsPerComponent: 8, bytesPerRow: 0,
                                      space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            else { return nil }
            ctx.setFillColor(CGColor(red: 1, green: 1, blue: 1, alpha: 1))
            ctx.fillEllipse(in: CGRect(x: 1, y: 1, width: side - 2, height: side - 2))
            return ctx.makeImage()
        }!
    }

    /// The part of `texture` an aspect-filled box of `size` shows (SwiftUI's `scaledToFill`, clipped), zoomed `zoom`× from the
    /// bottom centre when `zoom` > 1 (`ArenaArtView`'s `scaleEffect(zoom, anchor: .bottom)`), else centred.
    static func fill(_ texture: SKTexture, size: CGSize, zoom: CGFloat = 1) -> SKTexture {
        let t = texture.size()
        guard t.width > 0, t.height > 0, size.width > 0, size.height > 0 else { return texture }
        let scale = max(size.width / t.width, size.height / t.height) * zoom
        let w = min(1, size.width / (t.width * scale)), h = min(1, size.height / (t.height * scale))
        // Texture space is y-up: the bottom-anchored zoom keeps the picture's bottom.
        let rect = CGRect(x: (1 - w) / 2, y: zoom > 1 ? 0 : (1 - h) / 2, width: w, height: h)
        let cropped = SKTexture(rect: rect, in: texture)
        cropped.filteringMode = texture.filteringMode
        return cropped
    }
}

/// The duel's colours as SpriteKit colours, from the SwiftUI palette.
@MainActor
enum DuelColors {
    static let text = SKColor(Palette.text)
    static let muted = SKColor(Palette.muted)
    static let gold = SKColor(Palette.gold)
    static let warn = SKColor(Palette.warn)
    static let ok = SKColor(Palette.ok)
    static let panel = SKColor(Palette.panel)
    static let background = SKColor(Palette.background)
    static let edge = SKColor(arenaEdge)
    static let amber = SKColor(arenaMessageAmber)
    static let blood = SKColor(red: 0.85, green: 0.25, blue: 0.25, alpha: 1)
    static func of(_ c: Color) -> SKColor { SKColor(c) }
}

/// Kinbrava Pixel text in the scene: line heights and the shrink-to-fit the SwiftUI views get from `minimumScaleFactor`.
@MainActor
enum DuelType {
    private static var lineHeights: [String: CGFloat] = [:]

    /// A line's height at `size` (ascent + descent + leading), as SwiftUI lays a one-line `Text` out.
    static func lineHeight(_ size: CGFloat, _ weight: Font.Weight = .regular) -> CGFloat {
        let key = "\(weight == .bold || weight == .heavy ? "b" : "r")\(size)"
        if let h = lineHeights[key] { return h }
        let font = CTFontCreateWithName(PixelFont.name(weight) as CFString, size, nil)
        let h = ceil(CTFontGetAscent(font) + CTFontGetDescent(font) + CTFontGetLeading(font))
        lineHeights[key] = h
        return h
    }

    /// A one-line width at `size`, no ligatures (as drawn).
    static func width(_ text: String, _ size: CGFloat, _ weight: Font.Weight = .regular) -> CGFloat {
        CardRulesText.longestWordWidth(text, size: size, weight: weight, wholeLine: true)
    }

    /// A Kinbrava Pixel label, vertically centred on its position.
    static func label(_ weight: Font.Weight, _ size: CGFloat, _ color: SKColor, _ align: SKLabelHorizontalAlignmentMode = .left) -> PixelLabel {
        PixelFont.register()
        let l = PixelLabel()
        l.fontName = PixelFont.name(weight)
        l.fontSize = size
        l.fontColor = color
        l.horizontalAlignmentMode = align
        l.verticalAlignmentMode = .center
        return l
    }

    /// Sets `text` at `size`, shrunk (down to `minScale`) so one line fits `maxWidth` (`lineLimit(1)` +
    /// `minimumScaleFactor`). Measures only when the text, size or width changed (`userData` keeps the last).
    static func fit(_ l: PixelLabel, _ text: String, size: CGFloat, maxWidth: CGFloat, minScale: CGFloat, weight: Font.Weight = .regular) {
        let key = "\(text)|\(size)|\(maxWidth)|\(minScale)" as NSString
        if let last = l.userData?["fit"] as? NSString, last == key { return }
        let w = width(text, size, weight)
        let s = w > maxWidth && w > 0 ? max(minScale, maxWidth / w * 0.98) : 1
        l.text = text
        l.fontSize = size * s
        if l.userData == nil { l.userData = NSMutableDictionary() }
        l.userData?["fit"] = key
    }
}

/// Text straight on the arena art with the SwiftUI `onArtText()` look: a hard black shadow 1.5 pt below, no blur.
@MainActor
final class ArtLabel: SKNode {
    let main: PixelLabel
    private let shadow: PixelLabel

    init(_ weight: Font.Weight, _ size: CGFloat, _ color: SKColor, _ align: SKLabelHorizontalAlignmentMode = .left, name: String? = nil) {
        main = DuelType.label(weight, size, color, align)
        shadow = DuelType.label(weight, size, .black, align)
        super.init()
        main.name = name
        shadow.position = CGPoint(x: 0, y: -1.5)
        addOrdered(shadow)
        addOrdered(main)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    var text: String? {
        get { main.text }
        set { main.text = newValue; shadow.text = newValue }
    }

    func fit(_ text: String, size: CGFloat, maxWidth: CGFloat, minScale: CGFloat, weight: Font.Weight) {
        DuelType.fit(main, text, size: size, maxWidth: maxWidth, minScale: minScale, weight: weight)
        DuelType.fit(shadow, text, size: size, maxWidth: maxWidth, minScale: minScale, weight: weight)
    }
}

/// Shapes in a top-left box (the scene builds in y-down terms: a node's origin is its top-left corner, y negative down).
@MainActor
enum DuelShape {
    static func rect(_ w: CGFloat, _ h: CGFloat, radius: CGFloat = 0, fill: SKColor? = nil, stroke: SKColor? = nil,
                     line: CGFloat = 0, inset: CGFloat = 0) -> SKShapeNode {
        let r = CGRect(x: inset, y: -h + inset, width: max(0, w - 2 * inset), height: max(0, h - 2 * inset))
        let s = radius > 0 ? SKShapeNode(rect: r, cornerRadius: min(radius, r.width / 2, r.height / 2)) : SKShapeNode(rect: r)
        s.fillColor = fill ?? .clear
        s.strokeColor = stroke ?? .clear
        s.lineWidth = stroke == nil ? 0 : line
        s.isAntialiased = true
        return s
    }

    /// A rounded box's path in the same top-left terms (for bars that change width).
    static func path(_ w: CGFloat, _ h: CGFloat, radius: CGFloat) -> CGPath {
        let r = CGRect(x: 0, y: -h, width: max(0, w), height: h)
        let rr = min(radius, r.width / 2, r.height / 2)
        return CGPath(roundedRect: r, cornerWidth: rr, cornerHeight: rr, transform: nil)
    }

    /// The gem's octagon (`Octagon`) centred on the origin.
    static func octagon(_ side: CGFloat, fill: SKColor) -> SKShapeNode {
        let h = side / 2, c = side * 0.3
        let p = CGMutablePath()
        p.move(to: CGPoint(x: -h + c, y: h))
        p.addLine(to: CGPoint(x: h - c, y: h)); p.addLine(to: CGPoint(x: h, y: h - c)); p.addLine(to: CGPoint(x: h, y: -h + c))
        p.addLine(to: CGPoint(x: h - c, y: -h)); p.addLine(to: CGPoint(x: -h + c, y: -h)); p.addLine(to: CGPoint(x: -h, y: -h + c))
        p.addLine(to: CGPoint(x: -h, y: h - c)); p.closeSubpath()
        let s = SKShapeNode(path: p)
        s.fillColor = fill
        s.strokeColor = .clear
        s.lineWidth = 0
        return s
    }
}

extension SKNode {
    /// Adds `child` over the children added before it. The duel's `SKView` ignores sibling order (`ignoresSiblingOrder`),
    /// so the add order becomes a z step of 0.01 on top of the child's own `zPosition`.
    func addOrdered(_ child: SKNode) {
        child.zPosition += CGFloat(children.count) * 0.01
        addChild(child)
    }
}
