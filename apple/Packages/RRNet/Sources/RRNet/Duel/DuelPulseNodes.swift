import RRFormat
import SpriteKit

// The pulsing rings and outlines that stay with their cards (plan 2026-12-04 Task 10): the weakness halo and the shields
// round a portrait, the INCOMING! outline, the target ring, the drop rings and the drag aura. How each looks at a moment is
// the module's (`FxEngine.pulse`: alpha, pad, thickness, corner radius, colour, visible); these nodes only draw it. Each is
// built once with its card and moved by scale and alpha, so a frame makes no path and no colour.

/// A ring round a portrait: radius = the portrait's radius + the pulse's pad.
@MainActor
final class PulseRingNode: SKShapeNode {
    private var rgb: UInt32 = .max

    override init() {
        super.init()
        path = FxPaths.circle
        fillColor = .clear
        isAntialiased = true
        isHidden = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// Shows `style` round a portrait of `radius` (points); hides it for nil or a style that isn't visible.
    func apply(_ style: FxRing?, radius: CGFloat) {
        guard let style, style.visible else { if !isHidden { isHidden = true }; return }
        if style.rgb != rgb { rgb = style.rgb; strokeColor = FxColor.of(style.rgb) }
        let scale = max(0.001, (radius + style.pad) / FxPaths.pathRadius)
        if xScale != scale || yScale != scale { setScale(scale) }
        let line = style.thickness / scale
        if lineWidth != line { lineWidth = line }
        let a = FxColor.alpha(style.alpha)
        if alpha != a { alpha = a }
        if isHidden { isHidden = false }
    }
}

/// A rounded outline round a box (a card, the INCOMING! pill): built for the box's size with the pulse's corner radius,
/// grown by the pulse's pad with a scale about the box's centre.
@MainActor
final class PulseOutlineNode: SKShapeNode {
    private(set) var box: CGSize = .zero
    private var corner: CGFloat = -1
    private var rgb: UInt32 = .max

    override init() {
        super.init()
        fillColor = .clear
        isAntialiased = true
        isHidden = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The box the outline goes round, centred on the node's position. A new size or corner makes a new path (at layout,
    /// or when the INCOMING! card changes), never per frame.
    func set(box size: CGSize, corner c: CGFloat) {
        guard size != box || c != corner else { return }
        box = size
        corner = c
        let r = min(c, size.width / 2, size.height / 2)
        path = CGPath(roundedRect: CGRect(x: -size.width / 2, y: -size.height / 2, width: size.width, height: size.height),
                      cornerWidth: max(0, r), cornerHeight: max(0, r), transform: nil)
    }

    /// Shows `style` (nil or not visible: hidden). With `cornerFromStyle`, the style's corner radius is used (built once
    /// per value).
    func apply(_ style: FxRing?, cornerFromStyle: Bool = true) {
        guard let style, style.visible, box.width > 0, box.height > 0 else { if !isHidden { isHidden = true }; return }
        if cornerFromStyle, style.radius != corner { set(box: box, corner: style.radius) }
        if style.rgb != rgb { rgb = style.rgb; strokeColor = FxColor.of(style.rgb) }
        let sx = (box.width + 2 * style.pad) / box.width, sy = (box.height + 2 * style.pad) / box.height
        if xScale != sx { xScale = sx }
        if yScale != sy { yScale = sy }
        let line = style.thickness / max(0.001, (sx + sy) / 2)
        if lineWidth != line { lineWidth = line }
        let a = FxColor.alpha(style.alpha)
        if alpha != a { alpha = a }
        if isHidden { isHidden = false }
    }
}
