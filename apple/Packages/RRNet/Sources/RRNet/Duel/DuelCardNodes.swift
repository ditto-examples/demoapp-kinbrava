import SpriteKit
import SwiftUI

// The duel scene's cards (plan 2026-12-04 Task 9): the opponent standing in the arena, a card in the hand and a party
// member's card. Same sizes and words as the SwiftUI pieces they replace (`OpponentCardFace`, `PlayingCard`,
// `ArenaMemberCard`). Each is built at layout; `set(...)` only touches what changed. Origins are top-left, y down negative.

/// The opponent card (`OpponentCardFace`): the INCOMING! reserve on top, the card (portrait ringed in their glowing
/// weakness, name, class line, weakness line) on its panel with the ring, then their HP on a dark strip. One height for
/// the whole match.
@MainActor
final class OpponentCardNode: SKNode {
    static let incomingReserve: CGFloat = 10
    let width: CGFloat
    let height: CGFloat
    private let compact: Bool
    private let scale: CGFloat
    private let panelOutline: SKShapeNode
    private let glow: SKShapeNode
    private let portrait: PortraitNode
    private let nameLabel: PixelLabel
    private let classLabel: PixelLabel
    private let weakLabel: PixelLabel
    let bar: HPBarNode
    private let hpLabel: PixelLabel
    private let badge = SKNode()
    /// Task 10's pulses: the weakness halo and the shield round the portrait, the INCOMING! outline, the 1v1 target ring.
    let halo = PulseRingNode()
    let shieldRing = PulseRingNode()
    let incomingOutline = PulseOutlineNode()
    let targetRing = PulseOutlineNode()
    /// The portrait's centre (in this node) and radius: the effects' anchor.
    let portraitCenter: CGPoint
    let portraitRadius: CGFloat
    private let badgeLabel: PixelLabel
    private var badgeShape: SKShapeNode?
    let aims = AimBadgesNode()
    private let textWidth: CGFloat
    private let nameSize: CGFloat
    private let small: CGFloat
    private(set) var look: OpponentLook?
    private(set) var incoming: UInt32?
    private var ring: SKColor?? = .none

    init(width: CGFloat, compact: Bool, large: Bool, scale: CGFloat) {
        self.width = width
        self.compact = compact
        self.scale = scale
        let pad: CGFloat = compact ? 8 : (large ? 16 : 12)
        let side: CGFloat = compact ? 40 : (large ? 96 : 64)
        let box = side + 12
        nameSize = (compact ? 14 : (large ? 22 : 16)) * scale
        small = (large ? 15 : 12) * scale
        let nameH = DuelType.lineHeight(nameSize, .bold), smallH = DuelType.lineHeight(small, .bold)
        let textH = nameH + 2 * smallH
        let cardH = 2 * pad + max(box, textH)
        let hpSize = 10 * scale
        let stripH = 8 + 10 + 2 + DuelType.lineHeight(hpSize)
        let spacing: CGFloat = compact ? 3 : 5
        height = Self.incomingReserve + cardH + spacing + stripH
        let top = -Self.incomingReserve

        panelOutline = DuelShape.rect(width, cardH, radius: 12, stroke: DuelColors.muted.withAlphaComponent(0.5), line: 1)
        glow = SKShapeNode(circleOfRadius: box / 2 - 2.5)
        portrait = PortraitNode(id: 1, side: side)
        nameLabel = DuelType.label(.bold, nameSize, DuelColors.text)
        classLabel = DuelType.label(.regular, small, DuelColors.muted)
        weakLabel = DuelType.label(.regular, small, DuelColors.muted)
        bar = HPBarNode(width: width - 16, height: 10, color: FxColor.of(.hpRed), trackAlpha: 0.5)
        hpLabel = DuelType.label(.regular, hpSize, DuelColors.text, .right)
        badgeLabel = DuelType.label(.bold, compact ? 11 : 13, DuelColors.background, .center)
        textWidth = max(0, width - pad - box - (compact ? 8 : 12) - pad)
        portraitCenter = CGPoint(x: pad + box / 2, y: top - cardH / 2)
        portraitRadius = side / 2
        super.init()

        let card = SKNode()
        card.position = CGPoint(x: 0, y: top)
        addOrdered(card)
        card.addOrdered(DuelShape.rect(width, cardH, radius: 12, fill: DuelColors.panel.withAlphaComponent(0.88)))
        card.addOrdered(panelOutline)
        let center = CGPoint(x: pad + box / 2, y: -cardH / 2)
        glow.position = center
        glow.fillColor = .clear
        glow.lineWidth = 5
        card.addOrdered(glow)
        portrait.position = center
        card.addOrdered(portrait)
        for ring in [halo, shieldRing] {
            ring.position = center
            ring.zPosition = 1
            card.addOrdered(ring)
        }
        targetRing.set(box: CGSize(width: width, height: cardH), corner: 12)
        targetRing.position = CGPoint(x: width / 2, y: -cardH / 2)
        targetRing.zPosition = 2
        card.addOrdered(targetRing)
        let tx = pad + box + (compact ? 8 : 12)
        var y = -(cardH - textH) / 2
        for (l, h) in [(nameLabel, nameH), (classLabel, smallH), (weakLabel, smallH)] {
            l.position = CGPoint(x: tx, y: y - h / 2)
            card.addOrdered(l)
            y -= h
        }

        let strip = SKNode()
        strip.position = CGPoint(x: 0, y: top - cardH - spacing)
        addOrdered(strip)
        strip.addOrdered(DuelShape.rect(width, stripH, radius: 6, fill: SKColor.black.withAlphaComponent(0.55)))
        bar.position = CGPoint(x: 8, y: -4)
        strip.addOrdered(bar)
        hpLabel.position = CGPoint(x: width - 8, y: -(4 + 10 + 2 + DuelType.lineHeight(hpSize) / 2))
        strip.addOrdered(hpLabel)

        badge.zPosition = 2
        badge.addOrdered(badgeLabel)
        incomingOutline.zPosition = 1
        badge.addOrdered(incomingOutline)
        badge.isHidden = true
        addOrdered(badge)
        aims.position = CGPoint(x: width - 6, y: -(Self.incomingReserve + 4))
        aims.zPosition = 3
        addOrdered(aims)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The opponent (nil: not known yet), the card they aim at me while fresh (INCOMING!), the outline's colour.
    func set(_ look: OpponentLook?, incoming card: RaidCard?, ring: SKColor?) {
        if look != self.look {
            self.look = look
            portrait.set(id: look?.portraitID ?? 1)
            DuelType.fit(nameLabel, look?.name ?? DuelText.opponentFallback, size: nameSize, maxWidth: textWidth, minScale: 0.7, weight: .bold)
            let shielded = look?.shielded == true
            classLabel.fontColor = shielded || look?.tag != nil ? DuelColors.gold : DuelColors.muted
            DuelType.fit(classLabel, DuelText.opponentClassLine(classID: look?.classID ?? "", shielded: shielded, tag: look?.tag),
                         size: small, maxWidth: textWidth, minScale: 0.5)
            if let g = look?.glow {
                glow.isHidden = false
                glow.strokeColor = SKColor(g.color)
                weakLabel.fontName = PixelFont.name(.bold)
                weakLabel.fontColor = SKColor(g.color)
                DuelType.fit(weakLabel, DuelText.weakLine(g), size: small, maxWidth: textWidth, minScale: 0.5, weight: .bold)
            } else {
                glow.isHidden = true
                weakLabel.fontName = PixelFont.name(.regular)
                weakLabel.fontColor = DuelColors.muted
                DuelType.fit(weakLabel, DuelText.noWeakLine(knockedOut: look?.knockedOut == true), size: small, maxWidth: textWidth, minScale: 0.5)
            }
            // The bar follows the effects' HP track (DuelScene+Fx), which slides it.
            hpLabel.text = DuelText.hp(look?.hp ?? 0, look?.maxHp ?? 1)
        }
        if card?.wireID != incoming {
            incoming = card?.wireID
            badge.isHidden = card == nil
            if let card {
                let size: CGFloat = compact ? 11 : 13
                let text = DuelText.incoming(card)
                let maxW = max(0, width - 24 - 20)
                DuelType.fit(badgeLabel, text, size: size, maxWidth: maxW, minScale: 0.5, weight: .bold)
                let w = min(maxW, DuelType.width(text, badgeLabel.fontSize, .bold)) + 20
                let h: CGFloat = (compact ? 13 : 15) + 2
                badgeShape?.removeFromParent()
                let shape = DuelShape.rect(w, h, radius: h / 2, fill: SKColor(card.element?.color ?? Palette.gold))
                shape.position = CGPoint(x: -w / 2, y: h / 2)
                shape.zPosition = -0.1
                badge.addOrdered(shape)
                badgeShape = shape
                badge.position = CGPoint(x: width / 2, y: -h / 2)
                incomingOutline.set(box: CGSize(width: w, height: h), corner: h / 2)
                incomingRGB = card.element.map { FxEngine.elementColor($0.rawValue) } ?? FxEngine.palette(.elementNone)
            }
        }
        if self.ring != .some(ring) {
            self.ring = .some(ring)
            panelOutline.strokeColor = ring ?? DuelColors.muted.withAlphaComponent(0.5)
            panelOutline.lineWidth = ring != nil ? 3 : 1
        }
    }

    var ringColor: SKColor? { ring ?? nil }

    /// The INCOMING! card's element colour (the outline's pulse colour) while the badge shows.
    private(set) var incomingRGB: UInt32 = 0
    var badgeShown: Bool { !badge.isHidden }

    /// The INCOMING! badge's frame in this node (VoiceOver), nil while it doesn't show.
    var badgeFrame: CGRect? {
        guard !badge.isHidden, let shape = badgeShape else { return nil }
        let f = shape.frame
        return CGRect(x: badge.position.x + f.minX, y: badge.position.y + f.minY, width: f.width, height: f.height)
    }
}

/// A card in the hand (`PlayingCard`, arena): the kind's frame, the picture, the name banner, the rules text, the cost gem
/// and the tag. Dim and grey while it costs more than my power; lifted (bigger, 14 pt up, gold glow) while picked or
/// dragged; a soft glow in its element's colour while the opponent's weakness matches. Its position is its bottom centre
/// (it lifts and grows from there); `card` is the content's top-left.
@MainActor
final class HandCardNode: SKNode {
    let card: RaidCard
    let size: CGSize
    /// Where the card rests (bottom centre, scene points), so a drag offsets from it.
    var restPosition: CGPoint = .zero
    private let body = SKEffectNode()
    private let glowShape: SKShapeNode
    /// Task 10: the drag aura round the card while it is dragged.
    let aura = PulseOutlineNode()
    /// Task 10: the lift's progress over the module's time (the scene scales and raises the card from it each frame).
    var lift = FxLift()
    private var lifted = false
    private var affordable = true
    private var glowMatch = false

    init(card: RaidCard, size: CGSize, scale: CGFloat) {
        self.card = card
        self.size = size
        glowShape = DuelShape.rect(size.width, size.height, radius: 6, stroke: DuelColors.gold, line: 2)
        super.init()
        let content = SKNode()
        content.position = CGPoint(x: -size.width / 2, y: size.height)
        let kind = CardKind(card.element)
        let frameScale = KindFrame.scale(for: size)
        let insets = KindFrame.contentInsets(kind, scale: frameScale)
        if let frame = NineSliceNode(kind.frameArt, size: size, pixelScale: frameScale) {
            content.addOrdered(frame)
        } else if let frame = NineSliceNode("hero_card_frame", size: size, pixelScale: KindFrame.standInScale) {
            frame.color = SKColor(kind.banner)
            frame.colorBlendFactor = 0.35
            content.addOrdered(frame)
        }
        let x0 = insets.leading, innerW = max(0, size.width - insets.leading - insets.trailing)
        let top = -insets.top, bottom = -(size.height - insets.bottom)

        // The rules box, from the bottom: as many lines as the card has room for, its text sized so a word never splits.
        let rulesLines = size.height < 110 ? 2 : 3
        let rulesSize = CardRulesText.fittingSize(card.summary, preferred: 9 * scale, width: innerW - 4)
        let rules = DuelType.label(.medium, rulesSize, SKColor(red: 0.17, green: 0.10, blue: 0.06, alpha: 1), .center)
        rules.numberOfLines = rulesLines
        rules.lineBreakMode = .byWordWrapping
        rules.preferredMaxLayoutWidth = max(1, innerW - 4)
        rules.text = CardRulesText.display(card.summary)
        let textH = min(CGFloat(rulesLines) * DuelType.lineHeight(rulesSize), rules.frame.height)
        let rulesH = max(CGFloat(rulesLines) * 10 + 4, textH + 4)
        let rulesBox = DuelShape.rect(innerW, rulesH, fill: SKColor(red: 0.95, green: 0.89, blue: 0.75, alpha: 1), stroke: .black, line: 1.5)
        rulesBox.position = CGPoint(x: x0, y: bottom + rulesH)
        content.addOrdered(rulesBox)
        rules.position = CGPoint(x: x0 + innerW / 2, y: bottom + rulesH / 2)
        content.addOrdered(rules)

        // The name banner, over the rules: one line, sized so the whole name fits.
        let nameSize = CardRulesText.fittingSize(card.name, preferred: 10 * scale, width: innerW - 4, weight: .bold, wholeLine: true)
        let bannerH = DuelType.lineHeight(nameSize, .bold) + 3
        let bannerTop = bottom + rulesH + 3 + bannerH
        let banner = DuelShape.rect(innerW, bannerH, fill: SKColor(kind.banner), stroke: .black, line: 1.5)
        banner.position = CGPoint(x: x0, y: bannerTop)
        content.addOrdered(banner)
        let name = DuelType.label(.bold, nameSize, SKColor(red: 0.10, green: 0.06, blue: 0.13, alpha: 1), .center)
        DuelType.fit(name, card.name, size: nameSize, maxWidth: innerW - 4, minScale: 0.55, weight: .bold)
        name.position = CGPoint(x: x0 + innerW / 2, y: bannerTop - bannerH / 2)
        content.addOrdered(name)

        // The picture fills what is left above, at least 14 pt.
        let picH = max(14, top - (bannerTop + 3))
        let picSize = CGSize(width: innerW, height: picH)
        let accent = SKColor(card.element?.color ?? kind.banner)
        if let art = DuelTextures.cardArt(card.cardID) {
            let pic = SKSpriteNode(texture: DuelTextures.fill(art, size: picSize), size: picSize)
            pic.anchorPoint = CGPoint(x: 0, y: 1)
            pic.position = CGPoint(x: x0, y: top)
            content.addOrdered(pic)
        } else {
            let pic = DuelShape.rect(innerW, picH, fill: accent.withAlphaComponent(0.55))
            pic.position = CGPoint(x: x0, y: top)
            content.addOrdered(pic)
        }
        let outer = DuelShape.rect(innerW, picH, stroke: .black, line: 1.5)
        outer.position = CGPoint(x: x0, y: top)
        content.addOrdered(outer)
        let inner = DuelShape.rect(innerW, picH, stroke: SKColor(red: 0.78, green: 0.63, blue: 0.38, alpha: 1), line: 0.75, inset: 1.5)
        inner.position = CGPoint(x: x0, y: top)
        content.addOrdered(inner)

        // The cost gem, top left (5 pt out, 6 pt up), growing with the text.
        let gem = SKNode()
        let gemSize = 25 * scale
        gem.addOrdered(DuelShape.octagon(gemSize, fill: SKColor(red: 0.91, green: 0.77, blue: 0.42, alpha: 1)))
        gem.addOrdered(DuelShape.octagon(gemSize * 0.88, fill: .black))
        gem.addOrdered(DuelShape.octagon(gemSize * 0.76, fill: SKColor(red: 0.18, green: 0.50, blue: 0.85, alpha: 1)))
        let cost = DuelType.label(.heavy, 13 * scale, .white, .center)
        DuelType.fit(cost, "\(card.cost)", size: 13 * scale, maxWidth: gemSize * 0.7, minScale: 0.5, weight: .bold)
        gem.addOrdered(cost)
        gem.position = CGPoint(x: -5 + gemSize / 2, y: 6 - gemSize / 2)
        content.addOrdered(gem)

        // The tag, under the bottom edge (5 pt down).
        let tagText = CardKind.tag(element: card.element?.rawValue, target: card.target.rawValue, arena: true)
        let tagSize = 7 * scale
        let tagW = DuelType.width(tagText, tagSize, .bold) + 8, tagH = DuelType.lineHeight(tagSize, .bold) + 2
        let tag = DuelShape.rect(tagW, tagH, fill: .black, stroke: DuelColors.gold, line: 1)
        tag.position = CGPoint(x: (size.width - tagW) / 2, y: -size.height - 5 + tagH)
        content.addOrdered(tag)
        let tagLabel = DuelType.label(.bold, tagSize, DuelColors.gold, .center)
        tagLabel.text = tagText
        tagLabel.position = CGPoint(x: size.width / 2, y: -size.height - 5 + tagH / 2)
        content.addOrdered(tagLabel)

        glowShape.position = content.position
        glowShape.zPosition = -0.5
        glowShape.isHidden = true
        addOrdered(glowShape)
        aura.set(box: size, corner: 8)
        aura.position = CGPoint(x: 0, y: size.height / 2)
        aura.zPosition = -0.4
        addOrdered(aura)
        body.addOrdered(content)
        body.shouldRasterize = true
        body.shouldEnableEffects = false
        let grey = CIFilter(name: "CIColorControls")
        grey?.setValue(0.25, forKey: kCIInputSaturationKey)
        body.filter = grey
        addOrdered(body)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func set(affordable: Bool, lifted: Bool, glowMatch: Bool) {
        if affordable != self.affordable {
            self.affordable = affordable
            body.shouldEnableEffects = !affordable
            body.alpha = affordable ? 1 : 0.55
        }
        if lifted != self.lifted || glowMatch != self.glowMatch {
            self.lifted = lifted
            self.glowMatch = glowMatch
            let accent = SKColor(card.element?.color ?? CardKind(card.element).banner)
            glowShape.isHidden = !(lifted || glowMatch)
            // SwiftUI's shadow: the lifted card glows strongest (radius 8, then a 3 pt gold one), a weakness match softly (4).
            glowShape.strokeColor = lifted ? DuelColors.gold : accent.withAlphaComponent(0.75)
            glowShape.lineWidth = lifted ? 2 : 1
            glowShape.glowWidth = lifted ? 5 : 2.5
            glowShape.alpha = lifted ? 0.9 : 0.6
        }
    }

    var isLifted: Bool { lifted }
}

/// A party member's card (`ArenaMemberCard`): portrait, name ("(you)"), class or status words, HP, and the power gauge
/// (none for a watched hero, or a partner whose power isn't on the wire), on `you_card_frame`. Dimmed while knocked out,
/// the drop ring while a card is dragged, the aim badges top right.
@MainActor
final class MemberCardNode: SKNode {
    struct Look: Equatable {
        var name: String
        var portraitID: Int
        var classID: String
        var isMe: Bool
        var watched: Bool
        var showsPower: Bool
        var chips: [ArenaChip]
    }

    let width: CGFloat
    let height: CGFloat
    let slot: Int
    let look: Look
    private let hpLabel: PixelLabel
    let gauge: PowerGaugeNode?
    private let ringShape: SKShapeNode
    /// Task 10: my shield's pulse round the portrait.
    let shieldRing = PulseRingNode()
    /// The portrait's centre (in this node) and radius: the effects' anchor.
    let portraitCenter: CGPoint
    let portraitRadius: CGFloat
    let aims = AimBadgesNode()
    private var hp = (-1, -1)
    private var ring: SKColor?? = .none

    /// The card's height for `look` at this width and these settings (the party stack sizes the cards with it).
    static func height(_ look: Look, roomy: Bool, chipsLine: Bool, large: Bool, scale: CGFloat) -> CGFloat {
        metrics(look, roomy: roomy, chipsLine: chipsLine, large: large, scale: scale).height
    }

    private struct Metrics {
        var vpad, hpad, side, spacing, nameSize, classSize, chipSize, hpBarH, hpSize, row1, chipsRow, hpRow, gaugeH, stack, height: CGFloat
    }

    private static func metrics(_ m: Look, roomy: Bool, chipsLine: Bool, large: Bool, scale: CGFloat) -> Metrics {
        let big = m.isMe
        // Keep the full power gauge visible in short landscape layouts at larger text sizes.
        let compactPadding: CGFloat = scale > 1 ? 5 : 6
        let vpad: CGFloat = large ? 10 : (roomy ? 8 : compactPadding)
        let hpad: CGFloat = large ? 18 : 14
        let side: CGFloat = big && large ? 72 : (big && roomy ? 52 : (big ? 40 : 34))
        let nameSize = (big && large ? 18 : (big ? 14 : 12)) * scale
        let classSize = (large ? 13 : 11) * scale
        let chipSize = 10 * scale
        let hpBarH: CGFloat = large ? 10 : 8
        let hpSize = (large ? 13 : 11) * scale
        let row1 = max(DuelType.lineHeight(nameSize, .bold), DuelType.lineHeight(classSize))
        let chipsRow = !m.chips.isEmpty && chipsLine ? DuelType.lineHeight(chipSize, .bold) : 0
        let hpRow = max(hpBarH, DuelType.lineHeight(hpSize, .bold))
        let pip = ArenaMemberCard.gaugeHeight(isMe: big, large: large)
        let caption = DuelType.lineHeight(12 * scale, .bold)
        let gaugeH: CGFloat = !m.watched && m.showsPower ? (roomy ? caption + 3 + pip : max(caption, pip)) : 0
        let stack = row1 + (chipsRow > 0 ? 3 + chipsRow : 0) + 3 + hpRow + (gaugeH > 0 ? 3 + gaugeH : 0)
        return Metrics(vpad: vpad, hpad: hpad, side: side, spacing: large ? 14 : 10, nameSize: nameSize, classSize: classSize,
                       chipSize: chipSize, hpBarH: hpBarH, hpSize: hpSize, row1: row1, chipsRow: chipsRow, hpRow: hpRow, gaugeH: gaugeH,
                       stack: stack, height: 2 * vpad + max(side, stack))
    }

    init(_ look: Look, slot: Int, width: CGFloat, roomy: Bool, chipsLine: Bool, large: Bool, scale: CGFloat, catalog: RaidCatalog?) {
        let mt = Self.metrics(look, roomy: roomy, chipsLine: chipsLine, large: large, scale: scale)
        self.width = width
        self.height = mt.height
        self.slot = slot
        self.look = look
        let heroClass = catalog?.heroClass(look.classID)
        let classTitle = PlayerLabel.classTitle(classID: look.classID, catalogName: heroClass?.name)
        let name = PlayerLabel.name(name: look.name, classTitle: classTitle)
        let sx = mt.hpad + mt.side + mt.spacing
        let stackW = max(0, width - sx - mt.hpad)
        hpLabel = DuelType.label(.bold, mt.hpSize, DuelColors.text, .right)
        ringShape = DuelShape.rect(width, mt.height, radius: 10, stroke: DuelColors.gold, line: 3, inset: 1.5)
        if !look.watched && look.showsPower {
            gauge = PowerGaugeNode(width: stackW, maxPower: catalog?.powerMax ?? 10, name: heroClass?.powerName ?? DuelText.powerFallback,
                                   color: SKColor(heroClass?.powerColor ?? .orange), roomy: roomy,
                                   pipHeight: ArenaMemberCard.gaugeHeight(isMe: look.isMe, large: large), scale: scale)
        } else {
            gauge = nil
        }
        portraitCenter = CGPoint(x: mt.hpad + mt.side / 2, y: -mt.height / 2)
        portraitRadius = mt.side / 2
        super.init()
        if let frame = NineSliceNode("you_card_frame", size: CGSize(width: width, height: mt.height), pixelScale: 0.28)
            ?? NineSliceNode("hero_card_frame", size: CGSize(width: width, height: mt.height), pixelScale: 0.28) {
            addOrdered(frame)
        } else {
            addOrdered(DuelShape.rect(width, mt.height, radius: 8, fill: DuelColors.panel))
        }
        let portrait = PortraitNode(id: look.portraitID, side: mt.side)
        portrait.position = portraitCenter
        addOrdered(portrait)
        shieldRing.position = portraitCenter
        shieldRing.zPosition = 1
        addOrdered(shieldRing)

        let stack = SKNode()
        stack.position = CGPoint(x: sx, y: -(mt.height - mt.stack) / 2)
        addOrdered(stack)
        // Name and class; the status words get their own line when there's room, else they take the class's place.
        let nameText = DuelText.memberName(name, isMe: look.isMe, watched: look.watched)
        let nameLabel = DuelType.label(.bold, mt.nameSize, look.isMe ? DuelColors.gold : DuelColors.text)
        DuelType.fit(nameLabel, nameText, size: mt.nameSize, maxWidth: stackW, minScale: 0.7, weight: .bold)
        nameLabel.position = CGPoint(x: 0, y: -mt.row1 / 2)
        stack.addOrdered(nameLabel)
        let nameW = min(stackW, DuelType.width(nameText, nameLabel.fontSize, .bold))
        let afterName = CGPoint(x: nameW + 6, y: -mt.row1 / 2)
        if look.chips.isEmpty || chipsLine {
            let classLabel = DuelType.label(.regular, mt.classSize, DuelColors.muted)
            DuelType.fit(classLabel, classTitle, size: mt.classSize, maxWidth: max(0, stackW - afterName.x), minScale: 0.6)
            classLabel.position = afterName
            classLabel.isHidden = stackW - afterName.x < 12
            stack.addOrdered(classLabel)
        } else {
            Self.chips(look.chips, size: mt.chipSize, at: afterName, maxX: stackW, in: stack)
        }
        var y = -mt.row1
        if mt.chipsRow > 0 {
            y -= 3
            Self.chips(look.chips, size: mt.chipSize, at: CGPoint(x: 0, y: y - mt.chipsRow / 2), maxX: stackW, in: stack)
            y -= mt.chipsRow
        }
        y -= 3
        let realBar = HPBarNode(width: stackW, height: mt.hpBarH, color: FxColor.of(.heal), trackColor: FxColor.of(.trackDark),
                                trackAlpha: FxColor.alpha(FxEngine.hpTrackAlpha), trail: look.isMe ? FxColor.of(.gold) : nil)
        realBar.position = CGPoint(x: 0, y: y - (mt.hpRow - mt.hpBarH) / 2)
        stack.addOrdered(realBar)
        self.realBar = realBar
        stackWidth = stackW
        hpLabel.position = CGPoint(x: stackW, y: y - mt.hpRow / 2)
        stack.addOrdered(hpLabel)
        y -= mt.hpRow
        if let gauge {
            gauge.position = CGPoint(x: 0, y: y - 3)
            stack.addOrdered(gauge)
        }
        ringShape.isHidden = true
        ringShape.zPosition = 1
        addOrdered(ringShape)
        aims.position = CGPoint(x: width - 6, y: -6)
        aims.zPosition = 2
        addOrdered(aims)
    }

    private(set) var realBar: HPBarNode?
    private var stackWidth: CGFloat = 0

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The status words in a row in their colours, " · " between, cut at the end when the row is short.
    private static func chips(_ chips: [ArenaChip], size: CGFloat, at p: CGPoint, maxX: CGFloat, in parent: SKNode) {
        var x = p.x
        for (i, chip) in chips.enumerated() {
            for (text, color) in (i > 0 ? [(DuelText.separator, DuelColors.muted)] : []) + [(chip.text, SKColor(chip.color))] {
                let w = DuelType.width(text, size, .bold)
                let l = DuelType.label(.bold, size, color)
                l.text = text
                l.position = CGPoint(x: x, y: p.y)
                l.isHidden = x + w > maxX + 0.5
                parent.addOrdered(l)
                x += w
            }
        }
    }


    func set(hp: Int, maxHp: Int, ring: SKColor?, dimmed: Bool, aims list: [DuelAimBadge]) {
        if hp != self.hp.0 || maxHp != self.hp.1 {
            self.hp = (hp, maxHp)
            let text = DuelText.hp(hp, maxHp)
            hpLabel.text = text
            realBar?.resize(width: max(10, stackWidth - 8 - DuelType.width(text, hpLabel.fontSize, .bold)))
            // The bar and the gauge follow the effects' tracks (DuelScene+Fx).
        }
        set(ring: ring)
        let a: CGFloat = dimmed ? 0.55 : 1
        if alpha != a { alpha = a }
        aims.set(list)
    }

    /// The drop ring alone (a drag moving).
    func set(ring: SKColor?) {
        if self.ring != .some(ring) {
            self.ring = .some(ring)
            ringShape.isHidden = ring == nil
            if let ring { ringShape.strokeColor = ring }
        }
    }

    var ringColor: SKColor? { ring ?? nil }
}
