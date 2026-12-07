import RRFormat
import SpriteKit

// The duel's hit effects drawn with SpriteKit (plan 2026-12-04 Task 10, decision 4): each frame the shared module's
// drawables (`FxEngine.frame`) are put on a fixed pool of nodes, built once and sized from the module's worst frame
// (`FxEngine.maxDrawables`, rrfx.h's RRFX_MAX_*: 60 discs, 8 rings and 10 pops today): discs (a tinted white disc sprite),
// rings (a circle or the hex ring, scaled, `lineWidth` = thickness / scale) and text pops. A frame hides the nodes it
// doesn't use and never adds or removes one. Every drawable goes on one unclipped layer above the duel, as Cocos draws them
// (controller ruling: a clipped stage would hide my bolt while it flies over the hand); the module's layer is a hint for
// its anchors only. Colours come from the module (0xRRGGBB), alphas 0…255.

/// SpriteKit colours for the module's 0xRRGGBB values, made once per value (a frame then creates no colour).
@MainActor
enum FxColor {
    private static var cache: [UInt32: SKColor] = [:]

    static func of(_ rgb: UInt32) -> SKColor {
        if let c = cache[rgb] { return c }
        let c = SKColor(red: CGFloat((rgb >> 16) & 0xFF) / 255, green: CGFloat((rgb >> 8) & 0xFF) / 255,
                        blue: CGFloat(rgb & 0xFF) / 255, alpha: 1)
        cache[rgb] = c
        return c
    }

    static func of(_ p: FxPalette) -> SKColor { of(FxEngine.palette(p)) }

    /// A module alpha (0…255) as a node's alpha.
    static func alpha(_ a: CGFloat) -> CGFloat { max(0, min(1, a / 255)) }
    static func alpha(_ a: Int) -> CGFloat { alpha(CGFloat(a)) }
}

/// The paths the rings are drawn from, at `pathRadius` (a node scales it to the ring's radius).
@MainActor
enum FxPaths {
    static let pathRadius: CGFloat = 50
    static let circle = CGPath(ellipseIn: CGRect(x: -pathRadius, y: -pathRadius, width: 2 * pathRadius, height: 2 * pathRadius),
                               transform: nil)
    /// The hex ring (segments 6), a point at the top.
    static let hexagon: CGPath = {
        let p = CGMutablePath()
        for i in 0..<6 {
            let a = CGFloat.pi / 2 + CGFloat(i) * .pi / 3
            let q = CGPoint(x: cos(a) * pathRadius, y: sin(a) * pathRadius)
            if i == 0 { p.move(to: q) } else { p.addLine(to: q) }
        }
        p.closeSubpath()
        return p
    }()
}

/// One pooled ring: a stroked circle or hexagon scaled to its radius.
@MainActor
final class FxRingNode: SKShapeNode {
    private var hex = false
    private var rgb: UInt32 = .max

    override init() {
        super.init()
        path = FxPaths.circle
        fillColor = .clear
        isAntialiased = true
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// A ring of `radius` and `thickness` (points) centred on `center`, `rgb` at `alpha` (0…255).
    func draw(center: CGPoint, radius: CGFloat, thickness: CGFloat, hexagon: Bool, rgb: UInt32, alpha: CGFloat) {
        if hexagon != hex { hex = hexagon; path = hexagon ? FxPaths.hexagon : FxPaths.circle }
        if rgb != self.rgb { self.rgb = rgb; strokeColor = FxColor.of(rgb) }
        let scale = max(0.001, radius / FxPaths.pathRadius)
        if xScale != scale || yScale != scale { setScale(scale) }
        let line = thickness / scale
        if lineWidth != line { lineWidth = line }
        if position != center { position = center }
        let a = FxColor.alpha(alpha)
        if self.alpha != a { self.alpha = a }
        if isHidden { isHidden = false }
    }
}

/// One pooled text pop: the bold pixel font with the module's hard shadow below (as Cocos's labels), centred on its position.
@MainActor
final class FxPopNode: SKNode {
    let main: PixelLabel
    private let shadow: PixelLabel
    private var rgb: UInt32 = .max

    override init() {
        main = DuelType.label(.bold, 18, .white, .center)
        shadow = DuelType.label(.bold, 18, FxColor.of(.popShadow), .center)
        super.init()
        shadow.position = CGPoint(x: 0, y: FxEngine.popShadowDy) // the module's, as Cocos
        addOrdered(shadow)
        addOrdered(main)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func draw(text: String, size: CGFloat, center: CGPoint, scale: CGFloat, rgb: UInt32, alpha: CGFloat) {
        if main.text != text { main.text = text; shadow.text = text }
        if main.fontSize != size { main.fontSize = size; shadow.fontSize = size }
        if rgb != self.rgb { self.rgb = rgb; main.fontColor = FxColor.of(rgb) }
        if xScale != scale || yScale != scale { setScale(scale) }
        if position != center { position = center }
        let a = FxColor.alpha(alpha)
        if self.alpha != a { self.alpha = a }
        if isHidden { isHidden = false }
    }
}

/// The pool (decision 4) on `layer`, drawn from `FxEngine.frame` every frame.
@MainActor
final class FxNodePool {
    /// The module's worst frame (Final review M4: one source, rrfx.h).
    static let discCount = FxEngine.maxDrawables(.disc), ringCount = FxEngine.maxDrawables(.ring),
               popCount = FxEngine.maxDrawables(.text)

    let layer: SKNode
    private(set) var discs: [SKSpriteNode] = []
    private(set) var rings: [FxRingNode] = []
    private(set) var pops: [FxPopNode] = []
    private var discRGB: [UInt32]
    // The nodes in use this frame and last frame (the rest stay hidden).
    private var usedDiscs = 0, usedRings = 0, usedPops = 0
    private var shownDiscs = 0, shownRings = 0, shownPops = 0

    init(layer: SKNode) {
        self.layer = layer
        discRGB = Array(repeating: .max, count: Self.discCount)
        let texture = DuelTextures.disc
        for _ in 0..<Self.discCount {
            let d = SKSpriteNode(texture: texture, size: CGSize(width: 2, height: 2))
            d.colorBlendFactor = 1
            d.isHidden = true
            layer.addOrdered(d)
            discs.append(d)
        }
        for _ in 0..<Self.ringCount {
            let r = FxRingNode()
            r.isHidden = true
            r.zPosition = 1
            layer.addOrdered(r)
            rings.append(r)
        }
        for _ in 0..<Self.popCount {
            let p = FxPopNode()
            p.isHidden = true
            p.zPosition = 2
            layer.addOrdered(p)
            pops.append(p)
        }
    }

    /// Draws the engine's current frame (build it with `engine.frame`): no node is created, removed or reordered.
    func draw(_ engine: FxEngine) {
        usedDiscs = 0; usedRings = 0; usedPops = 0
        engine.frame { d in
            switch d.shape {
            case .disc:
                guard usedDiscs < discs.count else { return }
                let i = usedDiscs
                usedDiscs += 1
                let node = discs[i]
                if discRGB[i] != d.rgb { discRGB[i] = d.rgb; node.color = FxColor.of(d.rgb) }
                let side = max(0, 2 * d.radius)
                if node.size.width != side { node.size = CGSize(width: side, height: side) }
                if node.position != d.center { node.position = d.center }
                let a = FxColor.alpha(d.alpha)
                if node.alpha != a { node.alpha = a }
                if node.isHidden { node.isHidden = false }
            case .ring:
                guard usedRings < rings.count else { return }
                rings[usedRings].draw(center: d.center, radius: d.radius, thickness: d.thickness, hexagon: d.segments == 6,
                                      rgb: d.rgb, alpha: d.alpha)
                usedRings += 1
            case .text:
                guard usedPops < pops.count else { return }
                pops[usedPops].draw(text: d.text, size: d.textSize, center: d.center, scale: d.scale, rgb: d.rgb, alpha: d.alpha)
                usedPops += 1
            }
        }
        var i = usedDiscs
        while i < shownDiscs { discs[i].isHidden = true; i += 1 }
        i = usedRings
        while i < shownRings { rings[i].isHidden = true; i += 1 }
        i = usedPops
        while i < shownPops { pops[i].isHidden = true; i += 1 }
        shownDiscs = usedDiscs; shownRings = usedRings; shownPops = usedPops
    }

    /// Hides every node (a new match, a scene with no layout).
    func hideAll() {
        for d in discs { d.isHidden = true }
        for r in rings { r.isHidden = true }
        for p in pops { p.isHidden = true }
        shownDiscs = 0; shownRings = 0; shownPops = 0
    }

    // Tests and diagnostics.
    var visibleDiscs: Int { discs.filter { !$0.isHidden }.count }
    var visibleRings: Int { rings.filter { !$0.isHidden }.count }
    var visibleTexts: [String] { pops.filter { !$0.isHidden }.compactMap(\.main.text) }
}
