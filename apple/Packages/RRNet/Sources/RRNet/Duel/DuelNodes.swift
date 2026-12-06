import SpriteKit
import SwiftUI

// The duel scene's small pieces (plan 2026-12-04 Task 9). Every node is built once, at layout, in top-left terms: its
// origin is its top-left corner and y runs negative downwards. `refresh` then only sets a property when its value changed.
// The cards are in DuelCardNodes.swift.

/// A PixelLab frame stretched to `size` with its corners and borders kept (SpriteKit's `centerRect`), `pixelScale` points
/// per image pixel, as `FramePanel`. Nil when the frame isn't installed.
@MainActor
final class NineSliceNode: SKSpriteNode {
    init?(_ id: String, size: CGSize, pixelScale: CGFloat) {
        guard let (texture, s) = DuelTextures.ui(id) else { return nil }
        let t = texture.size()
        super.init(texture: texture, color: .clear, size: CGSize(width: t.width * pixelScale, height: t.height * pixelScale))
        anchorPoint = CGPoint(x: 0, y: 1)
        // Texture space is y-up: the bottom border is `s.bottom` from 0.
        centerRect = CGRect(x: s.left / t.width, y: s.bottom / t.height,
                            width: max(0, 1 - (s.left + s.right) / t.width), height: max(0, 1 - (s.top + s.bottom) / t.height))
        xScale = size.width / max(1, self.size.width)
        yScale = size.height / max(1, self.size.height)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }
}

/// A round portrait (`PortraitBadge`): the picture cut round, its accent ring; the coloured initial when it isn't installed.
/// Centred on its position.
@MainActor
final class PortraitNode: SKNode {
    private(set) var id: Int
    let side: CGFloat
    private let sprite = SKSpriteNode()
    private let ring: SKShapeNode
    private let fallback: SKShapeNode
    private let initial: PixelLabel

    init(id: Int, side: CGFloat) {
        self.id = id
        self.side = side
        ring = SKShapeNode(circleOfRadius: side / 2)
        fallback = SKShapeNode(circleOfRadius: side / 2)
        initial = DuelType.label(.heavy, side * 0.45, DuelColors.background, .center)
        super.init()
        sprite.size = CGSize(width: side, height: side)
        fallback.strokeColor = .clear
        ring.fillColor = .clear
        ring.lineWidth = max(1, side / 30)
        addOrdered(fallback); addOrdered(initial); addOrdered(sprite); addOrdered(ring)
        set(id: id, force: true)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func set(id: Int, force: Bool = false) {
        guard force || id != self.id else { return }
        self.id = id
        apply()
    }

    /// Drawn without colour (the booth's knocked-out fighter, SwiftUI's `saturation(0)`; Task 11).
    private(set) var grey = false
    func set(grey: Bool) {
        guard grey != self.grey else { return }
        self.grey = grey
        apply()
    }

    private func apply() {
        let texture = DuelTextures.portrait(id, grey: grey)
        sprite.texture = texture
        sprite.isHidden = texture == nil
        fallback.isHidden = texture != nil
        initial.isHidden = texture != nil
        let accent = grey ? DuelTextures.greyed(SKColor(Portraits.color(id))) : SKColor(Portraits.color(id))
        fallback.fillColor = accent
        initial.text = String(Portraits.name(id).prefix(1))
        ring.strokeColor = accent.withAlphaComponent(0.8)
    }
}

/// An HP bar (the opponent's red, a party card's green) on its dark track, `fraction` 0…1. Task 10: the fill is a full-width
/// shape scaled to the fraction (a frame of the effects' slide makes no path), with my bar's gold damage trail under it.
@MainActor
final class HPBarNode: SKNode {
    private(set) var width: CGFloat
    let height: CGFloat
    private let track: SKShapeNode
    private let fill: SKShapeNode
    private var trailShape: SKShapeNode?
    private(set) var fraction: CGFloat = -1
    private(set) var trailFraction: CGFloat = 0

    init(width: CGFloat, height: CGFloat, color: SKColor, trackColor: SKColor = .black, trackAlpha: CGFloat, trail: SKColor? = nil) {
        self.width = width
        self.height = height
        track = DuelShape.rect(width, height, radius: 3, fill: trackColor.withAlphaComponent(trackAlpha))
        fill = SKShapeNode()
        super.init()
        addOrdered(track)
        if let trail {
            let t = SKShapeNode(path: DuelShape.path(width, height, radius: 3))
            t.fillColor = trail
            t.strokeColor = .clear
            t.lineWidth = 0
            t.isHidden = true
            addOrdered(t)
            trailShape = t
        }
        fill.path = DuelShape.path(width, height, radius: 3)
        fill.fillColor = color
        fill.strokeColor = .clear
        fill.lineWidth = 0
        addOrdered(fill)
        set(fraction: 1)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func set(fraction f: CGFloat) {
        let f = max(0, min(1, f))
        guard abs(f - fraction) > 0.0005 else { return }
        fraction = f
        fill.xScale = f
        fill.isHidden = f == 0
    }

    /// My bar's gold trail (0…1): shown only where it is ahead of the fill.
    func set(trail f: CGFloat) {
        guard let t = trailShape else { return }
        let f = max(0, min(1, f))
        guard abs(f - trailFraction) > 0.0005 else { return }
        trailFraction = f
        t.xScale = f
        let hidden = f <= fraction + 0.0005
        if t.isHidden != hidden { t.isHidden = hidden }
    }

    /// A new width (a party card's bar gives way to its HP text, as the SwiftUI row did).
    func resize(width w: CGFloat) {
        guard abs(w - width) > 0.25 else { return }
        width = w
        track.path = DuelShape.path(w, height, radius: 3)
        fill.path = DuelShape.path(w, height, radius: 3)
        trailShape?.path = DuelShape.path(w, height, radius: 3)
    }

    func set(hp: Int, maxHp: Int) { set(fraction: CGFloat(max(0, min(hp, maxHp))) / CGFloat(max(1, maxHp))) }

    /// A new fill colour (the booth's bar turns orange under 30 %, Task 11); nothing is set when it is the same.
    func set(color: SKColor) {
        guard fill.fillColor != color else { return }
        fill.fillColor = color
    }
}

/// The power gauge (`PowerBarView`): the power's name and its numbers over a row of pips (`roomy`), or all three in one
/// row. Pips are built once; `set(value:)` moves their fills.
@MainActor
final class PowerGaugeNode: SKNode {
    let height: CGFloat
    private let maxPower: Int
    private var fills: [SKSpriteNode] = []
    private let numbers: PixelLabel
    private var value: Double = -1
    private let pipWidth: CGFloat

    init(width: CGFloat, maxPower: Int, name: String, color: SKColor, roomy: Bool, pipHeight: CGFloat, scale: CGFloat) {
        self.maxPower = max(1, maxPower)
        let caption = 12 * scale
        let lh = DuelType.lineHeight(caption, .bold)
        let nameLabel = DuelType.label(.regular, caption, DuelColors.muted)
        nameLabel.text = name.uppercased()
        numbers = DuelType.label(.bold, caption, color, .right)
        numbers.text = DuelText.power(Double(maxPower), maxPower)
        let nameW = DuelType.width(name.uppercased(), caption)
        let numW = DuelType.width(DuelText.power(Double(maxPower), maxPower), caption, .bold)
        let pipsX: CGFloat, pipsY: CGFloat, pipsW: CGFloat
        if roomy {
            height = lh + 3 + pipHeight
            nameLabel.position = CGPoint(x: 0, y: -lh / 2)
            numbers.position = CGPoint(x: width, y: -lh / 2)
            pipsX = 0; pipsY = -(lh + 3); pipsW = width
        } else {
            height = max(lh, pipHeight)
            nameLabel.position = CGPoint(x: 0, y: -height / 2)
            numbers.position = CGPoint(x: width, y: -height / 2)
            pipsX = nameW + 8; pipsY = -(height - pipHeight) / 2; pipsW = max(0, width - nameW - numW - 16)
        }
        let n = self.maxPower
        pipWidth = max(1, (pipsW - 3 * CGFloat(n - 1)) / CGFloat(n))
        gleam = SKSpriteNode(color: FxColor.of(.gleam), size: CGSize(width: pipWidth, height: pipHeight))
        super.init()
        addOrdered(nameLabel); addOrdered(numbers)
        for i in 0..<n {
            let x = pipsX + CGFloat(i) * (pipWidth + 3)
            let track = SKSpriteNode(color: FxColor.of(.trackDark).withAlphaComponent(FxColor.alpha(FxEngine.powerTrackAlpha)),
                                     size: CGSize(width: pipWidth, height: pipHeight))
            track.anchorPoint = CGPoint(x: 0, y: 1)
            track.position = CGPoint(x: x, y: pipsY)
            let fill = SKSpriteNode(color: color, size: CGSize(width: pipWidth, height: pipHeight))
            fill.anchorPoint = CGPoint(x: 0, y: 1)
            fill.position = track.position
            addOrdered(track); addOrdered(fill)
            fills.append(fill)
        }
        gleam.anchorPoint = CGPoint(x: 0, y: 1)
        gleam.isHidden = true
        gleam.zPosition = 1
        addOrdered(gleam)
        pipOrigin = CGPoint(x: pipsX, y: pipsY)
    }

    private let gleam: SKSpriteNode
    private var pipOrigin: CGPoint = .zero

    /// The effects' pip gleam (Task 10): `flash` 0…1 on pip `pip` (`FxEngine.power(slot:)`).
    func set(flash: Float, pip: Int) {
        let a = FxColor.alpha(FxEngine.gleamAlpha) * CGFloat(max(0, min(1, flash)))
        guard a > 0.001, fills.indices.contains(pip) else { if !gleam.isHidden { gleam.isHidden = true }; return }
        let p = CGPoint(x: pipOrigin.x + CGFloat(pip) * (pipWidth + 3), y: pipOrigin.y)
        if gleam.position != p { gleam.position = p }
        if gleam.alpha != a { gleam.alpha = a }
        if gleam.isHidden { gleam.isHidden = false }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// `value` in points (a power of 4.4 fills four pips and 40 % of the fifth).
    func set(value v: Double) {
        guard abs(v - value) > 0.0005 else { return }
        value = v
        for (i, f) in fills.enumerated() {
            let part = CGFloat(Swift.max(0, Swift.min(1, v - Double(i))))
            f.xScale = part
            f.isHidden = part == 0
        }
        if Int(v) != shownWhole {
            shownWhole = Int(v)
            numbers.text = DuelText.power(v, maxPower)
        }
    }

    private var shownWhole = Int.min
}

/// Phase 7's aim indicator (`DuelAimBadges`): the casters aiming at this hero, small portraits ringed in the card's element
/// colour, fainter while the drag has just started. Three badges are built once (at most three other heroes aim).
/// Its origin is its top-right corner.
@MainActor
final class AimBadgesNode: SKNode {
    private var badges: [(portrait: PortraitNode, ring: SKShapeNode)] = []
    private var shown: [DuelAimBadge] = []

    override init() {
        super.init()
        for i in 0..<3 {
            let p = PortraitNode(id: 1, side: 18)
            let ring = SKShapeNode(circleOfRadius: 9 - 1.5)
            ring.lineWidth = 3
            ring.fillColor = .clear
            p.addOrdered(ring)
            p.position = CGPoint(x: -9 - CGFloat(i) * 21, y: -9)
            p.isHidden = true
            addOrdered(p)
            badges.append((p, ring))
        }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func set(_ list: [DuelAimBadge]) {
        guard list != shown else { return }
        shown = list
        // Right to left, so the row keeps its right edge (SwiftUI's trailing HStack).
        let n = min(list.count, badges.count)
        for (i, b) in badges.enumerated() {
            guard i < n else { b.portrait.isHidden = true; continue }
            let aim = list[n - 1 - i]
            b.portrait.isHidden = false
            b.portrait.set(id: aim.portraitID)
            b.ring.strokeColor = SKColor(aim.color)
            b.portrait.alpha = 0.45 + 0.55 * CGFloat(min(max(aim.progress, 0), 1))
        }
    }
}

/// The Message card (`ArenaMessageCard` in `MessageCardShell`): `message_frame` (9-slice, 0.3 pt per pixel) with the
/// accent line inside it, or the drawn pixel border; two rows, the first bold in `firstColor`, the second muted; both shrink
/// to 60 % to stay on one line. `scale` is the Message card's text scale (capped at 1.15).
@MainActor
final class MessageCardNode: SKNode {
    /// The card's height, without the 3 pt drop-shadow room below it.
    let cardHeight: CGFloat
    let width: CGFloat
    private let rows: [PixelLabel]
    private let scale: CGFloat
    private var accentLine: SKShapeNode?
    private var accent: SKColor = DuelColors.amber
    private let rowWidth: CGFloat

    static func height(scale: CGFloat) -> CGFloat {
        CGFloat(2 * FightMessage.Layout.inset + FightMessage.Layout.gap)
            + CGFloat(FightMessage.Layout.firstLine + FightMessage.Layout.secondLine) * scale
    }

    init(width totalWidth: CGFloat, scale: CGFloat) {
        self.scale = scale
        width = totalWidth - 3
        cardHeight = Self.height(scale: scale)
        let inset = MessageCardShell<EmptyView>.inset
        rowWidth = width - 2 * inset.width
        let first = DuelType.label(.bold, PixelFont.size(.callout) * scale, DuelColors.text)
        let second = DuelType.label(.regular, PixelFont.size(.callout) * scale, DuelColors.muted)
        rows = [first, second]
        super.init()
        name = "message"
        let size = CGSize(width: width, height: cardHeight)
        if let frame = NineSliceNode("message_frame", size: size, pixelScale: 0.3) {
            addOrdered(frame)
            let line = DuelShape.rect(width, cardHeight, stroke: DuelColors.amber.withAlphaComponent(0.8), line: 2, inset: 5)
            addOrdered(line)
            accentLine = line
        } else {
            let shadow = DuelShape.rect(width, cardHeight, fill: .black)
            shadow.position = CGPoint(x: 3, y: -3)
            addOrdered(shadow)
            addOrdered(DuelShape.rect(width, cardHeight, fill: SKColor(red: 0.16, green: 0.10, blue: 0.06, alpha: 1)))
            addOrdered(DuelShape.rect(width, cardHeight, stroke: SKColor(red: 0.35, green: 0.23, blue: 0.09, alpha: 1), line: 5, inset: 2.5))
            let line = DuelShape.rect(width, cardHeight, stroke: DuelColors.amber, line: 3, inset: 1.5)
            addOrdered(line)
            accentLine = line
        }
        let firstH = CGFloat(FightMessage.Layout.firstLine) * scale
        let secondH = CGFloat(FightMessage.Layout.secondLine) * scale
        first.position = CGPoint(x: inset.width, y: -(inset.height + firstH / 2))
        second.position = CGPoint(x: inset.width, y: -(inset.height + firstH + 2 + secondH / 2))
        for r in rows { r.zPosition = 1; addOrdered(r) }
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The card's lines (at most two), the first line's colour and the frame's accent.
    func set(lines: [String], firstColor: SKColor, accent: SKColor) {
        // Nothing to do when nothing changed (the full refresh calls this with the same lines most of the time).
        guard lines != shownLines || firstColor != shownFirst else {
            setAccent(accent)
            return
        }
        shownLines = lines
        shownFirst = firstColor
        for (i, r) in rows.enumerated() {
            let text = i < lines.count ? lines[i] : ""
            DuelType.fit(r, text, size: PixelFont.size(.callout) * scale, maxWidth: rowWidth, minScale: 0.6, weight: i == 0 ? .bold : .regular)
        }
        if rows[0].fontColor != firstColor { rows[0].fontColor = firstColor }
        setAccent(accent)
    }

    private var shownLines: [String] = []
    private var shownFirst: SKColor?

    private func setAccent(_ accent: SKColor) {
        guard accent != self.accent else { return }
        self.accent = accent
        accentLine?.strokeColor = accentLine?.lineWidth == 2 ? accent.withAlphaComponent(0.8) : accent
    }

    var lines: [String] { rows.compactMap(\.text).filter { !$0.isEmpty } }
}

/// An arena's art filling a box (`ArenaArtView`): aspect-filled and clipped by its texture rect (no crop node), zoomed from
/// the bottom centre for the party area under a black shade, the dark stand-in when the art is missing, and the brown
/// frame line around it.
@MainActor
final class BackdropNode: SKNode {
    /// Where the art and what stands in it go. With `clip`, an `SKCropNode` cut to the box, as SwiftUI's `clipped()`: an
    /// opponent card taller than a short arena (a phone on its side at a large text size) never draws over the Message card.
    let inside: SKNode

    init(wing: String, size: CGSize, zoom: CGFloat = 1, shade: CGFloat = 0, clip: Bool = false, name: String? = nil) {
        if clip {
            let crop = SKCropNode()
            let mask = SKSpriteNode(color: .white, size: size)
            mask.anchorPoint = CGPoint(x: 0, y: 1)
            crop.maskNode = mask
            inside = crop
        } else {
            inside = SKNode()
        }
        super.init()
        self.name = name
        addOrdered(inside)
        if let t = DuelTextures.backdrop(wing: wing) {
            let art = SKSpriteNode(texture: DuelTextures.fill(t, size: size, zoom: zoom), size: size)
            art.anchorPoint = CGPoint(x: 0, y: 1)
            inside.addOrdered(art)
        } else {
            inside.addOrdered(DuelShape.rect(size.width, size.height, fill: SKColor(red: 0.11, green: 0.10, blue: 0.14, alpha: 1)))
        }
        if shade > 0 { inside.addOrdered(DuelShape.rect(size.width, size.height, fill: SKColor.black.withAlphaComponent(shade))) }
        let edge = DuelShape.rect(size.width, size.height, stroke: DuelColors.edge, line: 2, inset: 1)
        edge.zPosition = 30 // over the cards inside (SwiftUI's overlay after `clipped()`)
        addOrdered(edge)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }
}

/// The arena's top strip: its name on the left and the match clock on the right while live (`"clock"`, "2:05").
@MainActor
final class ClockNode: SKNode {
    private let clock: ArtLabel
    private var seconds = -1
    /// What the strip says (VoiceOver): the arena's name and the clock while live.
    private(set) var titleText = ""
    var clockText: String? { seconds >= 0 ? clock.text : nil }

    init(stageName: String, width: CGFloat, scale: CGFloat) {
        let title = ArtLabel(.bold, 13 * scale, DuelColors.text)
        clock = ArtLabel(.bold, 18 * scale, DuelColors.gold, .right, name: "clock")
        super.init()
        let h = max(DuelType.lineHeight(13 * scale, .bold), DuelType.lineHeight(18 * scale, .bold))
        let clockW = DuelType.width("00:00", 18 * scale, .bold)
        title.fit(stageName.uppercased(), size: 13 * scale, maxWidth: max(0, width - 20 - clockW - 8), minScale: 0.6, weight: .bold)
        titleText = stageName.uppercased()
        title.position = CGPoint(x: 10, y: -(6 + h / 2))
        clock.position = CGPoint(x: width - 10, y: -(6 + h / 2))
        addOrdered(title); addOrdered(clock)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The clock while live (`nil`: the countdown, no clock).
    func set(secondsLeft: Int?) {
        let s = secondsLeft ?? -1
        guard s != seconds else { return }
        seconds = s
        clock.isHidden = secondsLeft == nil
        clock.text = secondsLeft.map(DuelText.clock) ?? ""
    }
}
