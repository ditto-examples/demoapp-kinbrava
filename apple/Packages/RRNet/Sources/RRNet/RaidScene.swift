import SpriteKit
import SwiftUI

/// Host battle scene, designed at 480×360 and scaled to fit. Gray boxes for now; pixel art
/// replaces them later (docs/05-art-direction.md). Untextured sprites and bitmap-style labels keep
/// it crisp at any scale; real textures will use `.nearest` filtering.
final class RaidScene: SKScene {
    weak var table: TableHost?

    private let statusLabel = RaidScene.label(size: 14)
    private let roomLabel = RaidScene.label(size: 11)
    private let scoreLabel = RaidScene.label(size: 11)
    private var monsterNodes: [MonsterNode] = []
    private var slots: [SlotNode] = []
    private var lootNodes: [Int: SKNode] = [:]
    private var reticles: [Int: SKShapeNode] = [:]
    private var lastEventID = 0
    /// Wing background (art/backgrounds), dimmed so monsters and labels stand out.
    private let backdrop = SKSpriteNode()
    private let dim = SKSpriteNode(color: SKColor(white: 0, alpha: 0.28), size: CGSize(width: 480, height: 360))
    private var backdropWing = ""

    override init(size: CGSize = CGSize(width: 480, height: 360)) {
        super.init(size: size)
        scaleMode = .aspectFit
        backgroundColor = SKColor(red: 0.07, green: 0.12, blue: 0.13, alpha: 1) // Fungal Cavern teal-black
        build()
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    static func label(size: CGFloat) -> SKLabelNode {
        let l = SKLabelNode(fontNamed: PixelFont.name(.bold))
        l.fontSize = size
        l.fontColor = .white
        l.verticalAlignmentMode = .center
        return l
    }

    private func build() {
        backdrop.position = CGPoint(x: 240, y: 180)
        backdrop.size = CGSize(width: 480, height: 360)
        backdrop.zPosition = -20
        backdrop.isHidden = true
        dim.position = backdrop.position
        dim.zPosition = -19
        dim.isHidden = true
        addChild(backdrop)
        addChild(dim)
        let floor = SKSpriteNode(color: SKColor(red: 0.10, green: 0.18, blue: 0.17, alpha: 1), size: CGSize(width: 480, height: 110))
        floor.position = CGPoint(x: 240, y: 55)
        floor.name = "floor"
        addChild(floor)
        applyBackdrop(wing: "fungal_cavern") // the lobby shows the start wing

        for _ in 0..<3 {
            let node = MonsterNode()
            node.isHidden = true
            addChild(node)
            monsterNodes.append(node)
        }
        statusLabel.position = CGPoint(x: 240, y: 140)
        roomLabel.position = CGPoint(x: 10, y: 345)
        roomLabel.horizontalAlignmentMode = .left
        scoreLabel.position = CGPoint(x: 470, y: 345)
        scoreLabel.horizontalAlignmentMode = .right
        [statusLabel, roomLabel, scoreLabel].forEach(addChild)

        for i in 0..<4 {
            let slot = SlotNode(index: i)
            slot.position = CGPoint(x: 60 + CGFloat(i) * 120, y: 54)
            addChild(slot)
            slots.append(slot)
        }
    }

    /// Monster positions for 1–3 monsters.
    private func monsterPosition(_ index: Int, of count: Int) -> CGPoint {
        let xs: [[CGFloat]] = [[240], [150, 330], [90, 240, 390]]
        let row = xs[max(0, min(2, count - 1))]
        return CGPoint(x: row[min(index, row.count - 1)], y: 230)
    }

    private func applyBackdrop(wing: String) {
        guard wing != backdropWing else { return }
        backdropWing = wing
        let floor = childNode(withName: "floor")
        if let cg = BackgroundArt.cgImage(wing: wing) {
            let texture = SKTexture(cgImage: cg)
            texture.filteringMode = .linear // 576 → 480: not a whole-number scale, so smooth
            backdrop.texture = texture
            backdrop.isHidden = false
            dim.isHidden = false
            floor?.isHidden = true
        } else {
            backdrop.isHidden = true
            dim.isHidden = true
            floor?.isHidden = false
        }
    }

    override func update(_ currentTime: TimeInterval) {
        // SpriteKit calls update on the main thread.
        MainActor.assumeIsolated { render() }
    }

    @MainActor
    private func render() {
        guard let table else { return }
        let snapshot = table.snapshot
        let monsters = snapshot?.monsters ?? []
        if let wing = snapshot?.wing { applyBackdrop(wing: wing) }

        for (i, node) in monsterNodes.enumerated() {
            if i < monsters.count {
                node.isHidden = false
                node.place(at: monsterPosition(i, of: monsters.count), scale: monsters.count >= 3 ? 0.78 : 1)
                node.update(monsters[i])
            } else {
                node.isHidden = true
            }
        }

        if let s = snapshot {
            let kind = s.kind == .normal ? "" : " · \(s.kind.rawValue.uppercased())"
            roomLabel.text = "ROOM \(s.roomIndex + 1)\(kind)"
            roomLabel.fontColor = s.kind == .elite ? SKColor(Palette.warn) : (s.kind == .treasure ? SKColor(Palette.gold) : .white)
            scoreLabel.text = "SCORE \(s.score)\(s.combos > 0 ? "  COMBOS \(s.combos)" : "")"
            scoreLabel.fontColor = SKColor(Palette.gold)
        } else {
            roomLabel.text = ""
            scoreLabel.text = ""
        }

        if snapshot == nil || monsters.isEmpty {
            statusLabel.text = table.players.isEmpty ? "JOIN WITH CODE \(table.joinCode)" : "READY · PRESS START"
            statusLabel.fontColor = SKColor(Palette.gold)
        } else if snapshot!.cleared {
            statusLabel.text = "ROOM CLEARED!"
            statusLabel.fontColor = SKColor(Palette.ok)
        } else if let s = snapshot, !s.players.isEmpty, s.players.allSatisfy(\.down) {
            statusLabel.text = "PARTY DOWN…"
            statusLabel.fontColor = SKColor(Palette.warn)
        } else {
            statusLabel.text = ""
        }

        // Party lineup.
        let seats = snapshot?.players ?? []
        for i in 0..<4 {
            let player = table.players[i]
            let seat = player.flatMap { p in seats.first { $0.id == p.playerID } }
            let guardName = seat?.guardedBy.flatMap { id in table.players.values.first { $0.playerID == id } }.map { String($0.deviceName.prefix(10)).uppercased() }
            slots[i].update(player: player, seat: seat, guardName: guardName,
                            powerFraction: seat.map { Double($0.powerMilli) / Double(table.catalog.powerMax * 1000) },
                            powerColor: player.flatMap { table.catalog.heroClass($0.classID)?.powerColor } ?? .orange)
        }

        renderLoot(snapshot?.loot ?? [])

        // Aim reticles: drag position on the phone → play area above the lineup.
        for i in 0..<4 {
            let player = table.players[i]
            let reticle = reticles[i] ?? makeReticle(i)
            reticle.isHidden = !(player?.aiming ?? false) || !(player?.connected ?? false)
            if let p = player {
                let target = CGPoint(x: 20 + p.x * 440, y: 340 - p.y * 220)
                reticle.run(.move(to: target, duration: 0.07)) // smooth between 15 Hz updates
            }
        }

        for event in table.events where event.id > lastEventID {
            lastEventID = event.id
            animate(event, monsterCount: monsters.count)
        }
    }

    private func renderLoot(_ loot: [RaidLootSnapshot]) {
        let open = loot.filter { $0.claimedBy == nil }
        for (id, node) in lootNodes where !open.contains(where: { $0.lootID == id }) {
            node.run(.sequence([.group([.scale(to: 1.6, duration: 0.25), .fadeOut(withDuration: 0.25)]), .removeFromParent()]))
            lootNodes[id] = nil
        }
        for (i, item) in open.enumerated() where lootNodes[item.lootID] == nil {
            let node = SKNode()
            let flask = SKSpriteNode(color: item.name.contains("Health") ? SKColor(red: 0.9, green: 0.25, blue: 0.3, alpha: 1)
                                                                     : SKColor(red: 0.35, green: 0.6, blue: 1, alpha: 1),
                                     size: CGSize(width: 16, height: 20))
            let label = Self.label(size: 8)
            label.text = "TAP ON YOUR PHONE"
            label.position = CGPoint(x: 0, y: -18)
            node.addChild(flask)
            node.addChild(label)
            node.position = CGPoint(x: 200 + CGFloat(i) * 80, y: 125)
            node.zPosition = 15
            node.run(.repeatForever(.sequence([.moveBy(x: 0, y: 4, duration: 0.4), .moveBy(x: 0, y: -4, duration: 0.4)])))
            addChild(node)
            lootNodes[item.lootID] = node
        }
    }

    private func makeReticle(_ slot: Int) -> SKShapeNode {
        let node = SKShapeNode(circleOfRadius: 12)
        node.lineWidth = 3
        node.strokeColor = SKColor(Palette.slots[slot])
        node.fillColor = SKColor(Palette.slots[slot]).withAlphaComponent(0.25)
        node.isAntialiased = false
        node.zPosition = 10
        addChild(node)
        reticles[slot] = node
        return node
    }

    /// A seated hero's name (from presence metadata) for scene text; players aren't numbered.
    private func who(_ slot: Int) -> String {
        table?.players[slot].map { String($0.deviceName.prefix(10)).uppercased() } ?? "HERO"
    }

    // MARK: Animations

    private func animate(_ event: SceneEvent, monsterCount: Int) {
        switch event.kind {
        case let .cast(slot, cardName, outcome, targetSlot):
            if let targetSlot {
                floatText(cardName.uppercased(), at: CGPoint(x: slots[targetSlot].position.x, y: 100), size: 10,
                          color: SKColor(Palette.slots[slot % Palette.slots.count]), tag: "from \(who(slot))", tagColor: .white)
            } else {
                let count = max(1, monsterCount)
                if outcome.monsterIndex < 0 {
                    monsterNodes.prefix(count).forEach { $0.shake() }
                } else if outcome.monsterIndex < monsterNodes.count {
                    monsterNodes[outcome.monsterIndex].shake()
                }
                let at = monsterPosition(max(0, outcome.monsterIndex), of: count)
                floatText("\(outcome.damage)\(outcome.weakness ? "!" : "")", at: at, size: outcome.combo ? 22 : (outcome.weakness ? 18 : 14),
                          color: outcome.weakness || outcome.combo ? SKColor(Palette.gold) : .white,
                          tag: "\(who(slot)) \(cardName)", tagColor: SKColor(Palette.slots[slot % Palette.slots.count]))
            }
            for (n, combo) in outcome.combos.enumerated() { banner(combo.title, color: SKColor(combo.color), delay: Double(n) * 0.5) }
        case let .attack(monsterIndex, slot, damage, blocked, dodged, guardSlot, knockedDown):
            if monsterIndex < monsterNodes.count { monsterNodes[monsterIndex].lunge() }
            let hurtSlot = guardSlot ?? slot
            let text = dodged ? "DODGE" : (blocked ? "BLOCK" : "-\(damage)")
            let color: SKColor = dodged || blocked ? SKColor(RaidElement.holy.color) : SKColor(Palette.warn)
            floatText(text, at: CGPoint(x: slots[hurtSlot].position.x, y: 95), size: 14, color: color,
                      tag: guardSlot != nil ? "GUARDED \(who(slot))" : nil, tagColor: .white)
            if !blocked && !dodged { slots[hurtSlot].flash(SKColor(Palette.warn)) }
            if knockedDown { banner("\(who(hurtSlot)) DOWN!", color: SKColor(Palette.warn), delay: 0) }
        case let .poison(monsterIndex, damage):
            floatText("\(damage)", at: monsterPosition(monsterIndex, of: max(1, monsterCount)), size: 11,
                      color: SKColor(RaidElement.poison.color), tag: nil, tagColor: .white)
        case let .splash(damage):
            floatText("STEAM \(damage)", at: CGPoint(x: 240, y: 290), size: 14, color: .white, tag: nil, tagColor: .white)
        case let .healed(slot, amount, quality):
            let q = switch quality {
            case .perfect: " PERFECT"
            case .missed: " (missed)"
            default: ""
            }
            floatText("+\(amount)\(q)", at: CGPoint(x: slots[slot].position.x, y: 95), size: 13,
                      color: SKColor(Palette.ok), tag: nil, tagColor: .white)
            slots[slot].flash(SKColor(Palette.ok))
        case let .up(slot):
            floatText("BACK UP", at: CGPoint(x: slots[slot].position.x, y: 95), size: 11, color: SKColor(Palette.ok), tag: nil, tagColor: .white)
        case let .loot(slot, name):
            floatText("\(who(slot)) \(name.uppercased())", at: CGPoint(x: 240, y: 125), size: 12, color: SKColor(Palette.gold), tag: "+50", tagColor: .white)
        case let .cleared(clean, points):
            if clean { banner("NO KNOCKDOWNS +\(points)", color: SKColor(Palette.ok), delay: 0.6) }
        }
    }

    private func floatText(_ text: String, at: CGPoint, size: CGFloat, color: SKColor, tag: String?, tagColor: SKColor) {
        let label = Self.label(size: size)
        label.text = text
        label.fontColor = color
        label.position = CGPoint(x: at.x + CGFloat.random(in: -30...30), y: at.y + CGFloat.random(in: -6...20))
        label.zPosition = 20
        addChild(label)
        label.run(.sequence([.group([.moveBy(x: 0, y: 40, duration: 0.9), .sequence([.wait(forDuration: 0.5), .fadeOut(withDuration: 0.4)])]), .removeFromParent()]))
        if let tag {
            let t = Self.label(size: 8)
            t.text = tag
            t.fontColor = tagColor
            t.position = CGPoint(x: label.position.x, y: label.position.y - 13)
            t.zPosition = 20
            addChild(t)
            t.run(.sequence([.group([.moveBy(x: 0, y: 40, duration: 0.9), .fadeOut(withDuration: 0.9)]), .removeFromParent()]))
        }
    }

    private func banner(_ text: String, color: SKColor, delay: Double) {
        let banner = Self.label(size: 30)
        banner.text = text
        banner.fontColor = color
        banner.position = CGPoint(x: 240, y: 310)
        banner.zPosition = 30
        banner.setScale(0.3)
        banner.alpha = 0
        addChild(banner)
        banner.run(.sequence([.wait(forDuration: delay), .fadeIn(withDuration: 0), .scale(to: 1.15, duration: 0.15), .scale(to: 1, duration: 0.1),
                              .wait(forDuration: 0.8), .fadeOut(withDuration: 0.3), .removeFromParent()]))
    }
}

/// One monster: gray box with eyes, weakness glow, frost / poison / mark overlays, HP bar.
private final class MonsterNode: SKNode {
    private let glow = SKSpriteNode(color: .clear, size: CGSize(width: 116, height: 104))
    private let body = SKSpriteNode(color: SKColor(white: 0.45, alpha: 1), size: CGSize(width: 100, height: 88))
    private let frost = SKSpriteNode(color: SKColor(red: 0.6, green: 0.85, blue: 1, alpha: 0.55), size: CGSize(width: 100, height: 88))
    private let eyes = SKSpriteNode(color: SKColor(white: 0.1, alpha: 1), size: CGSize(width: 50, height: 9))
    private let nameLabel = RaidScene.label(size: 10)
    private let hpBack = SKSpriteNode(color: SKColor(white: 0.15, alpha: 1), size: CGSize(width: 110, height: 8))
    private let hpFill = SKSpriteNode(color: SKColor(red: 0.85, green: 0.25, blue: 0.25, alpha: 1), size: CGSize(width: 110, height: 8))
    private let hpLabel = RaidScene.label(size: 8)
    private let weakLabel = RaidScene.label(size: 9)
    private let statusLabel = RaidScene.label(size: 8)
    /// The PixelLab sprite, plus a copy of it tinted in the weakness color as an outline glow.
    private let sprite = SKSpriteNode()
    private let spriteGlow = SKSpriteNode()
    private var spriteWire: UInt32 = 0
    private var home = CGPoint.zero

    override init() {
        super.init()
        frost.isHidden = true
        eyes.position = CGPoint(x: 0, y: 16)
        [glow, body, eyes, frost].forEach(addChild)
        spriteGlow.colorBlendFactor = 1
        spriteGlow.isHidden = true
        sprite.isHidden = true
        addChild(spriteGlow)
        addChild(sprite)
        nameLabel.position = CGPoint(x: 0, y: 72)
        hpBack.position = CGPoint(x: 0, y: 58)
        hpFill.anchorPoint = CGPoint(x: 0, y: 0.5)
        hpFill.position = CGPoint(x: -55, y: 58)
        hpLabel.position = CGPoint(x: 0, y: 58)
        weakLabel.position = CGPoint(x: 0, y: -58)
        statusLabel.position = CGPoint(x: 0, y: -70)
        [nameLabel, hpBack, hpFill, hpLabel, weakLabel, statusLabel].forEach(addChild)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func place(at point: CGPoint, scale: CGFloat) {
        if home != point {
            home = point
            removeAction(forKey: "lunge")
            position = point
        }
        setScale(scale)
    }

    /// Swap in the monster's sprite when the art exists; otherwise show the gray box.
    private func applyArt(_ m: RaidMonsterSnapshot) {
        guard m.wireID != spriteWire else { return }
        spriteWire = m.wireID
        if let cg = MonsterArt.cgImage(wireID: m.wireID) {
            let texture = SKTexture(cgImage: cg)
            texture.filteringMode = .nearest
            let side: CGFloat = m.elite ? 150 : 124
            sprite.texture = texture
            sprite.size = CGSize(width: side, height: side)
            sprite.position = CGPoint(x: 0, y: 4)
            spriteGlow.texture = texture
            spriteGlow.size = CGSize(width: side * 1.08, height: side * 1.08)
            spriteGlow.position = sprite.position
            sprite.isHidden = false
            spriteGlow.isHidden = false
            [glow, body, eyes].forEach { $0.isHidden = true }
            nameLabel.position.y = side / 2 + 18
            hpBack.position.y = side / 2 + 4; hpFill.position.y = hpBack.position.y; hpLabel.position.y = hpBack.position.y
            weakLabel.position.y = -side / 2 - 2
            statusLabel.position.y = -side / 2 - 14
        } else {
            sprite.isHidden = true
            spriteGlow.isHidden = true
            [glow, body, eyes].forEach { $0.isHidden = false }
            nameLabel.position.y = 72
            hpBack.position.y = 58; hpFill.position.y = 58; hpLabel.position.y = 58
            weakLabel.position.y = -58
            statusLabel.position.y = -70
        }
    }

    func update(_ m: RaidMonsterSnapshot) {
        applyArt(m)
        let alive = m.alive
        nameLabel.text = m.name.uppercased() + (m.elite ? " ★" : "")
        nameLabel.fontColor = m.elite ? SKColor(Palette.warn) : .white
        body.size = m.elite ? CGSize(width: 120, height: 100) : CGSize(width: 100, height: 88)
        frost.size = body.size
        hpFill.xScale = CGFloat(m.hp) / CGFloat(max(1, m.maxHp))
        hpLabel.text = "\(m.hp)/\(m.maxHp)"
        body.alpha = alive ? 1 : 0.2
        eyes.alpha = body.alpha
        let color = SKColor(m.weakness.color)
        glow.color = color
        glow.alpha = m.glowing && alive ? 0.9 : 0.12
        weakLabel.text = alive ? (m.glowing ? "WEAK: \(m.weakness.label.uppercased()) ×3" : "…\(m.weakness.label.lowercased()) next") : "DEFEATED"
        weakLabel.fontColor = m.glowing ? color : SKColor(white: 0.6, alpha: 1)
        frost.isHidden = !(m.frozen && alive) || !sprite.isHidden
        if !sprite.isHidden {
            // Weakness glow as a colored halo around the silhouette; frozen = icy tint; dead = faded.
            spriteGlow.color = color
            spriteGlow.alpha = m.glowing && alive ? 0.85 : 0
            sprite.alpha = alive ? 1 : 0.25
            if sprite.action(forKey: "flash") == nil {
                sprite.color = m.frozen && alive ? SKColor(red: 0.6, green: 0.85, blue: 1, alpha: 1) : .white
                sprite.colorBlendFactor = m.frozen && alive ? 0.55 : 0
            }
        }
        statusLabel.text = [m.poisoned ? "POISONED" : nil, m.marked ? "MARKED" : nil].compactMap { $0 }.joined(separator: " · ")
        statusLabel.fontColor = m.marked ? SKColor(RaidElement.holy.color) : SKColor(RaidElement.poison.color)
    }

    func shake() {
        let target: SKNode = sprite.isHidden ? body : sprite
        let rest = sprite.isHidden ? CGPoint.zero : CGPoint(x: 0, y: 4)
        target.removeAction(forKey: "shake")
        target.position = rest // an interrupted shake must not leave the body off-centre
        target.run(.sequence([.moveBy(x: 4, y: 0, duration: 0.03), .moveBy(x: -8, y: 0, duration: 0.06), .moveBy(x: 4, y: 0, duration: 0.03)]), withKey: "shake")
        if !sprite.isHidden {
            // Hit flash: a quick white-out, done in code (art direction: "hit flash ... in code, not frames").
            sprite.removeAction(forKey: "flash")
            sprite.run(.sequence([.colorize(with: .white, colorBlendFactor: 0.9, duration: 0.02),
                                  .wait(forDuration: 0.06), .colorize(withColorBlendFactor: 0, duration: 0.12)]), withKey: "flash")
        }
    }

    func lunge() {
        removeAction(forKey: "lunge")
        position = home
        run(.sequence([.moveBy(x: 0, y: -24, duration: 0.08), .move(to: home, duration: 0.18)]), withKey: "lunge")
    }
}

/// One seat in the party lineup: placeholder portrait, name, class, HP and power bars, status.
private final class SlotNode: SKNode {
    static let size = CGSize(width: 114, height: 104)
    /// Frame drawn at this many scene points per image pixel, so the corners suit a small card.
    static let framePixel: CGFloat = 0.35
    private let plate = SKSpriteNode(color: SKColor(white: 0.18, alpha: 1), size: SlotNode.size)
    private let plateHolder = SKNode()
    private let portrait = SKSpriteNode(color: .gray, size: CGSize(width: 32, height: 32))
    private var portraitID = 0
    private let initial = SKLabelNode(fontNamed: PixelFont.name(.bold))
    private let nameLabel = SKLabelNode(fontNamed: PixelFont.name(.bold))
    private let cls = SKLabelNode(fontNamed: PixelFont.name(.regular))
    private let hpBack = SKSpriteNode(color: SKColor(white: 0.08, alpha: 1), size: CGSize(width: 96, height: 8))
    private let hpFill = SKSpriteNode(color: SKColor(red: 0.3, green: 0.8, blue: 0.35, alpha: 1), size: CGSize(width: 96, height: 8))
    private let hpLabel = SKLabelNode(fontNamed: PixelFont.name(.bold))
    private let powerBack = SKSpriteNode(color: SKColor(white: 0.08, alpha: 1), size: CGSize(width: 96, height: 5))
    private let powerFill = SKSpriteNode(color: .orange, size: CGSize(width: 96, height: 5))
    private let status = SKLabelNode(fontNamed: PixelFont.name(.bold))
    private let index: Int

    init(index: Int) {
        self.index = index
        super.init()
        if let cg = UIArt.cgImage("hero_card_frame"), let s = UIArt.nineSlice("hero_card_frame") {
            // 9-slice (SKSpriteNode.centerRect): corners keep their pixels, the middle stretches.
            let texture = SKTexture(cgImage: cg)
            texture.filteringMode = .linear
            let w = CGFloat(cg.width), h = CGFloat(cg.height)
            plate.texture = texture
            plate.size = CGSize(width: w, height: h)
            plate.centerRect = CGRect(x: s.left / w, y: s.bottom / h, width: (w - s.left - s.right) / w, height: (h - s.top - s.bottom) / h)
            plate.xScale = Self.size.width / Self.framePixel / w
            plate.yScale = Self.size.height / Self.framePixel / h
            plate.color = .white
            plateHolder.setScale(Self.framePixel)
            plateHolder.addChild(plate)
            addChild(plateHolder)
        } else {
            addChild(plate)
        }
        portrait.position = CGPoint(x: -28, y: 22)
        addChild(portrait)
        initial.fontSize = 13
        initial.verticalAlignmentMode = .center
        initial.position = portrait.position
        addChild(initial)
        for (label, y, size) in [(nameLabel, CGFloat(30), CGFloat(8)), (cls, CGFloat(17), CGFloat(8))] {
            label.fontSize = size
            label.horizontalAlignmentMode = .left
            label.verticalAlignmentMode = .center
            label.position = CGPoint(x: -9, y: y)
            addChild(label)
        }
        hpBack.size = CGSize(width: 80, height: 8)
        hpFill.size = CGSize(width: 80, height: 8)
        powerBack.size = CGSize(width: 80, height: 5)
        powerFill.size = CGSize(width: 80, height: 5)
        hpBack.position = CGPoint(x: 0, y: -1)
        hpFill.anchorPoint = CGPoint(x: 0, y: 0.5)
        hpFill.position = CGPoint(x: -40, y: -1)
        hpLabel.fontSize = 7
        hpLabel.verticalAlignmentMode = .center
        hpLabel.position = CGPoint(x: 0, y: -1)
        powerBack.position = CGPoint(x: 0, y: -12)
        powerFill.anchorPoint = CGPoint(x: 0, y: 0.5)
        powerFill.position = CGPoint(x: -40, y: -12)
        status.fontSize = 8
        status.verticalAlignmentMode = .center
        status.position = CGPoint(x: 0, y: -25)
        [hpBack, hpFill, hpLabel, powerBack, powerFill, status].forEach(addChild)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func flash(_ color: SKColor) {
        plate.removeAction(forKey: "flash")
        plate.run(.sequence([.colorize(with: color, colorBlendFactor: 1, duration: 0.05),
                             .colorize(withColorBlendFactor: 0, duration: 0.35)]), withKey: "flash")
    }

    func update(player: TablePlayer?, seat: RaidPlayerSnapshot?, guardName: String?, powerFraction: Double?, powerColor: Color) {
        let color = SKColor(Palette.slots[index % Palette.slots.count])
        let filled = player != nil
        [portrait, initial, hpBack, hpFill, hpLabel, powerBack, powerFill, status].forEach { $0.isHidden = !filled }
        guard let player else {
            plateHolder.alpha = 0.45
            if plate.texture == nil { plate.color = SKColor(white: 0.12, alpha: 1) }
            nameLabel.text = "open seat"; nameLabel.fontColor = SKColor(white: 0.6, alpha: 1)
            cls.text = ""
            return
        }
        let down = seat?.down ?? false
        alpha = player.connected ? (down ? 0.55 : 1) : 0.35
        plateHolder.alpha = 1
        if plate.texture == nil { plate.color = SKColor(white: 0.18, alpha: 1) }
        if portraitID != player.portraitID {
            portraitID = player.portraitID
            if let cg = Portraits.cgImage(player.portraitID) {
                let texture = SKTexture(cgImage: cg)
                texture.filteringMode = .linear // drawn at ~1/10 of the 320 px source: smooth, not nearest
                portrait.texture = texture
                portrait.color = .white
                initial.text = ""
            } else {
                portrait.texture = nil
                portrait.color = SKColor(Portraits.color(player.portraitID))
                initial.text = String(Portraits.name(player.portraitID).prefix(1))
            }
        }
        nameLabel.text = String(player.deviceName.prefix(10))
        nameLabel.fontColor = color
        cls.text = player.classID.capitalized
        cls.fontColor = .white
        let hp = seat?.hp ?? 0, maxHp = max(1, seat?.maxHp ?? 1)
        hpFill.xScale = CGFloat(max(0, hp)) / CGFloat(maxHp)
        hpFill.color = Double(hp) / Double(maxHp) < 0.3 ? SKColor(Palette.warn) : SKColor(red: 0.3, green: 0.8, blue: 0.35, alpha: 1)
        hpLabel.text = "\(hp)/\(maxHp)"
        powerFill.color = SKColor(powerColor)
        powerFill.xScale = CGFloat(min(1, max(0, powerFraction ?? 0)))
        var tags: [String] = []
        if let seat {
            if seat.down { tags.append("DOWN \(Int((Double(seat.downMs) / 1000).rounded(.up)))s") }
            if seat.blocking { tags.append("SHIELD") }
            if seat.dodging { tags.append("DODGE") }
            if seat.taunting { tags.append("TAUNT") }
            if let g = guardName { tags.append("GUARD \(g)") }
        }
        status.text = tags.joined(separator: " ")
        status.fontColor = down ? SKColor(Palette.warn) : SKColor(RaidElement.holy.color)
    }
}
