import CoreText
import RRFormat
import SpriteKit
import SwiftUI
#if canImport(UIKit)
import UIKit
private typealias BoothFont = UIFont
#else
import AppKit
private typealias BoothFont = NSFont
#endif

// The booth's live-match pieces in SpriteKit (plan 2026-12-04 Task 11): the SwiftUI `BoothCard` panels, the fighter card
// (`BoothFighterCard`) and the watcher chip (`WatcherChip`), at the same sizes, colours and words. Built once, in top-left
// terms (origin the top-left corner, y negative down); their `set` methods touch a node only when its value changed.

/// The booth's text helpers: the baseline of a line, a tail-truncated line, the status words in their colours.
@MainActor
enum BoothType {
    private static var ascents: [String: CGFloat] = [:]

    /// The font's ascent at `size` (a line's baseline below its top).
    static func ascent(_ size: CGFloat, _ weight: Font.Weight) -> CGFloat {
        let key = "\(weight == .bold || weight == .heavy ? "b" : "r")\(size)"
        if let a = ascents[key] { return a }
        let a = CTFontGetAscent(CTFontCreateWithName(PixelFont.name(weight) as CFString, size, nil))
        ascents[key] = a
        return a
    }

    /// `text` cut at the tail with "…" so it fits `maxWidth` (`lineLimit(1)`, `.truncationMode(.tail)`).
    static func truncated(_ text: String, _ size: CGFloat, _ weight: Font.Weight, maxWidth: CGFloat) -> String {
        guard DuelType.width(text, size, weight) > maxWidth else { return text }
        var chars = Array(text)
        while !chars.isEmpty {
            chars.removeLast()
            let t = String(chars).trimmingCharacters(in: .whitespaces) + "…"
            if DuelType.width(t, size, weight) <= maxWidth { return t }
        }
        return ""
    }

    /// The Arena's status words (`ArenaChip.statuses`), each in its colour, joined by the duel's separator in muted.
    static func chips(_ list: [ArenaChip], size: CGFloat) -> NSAttributedString {
        PixelFont.register()
        let font = BoothFont(name: PixelFont.name(.bold), size: size) ?? BoothFont.systemFont(ofSize: size)
        let out = NSMutableAttributedString()
        for (i, chip) in list.enumerated() {
            if i > 0 {
                out.append(NSAttributedString(string: DuelText.separator, attributes: [.font: font, .foregroundColor: DuelColors.muted,
                                                                                      .ligature: 0]))
            }
            out.append(NSAttributedString(string: chip.text, attributes: [.font: font, .foregroundColor: SKColor(chip.color), .ligature: 0]))
        }
        return out
    }
}

/// The booth's textures: the framed card's panel gradient (`BoothStyle.panelTop` → `panel`, both at 0.95), made once.
@MainActor
enum BoothTextures {
    static let panel: SKTexture = {
        let h = 64
        let ctx = CGContext(data: nil, width: 1, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: CGColorSpaceCreateDeviceRGB(),
                            bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let colors = [SKColor(BoothStyle.panel).withAlphaComponent(0.95).cgColor, SKColor(BoothStyle.panelTop).withAlphaComponent(0.95).cgColor]
        let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceRGB(), colors: colors as CFArray, locations: [0, 1])!
        // y up: the bottom row is the panel, the top row the lighter panelTop.
        ctx.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: 0, y: h), options: [])
        let t = SKTexture(cgImage: ctx.makeImage()!)
        t.filteringMode = .linear
        return t
    }()
}

/// A `BoothCard` of `size`: `.framed` (the purple gradient under `message_frame`, 0.2 pt per pixel) or `.quiet` (the
/// tile's thin frame in muted purple), with the hard drop shadow 2 pt below and the gold ring a winner gets.
@MainActor
final class BoothPanelNode: SKNode {
    enum Style { case framed, quiet }
    private let highlight: SKShapeNode

    init(size: CGSize, style: Style, scale s: CGFloat) {
        let corner = (style == .framed ? 6 : 5) * s
        highlight = DuelShape.rect(size.width, size.height, radius: corner, stroke: DuelColors.gold, line: 3 * s, inset: 1.5 * s)
        super.init()
        let shadow = DuelShape.rect(size.width, size.height, radius: corner, fill: SKColor.black.withAlphaComponent(0.9))
        shadow.position = CGPoint(x: 0, y: -2 * s)
        addOrdered(shadow)
        switch style {
        case .framed:
            let panel = SKSpriteNode(texture: BoothTextures.panel, size: CGSize(width: size.width - 2 * s, height: size.height - 2 * s))
            panel.anchorPoint = CGPoint(x: 0, y: 1)
            panel.position = CGPoint(x: s, y: -s)
            addOrdered(panel)
            if let frame = NineSliceNode("message_frame", size: size, pixelScale: 0.2 * s) { addOrdered(frame) }
        case .quiet:
            addOrdered(DuelShape.rect(size.width, size.height, radius: corner, fill: SKColor(BoothStyle.panel).withAlphaComponent(0.9)))
            addOrdered(DuelShape.rect(size.width, size.height, radius: max(0, corner - 2 * s), stroke: SKColor(BoothStyle.frameInner),
                                      line: 1.5 * s, inset: 2 * s + 0.75 * s))
            addOrdered(DuelShape.rect(size.width, size.height, radius: corner, stroke: SKColor(BoothStyle.quietFrame), line: 2 * s, inset: s))
        }
        highlight.isHidden = true
        addOrdered(highlight)
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    func set(highlighted: Bool) {
        if highlight.isHidden == highlighted { highlight.isHidden = !highlighted }
    }
}

/// One fighter on the booth (`BoothFighterCard`): the portrait (ringed in its glowing weakness, grey once knocked out)
/// beside the name and class with the current ping on the right, the status words, the HP bar with its numbers, and the
/// 60 s ping graph (`"ping.<slot>"`; none for a bot, which reads "BOT"). Before play begins the bar is full, no numbers.
/// The winner's card is ringed gold, the loser's at 0.75. `scale` is the card's (1v1: the booth's × 1.25).
@MainActor
final class BoothFighterNode: SKNode {
    enum Result: Equatable { case none, won, lost }

    let seat: TourneyMatchSeat
    let width: CGFloat
    let height: CGFloat
    /// Where the card stands with no shake (the effects shake the hit card around it).
    var basePosition: CGPoint = .zero
    let graph: BoothPingGraphNode?
    let bar: HPBarNode
    /// The portrait's centre and radius in the card's points (the effects' anchor).
    let portraitCenter: CGPoint
    let portraitRadius: CGFloat

    private let s: CGFloat
    private let panel: BoothPanelNode
    private let portrait: PortraitNode
    private let glowRing: SKShapeNode
    private let nameLabel: PixelLabel
    private let classLabel: PixelLabel
    private let readingLabel: PixelLabel
    private let chipsLabel: SKLabelNode
    private let hpLabel: PixelLabel
    private let heroName: String
    private let classText: String
    private let textX: CGFloat
    private let textW: CGFloat
    private let barRow: CGFloat

    private(set) var hero: TourneyHeroSnapshot?
    private var heroSet = false
    private(set) var result: Result = .none
    private(set) var reading = ""
    private var readingColor: SKColor?
    private var hpWidthMax = -1

    // Sizes at scale 1 (the SwiftUI card's).
    static let portraitSide: CGFloat = 46
    static let pad: CGFloat = 11

    /// The card's height at `scale`: its padding and the taller of the portrait box and the text column.
    static func height(scale s: CGFloat, bot: Bool) -> CGFloat {
        content(scale: s, bot: bot) + 2 * pad * s
    }

    private static func row1(_ s: CGFloat) -> CGFloat { max(DuelType.lineHeight(15 * s, .heavy), DuelType.lineHeight(12 * s, .bold)) }

    private static func content(scale s: CGFloat, bot: Bool) -> CGFloat {
        let right = row1(s) + 4 * s + DuelType.lineHeight(10 * s, .bold) + 4 * s + max(8 * s, DuelType.lineHeight(10 * s, .bold))
            + (bot ? 0 : 4 * s + 16 * s)
        return max((portraitSide + 8) * s, right)
    }

    init(seat: TourneyMatchSeat, name: String, className: String, width: CGFloat, scale s: CGFloat) {
        self.seat = seat
        self.width = width
        self.s = s
        heroName = name
        classText = DuelText.separator + className
        height = Self.height(scale: s, bot: seat.bot)
        panel = BoothPanelNode(size: CGSize(width: width, height: height), style: .framed, scale: s)
        let padH = Self.pad * s * 1.15, padV = Self.pad * s
        let box = (Self.portraitSide + 8) * s
        portraitCenter = CGPoint(x: padH + box / 2, y: -(padV + box / 2))
        portraitRadius = Self.portraitSide * s / 2
        portrait = PortraitNode(id: seat.portraitId > 0 ? seat.portraitId : 1, side: Self.portraitSide * s)
        glowRing = SKShapeNode(circleOfRadius: (box - 3 * s) / 2)
        textX = padH + box + 9 * s
        textW = max(0, width - textX - padH)
        nameLabel = DuelType.label(.heavy, 15 * s, DuelColors.text)
        classLabel = DuelType.label(.regular, 11 * s, DuelColors.muted)
        readingLabel = DuelType.label(.bold, 12 * s, DuelColors.muted, .right)
        chipsLabel = SKLabelNode()
        hpLabel = DuelType.label(.bold, 10 * s, DuelColors.text, .right)
        let row1 = Self.row1(s)
        let chipsH = DuelType.lineHeight(10 * s, .bold)
        let hpRowH = max(8 * s, DuelType.lineHeight(10 * s, .bold))
        barRow = padV + row1 + 4 * s + chipsH + 4 * s + hpRowH / 2
        bar = HPBarNode(width: textW, height: 8 * s, color: DuelColors.ok, trackColor: SKColor(BoothStyle.graphBack), trackAlpha: 1)
        if seat.bot {
            graph = nil
        } else {
            graph = BoothPingGraphNode(width: textW, height: 16 * s, lineWidth: 1.2 * s)
        }
        super.init()
        addOrdered(panel)
        glowRing.position = portraitCenter
        glowRing.fillColor = .clear
        glowRing.lineWidth = 3 * s
        glowRing.isHidden = true
        portrait.position = portraitCenter
        addOrdered(portrait)
        addOrdered(glowRing)
        // Row 1 on one baseline: the name, " · class", the reading on the right.
        let baseline = -(padV + Self.ascent(row1, s))
        for l in [nameLabel, classLabel, readingLabel] {
            l.verticalAlignmentMode = .baseline
            addOrdered(l)
        }
        nameLabel.position = CGPoint(x: textX, y: baseline)
        readingLabel.position = CGPoint(x: textX + textW, y: baseline)
        chipsLabel.horizontalAlignmentMode = .left
        chipsLabel.verticalAlignmentMode = .center
        chipsLabel.position = CGPoint(x: textX, y: -(padV + row1 + 4 * s + chipsH / 2))
        addOrdered(chipsLabel)
        bar.position = CGPoint(x: textX, y: -(barRow - 4 * s))
        addOrdered(bar)
        hpLabel.position = CGPoint(x: textX + textW, y: -barRow)
        hpLabel.isHidden = true
        addOrdered(hpLabel)
        if let graph {
            graph.name = "ping.\(seat.slot)"
            graph.position = CGPoint(x: textX, y: -(padV + row1 + 4 * s + chipsH + 4 * s + hpRowH + 4 * s))
            addOrdered(graph)
        }
        layoutName()
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// The baseline of row 1 below its top: the taller font's ascent, the other centred on the same baseline.
    private static func ascent(_ row: CGFloat, _ s: CGFloat) -> CGFloat {
        let nameH = DuelType.lineHeight(15 * s, .heavy)
        return (row - nameH) / 2 + BoothType.ascent(15 * s, .heavy)
    }

    /// The name and " · class" share what the reading leaves, cut at the tail.
    private func layoutName() {
        let readingW = reading.isEmpty ? 0 : DuelType.width(reading, 12 * s, .bold) + 4 * s
        let room = max(0, textW - readingW)
        let nameW = DuelType.width(heroName, 15 * s, .heavy)
        if nameW >= room {
            nameLabel.text = BoothType.truncated(heroName, 15 * s, .heavy, maxWidth: room)
            classLabel.text = ""
        } else {
            if nameLabel.text != heroName { nameLabel.text = heroName }
            classLabel.text = BoothType.truncated(classText, 11 * s, .regular, maxWidth: room - nameW)
        }
        let x = textX + DuelType.width(nameLabel.text ?? "", 15 * s, .heavy)
        if classLabel.position.x != x { classLabel.position = CGPoint(x: x, y: nameLabel.position.y) }
    }

    /// The hero as the feed has it now (nil before play begins); nothing is touched when it is the same.
    func set(hero new: TourneyHeroSnapshot?) {
        guard !heroSet || new != hero else { return }
        heroSet = true
        hero = new
        let glow = new.flatMap { $0.glowing ? RaidElement(rawValue: $0.weakness) : nil }
        let ko = new?.knockedOut == true
        portrait.set(grey: ko)
        glowRing.isHidden = glow == nil
        if let glow { glowRing.strokeColor = ko ? DuelTextures.greyed(SKColor(glow.color)) : SKColor(glow.color) }
        let list = new.map {
            ArenaChip.statuses(weakness: RaidElement(rawValue: $0.weakness) ?? .physical, glowing: $0.glowing, shielded: $0.shielded,
                               reflecting: $0.reflecting, poisoned: $0.poisoned, marked: $0.marked, knockedOut: $0.knockedOut, effects: $0.effects)
        } ?? []
        chipsLabel.attributedText = list.isEmpty ? nil : BoothType.chips(list, size: 10 * s)
        chipsText = list.map(\.text).joined(separator: DuelText.separator)
        if let h = new {
            hpLabel.isHidden = false
            hpLabel.text = DuelText.hp(h.hp, h.maxHp)
            // The bar gives way to the widest numbers this hero can show.
            if h.maxHp != hpWidthMax {
                hpWidthMax = h.maxHp
                let w = DuelType.width(DuelText.hp(h.maxHp, h.maxHp), 10 * s, .bold)
                bar.resize(width: max(0, textW - 6 * s - w))
            }
        } else {
            hpLabel.isHidden = true
            if hpWidthMax != -1 { hpWidthMax = -1; bar.resize(width: textW) }
            bar.set(fraction: 1)
            bar.set(color: DuelColors.ok)
        }
    }

    /// The status words as read aloud.
    private(set) var chipsText = ""

    func set(result new: Result) {
        guard new != result else { return }
        result = new
        panel.set(highlighted: new == .won)
        nameLabel.fontColor = new == .won ? DuelColors.gold : DuelColors.text
        let a: CGFloat = new == .lost ? 0.75 : 1
        if alpha != a { alpha = a }
    }

    /// The ping reading on the right ("28 ms", "BOT", a link word), in its colour; true when its words changed.
    @discardableResult
    func set(reading text: String, color: SKColor) -> Bool {
        if color != readingColor { readingColor = color; readingLabel.fontColor = color }
        guard text != reading else { return false }
        reading = text
        readingLabel.text = text
        layoutName()
        return true
    }

    /// The bar from the effects' HP track (`FxEngine.hp(slot:)`): green, orange under 30 %.
    func set(shownHP fraction: CGFloat) {
        bar.set(fraction: fraction)
        bar.set(color: fraction < 0.3 ? DuelColors.warn : DuelColors.ok)
    }

    /// The card's words as one element (SwiftUI's `.accessibilityElement(children: .combine)`).
    var spoken: String {
        [PortraitBadge.spoken(seat.portraitId > 0 ? seat.portraitId : 1), heroName + classText, reading, chipsText,
         hero.map { DuelText.hp($0.hp, $0.maxHp) } ?? ""]
            .filter { !$0.trimmingCharacters(in: .whitespaces).isEmpty }.joined(separator: ", ")
    }
}

/// A watcher on the live match's strip (`WatcherChip`): portrait, name, ping and a small graph without the dashed line.
@MainActor
final class BoothWatcherChipNode: SKNode {
    let row: TourneyHostRow
    private let s: CGFloat
    private let back: SKShapeNode
    private let edge: SKShapeNode
    private let nameLabel: PixelLabel
    private let readingLabel: PixelLabel
    let graph: BoothPingGraphNode
    private(set) var width: CGFloat = 0
    let height: CGFloat
    private(set) var reading = ""

    static func height(scale s: CGFloat) -> CGFloat {
        max(18 * s, DuelType.lineHeight(11 * s, .bold), DuelType.lineHeight(10 * s, .bold), 13 * s) + 6 * s
    }

    init(row: TourneyHostRow, scale s: CGFloat) {
        self.row = row
        self.s = s
        height = Self.height(scale: s)
        back = SKShapeNode()
        back.fillColor = SKColor(BoothStyle.chipBack)
        back.strokeColor = .clear
        edge = SKShapeNode()
        edge.fillColor = .clear
        edge.strokeColor = SKColor(BoothStyle.chipEdge)
        edge.lineWidth = 1
        nameLabel = DuelType.label(.bold, 11 * s, DuelColors.text)
        readingLabel = DuelType.label(.bold, 10 * s, DuelColors.muted)
        graph = BoothPingGraphNode(width: 44 * s, height: 13 * s, lineWidth: 1 * s, dashed: false)
        super.init()
        addOrdered(back); addOrdered(edge)
        let portrait = PortraitNode(id: row.portraitID > 0 ? row.portraitID : 1, side: 18 * s)
        portrait.position = CGPoint(x: 6 * s + 9 * s, y: -height / 2)
        addOrdered(portrait)
        nameLabel.text = row.name
        nameLabel.position = CGPoint(x: 6 * s + 18 * s + 5 * s, y: -height / 2)
        addOrdered(nameLabel)
        addOrdered(readingLabel)
        addOrdered(graph)
        place()
    }

    @available(*, unavailable) required init?(coder: NSCoder) { fatalError() }

    /// True when its words changed.
    @discardableResult
    func set(reading text: String, color: SKColor) -> Bool {
        if readingLabel.fontColor != color { readingLabel.fontColor = color }
        guard text != reading else { return false }
        reading = text
        readingLabel.text = text
        place()
        return true
    }

    /// Lays the chip out for its reading's width (once a second at most).
    private func place() {
        let nameW = DuelType.width(row.name, 11 * s, .bold)
        let readW = reading.isEmpty ? 0 : DuelType.width(reading, 10 * s, .bold)
        var x = 6 * s + 18 * s + 5 * s + nameW + 5 * s
        readingLabel.position = CGPoint(x: x, y: -height / 2)
        x += readW + (reading.isEmpty ? 0 : 5 * s)
        graph.position = CGPoint(x: x, y: -(height - 13 * s) / 2)
        let w = x + 44 * s + 6 * s
        guard abs(w - width) > 0.25 else { return }
        width = w
        back.path = DuelShape.path(w, height, radius: 4 * s)
        edge.path = CGPath(roundedRect: CGRect(x: 0.5, y: -height + 0.5, width: w - 1, height: height - 1),
                           cornerWidth: 4 * s, cornerHeight: 4 * s, transform: nil)
    }

    var spoken: String {
        [PortraitBadge.spoken(row.portraitID > 0 ? row.portraitID : 1), row.name, reading].filter { !$0.isEmpty }.joined(separator: ", ")
    }
}
