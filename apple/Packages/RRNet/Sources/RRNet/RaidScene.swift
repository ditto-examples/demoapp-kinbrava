import RRFormat
import SpriteKit
import SwiftUI

/// Coordinates in the approved SpriteKit office painting, measured from the lower left.
enum OfficeScene {
    static let size = CGSize(width: 480, height: 360)
    static let actorCenter = CGPoint(x: 240, y: 190)
    static let spriteOffsetY: CGFloat = 4

    static func scale(in field: CGSize) -> CGFloat {
        // Crop the painting with the actor. Limit extreme viewports so his full pose remains visible.
        min(max(field.width / size.width, field.height / size.height), field.height / 300, field.width / 150)
    }
}

/// Host battle scene, designed at 480×360 and scaled to fit. Gray boxes for now; pixel art
/// replaces them later (docs/05-art-direction.md). Untextured sprites and bitmap-style labels keep
/// it crisp at any scale; real textures will use `.nearest` filtering.
final class RaidScene: SKScene {
    weak var table: TableHost?

    private let statusLabel = RaidScene.label(size: 14)
    private let roomLabel = RaidScene.label(size: 11)
    private let scoreLabel = RaidScene.label(size: 11)
    /// The room clock (top centre); ENRAGED once it has run out.
    private let clockLabel = RaidScene.label(size: 14)
    /// A red wash over the room while the monsters are enraged.
    private let rageTint = SKSpriteNode(color: SKColor(Palette.blood), size: CGSize(width: 480, height: 360))
    /// VICTORY, big, once the boss has fallen.
    private let victoryLabel = RaidScene.label(size: 40)
    private let victoryScore = RaidScene.label(size: 14)
    /// The lobby when the next run is Ditto Office (the secret entry): the level's name and the lobby line.
    private let officeLabel = RaidScene.label(size: 24)
    private let officeLine = RaidScene.label(size: 12)
    /// A dark plate behind the two lines, so they read over the Office Cubes' busy wall. It sits under the wall's
    /// Ditto logo (about y 212–254) and above the status line (y 140), so the logo stays in view.
    private let officePlate = SKShapeNode(rectOf: CGSize(width: 320, height: 50), cornerRadius: 8)
    /// The room's one telegraph (name, countdown ring, target), over the monster winding it up.
    private let telegraphNode = TelegraphNode()
    private var monsterNodes: [MonsterNode] = []
    /// Where each monster stands this frame (boss in the middle), for the scene's text.
    private var monsterPoints: [CGPoint] = []
    private var slots: [SlotNode] = []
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
        let l = PixelLabel(fontNamed: PixelFont.name(.bold))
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
        applyBackdrop(wing: "jungle_trail") // the lobby shows the start wing (Normal, the default, starts on the Overgrown Trail)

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
        clockLabel.position = CGPoint(x: 240, y: 345)
        [statusLabel, roomLabel, scoreLabel, clockLabel].forEach(addChild)
        officeLabel.position = CGPoint(x: 240, y: 186)
        officeLabel.fontColor = SKColor(Palette.gold)
        officeLabel.text = DittoOfficeText.title
        officeLine.position = CGPoint(x: 240, y: 164)
        officeLine.fontColor = SKColor(Palette.text)
        officeLine.text = DittoOfficeText.lobbyLine
        officePlate.position = CGPoint(x: 240, y: 177)
        officePlate.fillColor = SKColor(white: 0, alpha: 0.6)
        officePlate.strokeColor = SKColor(Palette.gold).withAlphaComponent(0.7)
        officePlate.lineWidth = 1.5
        officePlate.zPosition = 4
        officePlate.isHidden = true
        addChild(officePlate)
        for l in [officeLabel, officeLine] { l.zPosition = 5; l.isHidden = true; addChild(l) }
        rageTint.position = CGPoint(x: 240, y: 180)
        rageTint.alpha = 0.14
        rageTint.zPosition = -18
        rageTint.isHidden = true
        addChild(rageTint)
        victoryLabel.text = "VICTORY!"
        victoryLabel.fontColor = SKColor(Palette.gold)
        victoryLabel.position = CGPoint(x: 240, y: 215)
        victoryScore.fontColor = SKColor(Palette.text)
        victoryScore.position = CGPoint(x: 240, y: 182)
        for l in [victoryLabel, victoryScore] { l.zPosition = 28; l.isHidden = true; addChild(l) }
        telegraphNode.zPosition = 25
        telegraphNode.isHidden = true
        addChild(telegraphNode)

        for i in 0..<4 {
            let slot = SlotNode(index: i)
            slot.position = CGPoint(x: 60 + CGFloat(i) * 120, y: 54)
            addChild(slot)
            slots.append(slot)
        }
    }

    /// Monster positions for 1–3 monsters. A boss stands in the middle of three; boss rooms draw everyone at
    /// 0.78 (the boss is 1.4× an elite, so it still fits under the top line).
    private func monsterLayout(_ monsters: [RaidMonsterSnapshot]) -> (points: [CGPoint], scale: CGFloat) {
        let count = monsters.count
        guard count > 0 else { return ([], 1) }
        let xs: [[CGFloat]] = [[240], [150, 330], [90, 240, 390]]
        let row = xs[max(0, min(2, count - 1))]
        let bossRoom = monsters.contains(where: \.boss)
        let y: CGFloat = bossRoom ? 218 : 230
        var order = Array(0..<count) // order[i] = which x a monster takes
        if count == 3, let b = monsters.firstIndex(where: \.boss), b != 1 { order.swapAt(b, 1) }
        // An animated boss alone (Adam Fish) is drawn at its own size (220), standing lower: his feet go behind the lineup.
        if count == 1, MonsterAnimations.hasAnimation(wireID: monsters[0].wireID) { return ([CGPoint(x: OfficeScene.actorCenter.x, y: OfficeScene.actorCenter.y - OfficeScene.spriteOffsetY)], 1) }
        let points = (0..<count).map { CGPoint(x: row[min(order[$0], row.count - 1)], y: y) }
        return (points, bossRoom || count >= 3 ? 0.78 : 1)
    }

    /// Where monster `index` stands now.
    private func monsterPosition(_ index: Int) -> CGPoint {
        index >= 0 && index < monsterPoints.count ? monsterPoints[index] : CGPoint(x: 240, y: 230)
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
        // Each room is drawn in its own wing (the lobby: the run's first room's wing).
        if let wing = snapshot?.wing { applyBackdrop(wing: wing) }

        let layout = monsterLayout(monsters)
        monsterPoints = layout.points
        for (i, node) in monsterNodes.enumerated() {
            if i < monsters.count {
                node.isHidden = false
                node.place(at: layout.points[i], scale: layout.scale)
                node.update(monsters[i], artWire: table.catalog.monsterArt[monsters[i].wireID] ?? monsters[i].wireID)
                node.animate(monsters[i], catalog: table.catalog, snapshotAtMs: table.snapshotAtMs, nowMs: table.nowMs)
            } else {
                node.isHidden = true
            }
        }
        renderTelegraph(monsters, table: table)

        let inRaid = table.rules.started && table.results == nil
        if let s = snapshot {
            let of = s.roomCount > 0 ? "/\(s.roomCount)" : ""
            roomLabel.text = s.kind == .boss ? "BOSS · ROOM \(s.roomIndex + 1)\(of)"
                : "ROOM \(s.roomIndex + 1)\(of)\(s.kind == .normal ? "" : " · \(s.kind.rawValue.uppercased())")"
            roomLabel.fontColor = s.kind == .elite ? SKColor(Palette.warn) : (s.kind == .treasure || s.kind == .boss ? SKColor(Palette.gold) : .white)
            scoreLabel.text = "SCORE \(NumberText.grouped(s.score))\(s.combos > 0 ? "  COMBOS \(s.combos)" : "")"
            scoreLabel.fontColor = SKColor(Palette.gold)
            renderClock(s, inRaid: inRaid && !monsters.isEmpty)
        } else {
            roomLabel.text = ""
            scoreLabel.text = ""
            renderClock(nil, inRaid: false)
        }

        for n in [officeLabel, officeLine, officePlate] as [SKNode] { n.isHidden = !table.dittoOfficeNext }

        let victory = table.results?.victory ?? false
        // The results table (HostResultsOverlay) covers the middle while it is up; it carries VICTORY itself.
        victoryLabel.isHidden = !victory || table.roomResults != nil
        victoryScore.isHidden = !victory || table.roomResults != nil
        if let results = table.results, victory {
            victoryScore.text = "BOSS DEFEATED · SCORE \(NumberText.grouped(results.score))"
            statusLabel.text = ""
        } else if let results = table.results {
            statusLabel.text = results.title
            statusLabel.fontColor = SKColor(results.defeat ? Palette.warn : Palette.gold)
        } else if snapshot == nil || monsters.isEmpty {
            // Seats paused (tournament mode, or the launch resolving the last registration): the host's line, not a code
            // that would be refused (fix6 R2).
            statusLabel.text = table.players.isEmpty ? (table.pauseLine ?? "JOIN WITH CODE \(table.joinCode)") : "READY · PRESS START"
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
        // The centre line (y 140: DEFEAT, ROOM CLEARED!, PARTY DOWN…) is where a boss's weakness and status lines fall
        // (a boss stands lower and bigger), so the monsters' lines step aside while it shows (hardware run 2: DEFEAT
        // was drawn over the boss's "…poison next").
        let centreLineShown = !(statusLabel.text ?? "").isEmpty
        for node in monsterNodes { node.setCaptionsHidden(centreLineShown) }

        // Party lineup. The hero a charge is winding up on is marked TARGET.
        let seats = snapshot?.players ?? []
        let chargeTarget = table.results == nil ? monsters.first(where: { $0.alive && $0.telegraph != nil })?.telegraph?.targetID : nil
        for i in 0..<4 {
            let player = table.players[i]
            let seat = player.flatMap { p in seats.first { $0.id == p.playerID } }
            let guardName = seat?.guardedBy.flatMap { id in table.players.values.first { $0.playerID == id } }.map { String($0.deviceName.prefix(10)).uppercased() }
            slots[i].update(player: player, seat: seat, guardName: guardName,
                            targeted: chargeTarget != nil && seat?.id == chargeTarget,
                            powerFraction: seat.map { Double($0.powerMilli) / Double(table.catalog.powerMax * 1000) },
                            powerColor: player.flatMap { table.catalog.heroClass($0.classID)?.powerColor } ?? .orange)
        }

        // No loot in the room: a Treasure room's potions come with its results (HostResultsOverlay's TREASURE row).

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

    /// The room clock at the top: m:ss, orange in the last 10 s; ENRAGED (pulsing, red wash) once it ran out.
    private func renderClock(_ s: RaidSnapshot?, inRaid: Bool) {
        guard let s, inRaid, !s.cleared else {
            clockLabel.text = ""
            clockLabel.removeAction(forKey: "pulse")
            clockLabel.setScale(1)
            rageTint.isHidden = true
            return
        }
        if s.enraged {
            clockLabel.text = "ENRAGED!"
            clockLabel.fontColor = SKColor(Palette.blood)
            rageTint.isHidden = false
            if clockLabel.action(forKey: "pulse") == nil {
                clockLabel.run(.repeatForever(.sequence([.scale(to: 1.15, duration: 0.35), .scale(to: 1, duration: 0.35)])), withKey: "pulse")
            }
        } else {
            let elapsed = Int(max(0, table.map { $0.nowMs - $0.snapshotAtMs } ?? 0))
            let left = max(0, s.roomMsLeft - elapsed)
            let seconds = (left + 999) / 1000
            clockLabel.text = String(format: "%d:%02d", seconds / 60, seconds % 60)
            clockLabel.fontColor = seconds <= 10 ? SKColor(Palette.warn) : SKColor(Palette.text)
            clockLabel.removeAction(forKey: "pulse")
            clockLabel.setScale(1)
            rageTint.isHidden = true
        }
    }

    /// The telegraph over the monster winding it up: ability name, countdown ring and the target (portrait and
    /// name, or ALL for a slam). The countdown runs on from the last snapshot between snapshots, paused while frozen.
    @MainActor
    private func renderTelegraph(_ monsters: [RaidMonsterSnapshot], table: TableHost) {
        guard table.results == nil, let m = monsters.first(where: { $0.alive && $0.telegraph != nil }), let t = m.telegraph,
              m.index < monsterPoints.count else {
            telegraphNode.isHidden = true
            return
        }
        let ability = table.catalog.abilities[t.abilityWireID]
        let since = m.frozen ? 0 : max(0, table.nowMs - table.snapshotAtMs)
        let left = max(0, t.msLeft(table.snapshotAtMs) - since)
        let fraction = t.windupMs > 0 ? CGFloat(left) / CGFloat(t.windupMs) : 0
        var targetName = "ALL"
        var portrait: Int?
        var color = SKColor(Palette.warn)
        if let id = t.targetID, let player = table.players.values.first(where: { $0.playerID == id }) {
            targetName = String(player.deviceName.prefix(10)).uppercased()
            portrait = player.portraitID
            color = SKColor(Palette.slots[player.slot % Palette.slots.count])
        }
        telegraphNode.isHidden = false
        let p = monsterPoints[m.index]
        // Beside an animated monster, so its move stays in view; over a static one.
        let beside = m.index < monsterNodes.count && monsterNodes[m.index].isAnimated
        telegraphNode.position = beside ? CGPoint(x: min(p.x + 140, 410), y: p.y + 40) : CGPoint(x: min(max(p.x, 70), 410), y: p.y + 6)
        telegraphNode.update(name: (ability?.name ?? "Ability").uppercased(), signature: ability?.signature ?? false,
                             fraction: fraction, msLeft: left, frozen: m.frozen,
                             target: targetName, portraitID: portrait, targetColor: color)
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
                let at = monsterPosition(max(0, outcome.monsterIndex))
                floatText("\(NumberText.grouped(outcome.damage))\(outcome.weakness ? "!" : "")", at: at, size: outcome.combo ? 22 : (outcome.weakness ? 18 : 14),
                          color: outcome.weakness || outcome.combo ? SKColor(Palette.gold) : .white,
                          tag: "\(who(slot)) \(cardName)", tagColor: SKColor(Palette.slots[slot % Palette.slots.count]))
            }
            for (n, combo) in outcome.combos.enumerated() { banner(combo.title, color: SKColor(combo.color), delay: Double(n) * 0.5) }
        case let .attack(monsterIndex, slot, damage, blocked, dodged, guardSlot, knockedDown):
            // An ability's hits follow its big lunge; don't cut it short.
            // An animated monster's own clip shows the move (no generic lunge).
            if monsterIndex < monsterNodes.count, !monsterNodes[monsterIndex].lunging, !monsterNodes[monsterIndex].isAnimated {
                monsterNodes[monsterIndex].lunge()
            }
            let hurtSlot = guardSlot ?? slot
            let text = dodged ? "DODGE" : (blocked ? "BLOCK" : "-\(NumberText.grouped(damage))")
            let color: SKColor = dodged || blocked ? SKColor(RaidElement.holy.color) : SKColor(Palette.warn)
            floatText(text, at: CGPoint(x: slots[hurtSlot].position.x, y: 95), size: 14, color: color,
                      tag: guardSlot != nil ? "GUARDED \(who(slot))" : nil, tagColor: .white)
            if !blocked && !dodged { slots[hurtSlot].flash(SKColor(Palette.warn)) }
            if knockedDown { banner("\(who(hurtSlot)) DOWN!", color: SKColor(Palette.warn), delay: 0) }
        case let .poison(monsterIndex, damage):
            floatText("\(NumberText.grouped(damage))", at: monsterPosition(monsterIndex), size: 11,
                      color: SKColor(RaidElement.poison.color), tag: nil, tagColor: .white)
        case let .splash(damage):
            floatText("STEAM \(NumberText.grouped(damage))", at: CGPoint(x: 240, y: 290), size: 14, color: .white, tag: nil, tagColor: .white)
        case let .healed(slot, amount, quality):
            let q = switch quality {
            case .perfect: " PERFECT"
            case .missed: " (missed)"
            default: ""
            }
            floatText("+\(NumberText.grouped(amount))\(q)", at: CGPoint(x: slots[slot].position.x, y: 95), size: 13,
                      color: SKColor(Palette.ok), tag: nil, tagColor: .white)
            slots[slot].flash(SKColor(Palette.ok))
        case let .up(slot):
            floatText("BACK UP", at: CGPoint(x: slots[slot].position.x, y: 95), size: 11, color: SKColor(Palette.ok), tag: nil, tagColor: .white)
        case let .loot(slot, name):
            floatText("\(who(slot)) \(name.uppercased())", at: CGPoint(x: 240, y: 125), size: 12, color: SKColor(Palette.gold), tag: "+50", tagColor: .white)
        case let .cleared(clean, points):
            if clean { banner("NO KNOCKDOWNS +\(points)", color: SKColor(Palette.ok), delay: 0.6) }
        case let .ability(monsterIndex, name, signature):
            if monsterIndex < monsterNodes.count, !monsterNodes[monsterIndex].isAnimated { monsterNodes[monsterIndex].lunge(big: true) }
            banner(name.uppercased() + "!", color: SKColor(signature ? Palette.gold : Palette.warn), delay: 0)
        case let .interrupted(monsterIndex, slot, name):
            if monsterIndex < monsterNodes.count { monsterNodes[monsterIndex].shake() }
            banner("INTERRUPTED!", color: SKColor(RaidElement.ice.color), delay: 0)
            floatText(name.uppercased(), at: monsterPosition(monsterIndex), size: 12, color: SKColor(RaidElement.ice.color),
                      tag: slot.map { "by \(who($0))" }, tagColor: slot.map { SKColor(Palette.slots[$0 % Palette.slots.count]) } ?? .white)
        case .enraged:
            banner("ENRAGED!", color: SKColor(Palette.blood), delay: 0)
        case .victory:
            banner("THE BOSS FALLS!", color: SKColor(Palette.gold), delay: 0)
        case let .recovered(monsterIndex, name, amount):
            banner(name.uppercased() + "!", color: SKColor(Palette.ok), delay: 0)
            floatText("+\(NumberText.grouped(amount))", at: monsterPosition(monsterIndex), size: 20, color: SKColor(Palette.ok),
                      tag: "HEALED", tagColor: SKColor(Palette.ok))
        case .phaseTwo:
            banner("PHASE TWO!", color: SKColor(Palette.blood), delay: 1.2)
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
    /// The PixelLab sprite (its weakness glow is `outline`, below).
    private let sprite = SKSpriteNode()
    /// Every monster's weakness halo: eight silhouette copies of the current frame, a few units out in each
    /// direction, behind the sprite (its children at z -1), so the halo is an even outline that hugs the silhouette and
    /// never changes the monster's size. They share the frame's texture; a new frame only reassigns it.
    private var outline: [SKSpriteNode] = []
    /// Draws a copy as a solid silhouette in its node color: only the frame's alpha is used. `colorBlendFactor` alone
    /// keeps dark pixels dark (Adam's black shirt and brown hair stayed dark), so the halo read as a shadow Adam.
    /// One shader shared by every copy; the color comes from each node's `color`/`alpha` (`v_color_mix`).
    private static let silhouetteShader = SKShader(source: """
        void main() {
            // v_color_mix is premultiplied (node color × alpha), so scaling it by the frame's alpha is the whole thing.
            gl_FragColor = v_color_mix * texture2D(u_texture, v_tex_coord).a;
        }
        """)
    private static let outlineOffsets: [CGPoint] = {
        let d: CGFloat = 2.5, e = d * 0.7
        return [CGPoint(x: d, y: 0), CGPoint(x: -d, y: 0), CGPoint(x: 0, y: d), CGPoint(x: 0, y: -d),
                CGPoint(x: e, y: e), CGPoint(x: -e, y: e), CGPoint(x: e, y: -e), CGPoint(x: -e, y: -e)]
    }()
    private var spriteWire: UInt32 = 0
    private var spriteBoss = false
    private var home = CGPoint.zero
    /// Where the sprite rests (its frame's place on the canvas, for an animated monster).
    private var spriteRest = CGPoint(x: 0, y: 4)
    // An animated monster (Adam Fish): its side in scene units (0 = static art), textures (sub-rectangles of each clip's
    // sheet, made once, nearest filtering) and the player that picks the frame from the snapshot.
    private var animSide: CGFloat = 0
    private var animator: MonsterAnimator?
    private var idleTextures: [SKTexture] = []
    private var clipTextures: [[SKTexture]] = []
    private var lastPose = MonsterAnimator.Pose(clip: -2, cell: -1)
    private let beatCache = BeatCache()
    var isAnimated: Bool { animSide > 0 }
    /// The boss's gold crown + BOSS tag, on every boss (own art, like Count Vharos and the Iron Tyrant, or an
    /// elite's placeholder art drawn 1.4×). Sprites are never tinted for being a boss.
    private let crown = CrownTag()

    override init() {
        super.init()
        frost.isHidden = true
        eyes.position = CGPoint(x: 0, y: 16)
        [glow, body, eyes, frost].forEach(addChild)
        sprite.isHidden = true
        addChild(sprite)
        outline = Self.outlineOffsets.map { offset in
            let copy = SKSpriteNode()
            copy.colorBlendFactor = 1
            copy.shader = Self.silhouetteShader
            copy.position = offset
            copy.zPosition = -1
            sprite.addChild(copy)
            return copy
        }
        setOutline(nil, size: .zero, alpha: 0)
        nameLabel.position = CGPoint(x: 0, y: 72)
        hpBack.position = CGPoint(x: 0, y: 58)
        hpFill.anchorPoint = CGPoint(x: 0, y: 0.5)
        hpFill.position = CGPoint(x: -55, y: 58)
        hpLabel.position = CGPoint(x: 0, y: 58)
        weakLabel.position = CGPoint(x: 0, y: -58)
        statusLabel.position = CGPoint(x: 0, y: -70)
        [nameLabel, hpBack, hpFill, hpLabel, weakLabel, statusLabel].forEach(addChild)
        crown.isHidden = true
        addChild(crown)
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

    /// Swap in the monster's sprite when the art exists (`artWire`: its own, or a placeholder's); otherwise the gray box.
    /// A boss is drawn 1.4× an elite.
    private func applyArt(_ m: RaidMonsterSnapshot, artWire: UInt32) {
        guard artWire != spriteWire || m.boss != spriteBoss else { return }
        spriteWire = artWire
        spriteBoss = m.boss
        animator = nil
        idleTextures = []
        clipTextures = []
        lastPose = MonsterAnimator.Pose(clip: -2, cell: -1)
        let animation = MonsterAnimations.description(wireID: artWire)
        animSide = animation.map { CGFloat($0.displayUnits) } ?? 0
        if let cg = MonsterArt.cgImage(wireID: artWire) {
            let texture = SKTexture(cgImage: cg)
            texture.filteringMode = .nearest
            // An animated monster's static sprite (its idle frame) shows until the sheets are decoded.
            let side: CGFloat = animSide > 0 ? animSide : (m.boss ? 150 * 1.4 : (m.elite ? 150 : 124))
            sprite.texture = texture
            sprite.size = CGSize(width: side, height: side)
            sprite.position = CGPoint(x: 0, y: OfficeScene.spriteOffsetY)
            spriteRest = sprite.position
            sprite.isHidden = false
            // Every monster's weakness glow is the outline copies (a solid silhouette a few units out), never a scaled
            // copy: a 1.08× copy, tinted with colorBlendFactor, kept dark pixels dark and read as a ghost behind it.
            setOutline(texture, size: sprite.size, alpha: 0)
            [glow, body, eyes].forEach { $0.isHidden = true }
            nameLabel.position.y = side / 2 + 18
            hpBack.position.y = side / 2 + 4; hpFill.position.y = hpBack.position.y; hpLabel.position.y = hpBack.position.y
            weakLabel.position.y = -side / 2 - 2
            statusLabel.position.y = -side / 2 - 14
            crown.position.y = side / 2 + 36
            for l in [weakLabel, statusLabel] { l.horizontalAlignmentMode = .center; l.position.x = 0 }
            crown.position.x = 0
            if animSide > 0 {
                // Tall art: name and HP clear his hair, the crown sits beside the name (under the room clock), and the
                // weakness and status read beside him (his feet stand behind the lineup).
                nameLabel.position.y = side / 2 + 22
                hpBack.position.y = side / 2 + 8; hpFill.position.y = hpBack.position.y; hpLabel.position.y = hpBack.position.y
                weakLabel.position = CGPoint(x: -62, y: 0)
                statusLabel.position = CGPoint(x: -62, y: -12)
                for l in [weakLabel, statusLabel] { l.horizontalAlignmentMode = .right }
                crown.position.y = nameLabel.position.y - 4
            }
        } else {
            sprite.isHidden = true
            [glow, body, eyes].forEach { $0.isHidden = false }
            nameLabel.position.y = 72
            hpBack.position.y = 58; hpFill.position.y = 58; hpLabel.position.y = 58
            weakLabel.position.y = -58
            statusLabel.position.y = -70
            crown.position.y = 90
        }
    }

    func update(_ m: RaidMonsterSnapshot, artWire: UInt32) {
        applyArt(m, artWire: artWire)
        let alive = m.alive
        nameLabel.text = m.name.uppercased() + (m.elite ? " ★" : "")
        nameLabel.fontColor = m.boss ? SKColor(Palette.gold) : (m.elite ? SKColor(Palette.warn) : .white)
        crown.isHidden = !m.boss
        crown.alpha = alive ? 1 : 0.4
        if isAnimated { crown.position.x = -nameLabel.frame.width / 2 - 30 }
        body.size = m.boss ? CGSize(width: 168, height: 140) : (m.elite ? CGSize(width: 120, height: 100) : CGSize(width: 100, height: 88))
        frost.size = body.size
        hpFill.xScale = CGFloat(m.hp) / CGFloat(max(1, m.maxHp))
        hpLabel.text = "\(NumberText.grouped(m.hp))/\(NumberText.grouped(m.maxHp))"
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
            let a: CGFloat = m.glowing && alive ? 0.85 : 0
            for copy in outline where copy.alpha != a || copy.color != color { copy.color = color; copy.alpha = a }
            sprite.alpha = alive ? 1 : 0.25
            if sprite.action(forKey: "flash") == nil {
                sprite.color = m.frozen && alive ? SKColor(red: 0.6, green: 0.85, blue: 1, alpha: 1) : .white
                sprite.colorBlendFactor = m.frozen && alive ? 0.55 : 0
            }
        }
        statusLabel.text = [m.setups.isEmpty ? nil : m.setups, m.poisoned ? "POISONED" : nil, m.marked ? "MARKED" : nil].compactMap { $0 }.joined(separator: " · ")
        statusLabel.fontColor = m.marked ? SKColor(RaidElement.holy.color) : SKColor(RaidElement.poison.color)
    }

    /// Hides the weakness and status lines under the monster (the scene's centre line is showing).
    func setCaptionsHidden(_ hidden: Bool) {
        for l in [weakLabel, statusLabel] where l.isHidden != hidden { l.isHidden = hidden }
    }

    func shake() {
        let target: SKNode = sprite.isHidden ? body : sprite
        let rest = sprite.isHidden ? CGPoint.zero : spriteRest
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

    /// An animated monster: the frame for this moment, from the snapshot's telegraph (the host's rules), on the host clock.
    /// Only a changed frame touches the sprite.
    func animate(_ m: RaidMonsterSnapshot, catalog: RaidCatalog, snapshotAtMs: Int64, nowMs: Int64) {
        guard isAnimated, !sprite.isHidden else { return }
        if animator == nil {
            guard let loaded = MonsterAnimations.loaded(wireID: spriteWire) else { return }
            idleTextures = textures(loaded.idleSheet, cells: loaded.idleFrames.count) { loaded.animation.idle.cell($0) }
            clipTextures = loaded.animation.clips.enumerated().map { i, clip in
                textures(loaded.clipSheets[i], cells: clip.frameCount) { clip.cell($0) }
            }
            animator = MonsterAnimator(loaded.animation)
        }
        guard let animator else { return }
        let t = m.alive ? m.telegraph : nil
        let ability = t?.abilityWireID ?? 0
        let windup = t?.windupMs ?? 0
        animator.observe(ability: ability, msLeft: t?.msLeft(snapshotAtMs) ?? 0, windupMs: windup, frozen: m.frozen,
                         beatStartsMs: beatCache.beats(catalog, ability: ability, windupMs: windup), atMs: snapshotAtMs)
        let pose = animator.pose(at: nowMs)
        guard pose != lastPose else { return }
        lastPose = pose
        let a = animator.animation
        let (texture, crop): (SKTexture, MonsterAnimation.Rect) = pose.clip >= 0
            ? (clipTextures[pose.clip][min(pose.cell, clipTextures[pose.clip].count - 1)], a.clips[pose.clip].crop)
            : (idleTextures[min(pose.cell, idleTextures.count - 1)], a.idle.crop)
        let k = animSide / CGFloat(a.canvas)
        let size = CGSize(width: CGFloat(crop.w) * k, height: CGFloat(crop.h) * k)
        // The crop's place on the canvas (top-left origin), around the canvas centre at (0, 4).
        let rest = CGPoint(x: (CGFloat(crop.x) + CGFloat(crop.w) / 2 - CGFloat(a.canvas) / 2) * k,
                           y: OfficeScene.spriteOffsetY + (CGFloat(a.canvas) / 2 - CGFloat(crop.y) - CGFloat(crop.h) / 2) * k)
        if sprite.action(forKey: "shake") == nil { sprite.position = rest }
        spriteRest = rest
        sprite.texture = texture
        sprite.size = size
        for copy in outline { copy.texture = texture; copy.size = size }
    }

    /// The animated outline's frame (nil hides it).
    private func setOutline(_ texture: SKTexture?, size: CGSize, alpha: CGFloat) {
        for copy in outline {
            copy.texture = texture
            copy.size = size
            copy.alpha = alpha
            copy.isHidden = texture == nil
        }
    }

    /// Sub-textures of one sheet (SpriteKit's unit rectangles start at the bottom left), nearest filtering.
    private func textures(_ sheet: CGImage, cells: Int, rect: (Int) -> MonsterAnimation.Rect) -> [SKTexture] {
        let whole = SKTexture(cgImage: sheet)
        whole.filteringMode = .nearest
        let w = CGFloat(sheet.width), h = CGFloat(sheet.height)
        return (0..<cells).map { i in
            let r = rect(i)
            let t = SKTexture(rect: CGRect(x: CGFloat(r.x) / w, y: 1 - CGFloat(r.y + r.h) / h, width: CGFloat(r.w) / w, height: CGFloat(r.h) / h),
                              in: whole)
            t.filteringMode = .nearest
            return t
        }
    }

    var lunging: Bool { action(forKey: "lunge") != nil }

    /// `big`: a telegraphed ability landing (a longer wind-back and lunge).
    func lunge(big: Bool = false) {
        removeAction(forKey: "lunge")
        position = home
        let steps: [SKAction] = big
            ? [.moveBy(x: 0, y: 10, duration: 0.08), .moveBy(x: 0, y: -46, duration: 0.08), .move(to: home, duration: 0.25)]
            : [.moveBy(x: 0, y: -24, duration: 0.08), .move(to: home, duration: 0.18)]
        run(.sequence(steps), withKey: "lunge")
    }
}

/// A boss's tag: a pixel crown and BOSS, in gold.
private final class CrownTag: SKNode {
    override init() {
        super.init()
        // A 5-point crown on a band, drawn in whole points so it stays crisp.
        let path = CGMutablePath()
        path.addLines(between: [CGPoint(x: -14, y: 0), CGPoint(x: -14, y: 12), CGPoint(x: -8, y: 6), CGPoint(x: -3, y: 14),
                                CGPoint(x: 0, y: 8), CGPoint(x: 3, y: 14), CGPoint(x: 8, y: 6), CGPoint(x: 14, y: 12),
                                CGPoint(x: 14, y: 0)])
        path.closeSubpath()
        let shape = SKShapeNode(path: path)
        shape.fillColor = SKColor(Palette.gold)
        shape.strokeColor = SKColor(Palette.background)
        shape.lineWidth = 1.5
        shape.isAntialiased = false
        shape.position = CGPoint(x: -26, y: -6)
        addChild(shape)
        let label = RaidScene.label(size: 11)
        label.text = "BOSS"
        label.fontColor = SKColor(Palette.gold)
        label.horizontalAlignmentMode = .left
        label.position = CGPoint(x: -8, y: 0)
        addChild(label)
    }

    required init?(coder: NSCoder) { fatalError("not used") }
}

/// A telegraph over its monster: the ability name, a countdown ring with the seconds left, and the target
/// (portrait + name, or ALL). Signatures are gold, others orange; a frozen monster's ring turns icy (paused).
private final class TelegraphNode: SKNode {
    private static let radius: CGFloat = 20
    private let backing = SKShapeNode(circleOfRadius: TelegraphNode.radius + 6)
    private let track = SKShapeNode(circleOfRadius: TelegraphNode.radius)
    private let ring = SKShapeNode()
    private let seconds = RaidScene.label(size: 13)
    private let nameBack = SKSpriteNode(color: SKColor(white: 0, alpha: 0.7), size: CGSize(width: 100, height: 16))
    private let nameLabel = RaidScene.label(size: 12)
    private let targetBack = SKSpriteNode(color: SKColor(white: 0, alpha: 0.7), size: CGSize(width: 100, height: 18))
    private let portrait = SKSpriteNode(color: .clear, size: CGSize(width: 14, height: 14))
    private let target = RaidScene.label(size: 10)
    private var portraitID: Int?

    override init() {
        super.init()
        backing.fillColor = SKColor(white: 0, alpha: 0.6)
        backing.strokeColor = .clear
        track.strokeColor = SKColor(white: 1, alpha: 0.2)
        track.lineWidth = 4
        track.fillColor = .clear
        ring.lineWidth = 4
        ring.lineCap = .butt
        ring.fillColor = .clear
        nameBack.position = CGPoint(x: 0, y: TelegraphNode.radius + 16)
        nameLabel.position = nameBack.position
        targetBack.position = CGPoint(x: 0, y: -TelegraphNode.radius - 16)
        target.position = targetBack.position
        portrait.position = targetBack.position
        [backing, track, ring, seconds, nameBack, nameLabel, targetBack, portrait, target].forEach(addChild)
    }

    required init?(coder: NSCoder) { fatalError("not used") }

    func update(name text: String, signature: Bool, fraction: CGFloat, msLeft: Int64, frozen: Bool,
                target who: String, portraitID: Int?, targetColor: SKColor) {
        let color = frozen ? SKColor(RaidElement.ice.color) : SKColor(signature ? Palette.gold : Palette.warn)
        nameLabel.text = text
        nameLabel.fontColor = color
        nameBack.size.width = nameLabel.frame.width + 12
        // The ring empties clockwise from the top as the wind-up runs out.
        let f = min(1, max(0, fraction))
        let path = CGMutablePath()
        if f > 0 {
            path.addArc(center: .zero, radius: TelegraphNode.radius, startAngle: .pi / 2, endAngle: .pi / 2 + 2 * .pi * f, clockwise: false)
        }
        ring.path = path
        ring.strokeColor = color
        seconds.text = frozen ? "ICE" : String(format: "%.1f", Double(msLeft) / 1000)
        seconds.fontColor = color
        // Last second: the whole tag pulses.
        if msLeft < 1000 && !frozen {
            if action(forKey: "pulse") == nil {
                run(.repeatForever(.sequence([.scale(to: 1.12, duration: 0.12), .scale(to: 1, duration: 0.12)])), withKey: "pulse")
            }
        } else if action(forKey: "pulse") != nil {
            removeAction(forKey: "pulse")
            setScale(1)
        }
        target.text = who
        target.fontColor = who == "ALL" ? SKColor(Palette.warn) : targetColor
        if self.portraitID != portraitID {
            self.portraitID = portraitID
            if let id = portraitID, let cg = Portraits.cgImage(id) {
                let texture = SKTexture(cgImage: cg)
                texture.filteringMode = .linear
                portrait.texture = texture
                portrait.color = .white
                portrait.isHidden = false
            } else if let id = portraitID {
                portrait.texture = nil
                portrait.color = SKColor(Portraits.color(id))
                portrait.isHidden = false
            } else {
                portrait.isHidden = true
            }
        }
        // Portrait, then the name, centred together.
        let textWidth = target.frame.width
        let withPortrait = !portrait.isHidden
        let rowWidth = textWidth + (withPortrait ? 18 : 0)
        targetBack.size.width = rowWidth + 12
        portrait.position.x = -rowWidth / 2 + 7
        target.position.x = -rowWidth / 2 + (withPortrait ? 18 : 0) + textWidth / 2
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
    private let initial = PixelLabel(fontNamed: PixelFont.name(.bold))
    private let nameLabel = PixelLabel(fontNamed: PixelFont.name(.bold))
    private let cls = PixelLabel(fontNamed: PixelFont.name(.regular))
    private let hpBack = SKSpriteNode(color: SKColor(white: 0.08, alpha: 1), size: CGSize(width: 96, height: 8))
    private let hpFill = SKSpriteNode(color: SKColor(red: 0.3, green: 0.8, blue: 0.35, alpha: 1), size: CGSize(width: 96, height: 8))
    private let hpLabel = PixelLabel(fontNamed: PixelFont.name(.bold))
    private let powerBack = SKSpriteNode(color: SKColor(white: 0.08, alpha: 1), size: CGSize(width: 96, height: 5))
    private let powerFill = SKSpriteNode(color: .orange, size: CGSize(width: 96, height: 5))
    private let status = PixelLabel(fontNamed: PixelFont.name(.bold))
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

    func update(player: TablePlayer?, seat: RaidPlayerSnapshot?, guardName: String?, targeted: Bool = false,
                powerFraction: Double?, powerColor: Color) {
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
        alpha = player.connected ? (seat?.life == .dead ? 0.35 : (down ? 0.55 : 1)) : 0.35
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
        hpLabel.text = "\(NumberText.grouped(hp))/\(NumberText.grouped(maxHp))"
        powerFill.color = SKColor(powerColor)
        powerFill.xScale = CGFloat(min(1, max(0, powerFraction ?? 0)))
        var tags: [String] = []
        if targeted { tags.append("TARGET!") }
        if let seat {
            if seat.away { tags.append(seat.shieldMs > 0 ? "DISCONNECTED" : "AWAY") }
            if seat.life == .dead { tags.append("DEAD") }
            if seat.life == .unconscious { tags.append("DYING \(Int((Double(seat.downMs) / 1000).rounded(.up)))s") }
            if seat.regenTicks > 0 { tags.append("HEAL ×\(seat.regenTicks)") }
            if seat.ward > 0 { tags.append("WARD \(seat.ward)") }
            if seat.blocking { tags.append("SHIELD") }
            if seat.dodging { tags.append("DODGE") }
            if seat.taunting { tags.append("TAUNT") }
            if let g = guardName { tags.append("GUARD \(g)") }
        }
        status.text = tags.joined(separator: " ")
        status.fontColor = down || targeted ? SKColor(Palette.warn) : SKColor(RaidElement.holy.color)
        if targeted, plate.action(forKey: "target") == nil {
            plate.run(.repeatForever(.sequence([.colorize(with: SKColor(Palette.warn), colorBlendFactor: 0.6, duration: 0.25),
                                                .colorize(withColorBlendFactor: 0, duration: 0.25)])), withKey: "target")
        } else if !targeted, plate.action(forKey: "target") != nil {
            plate.removeAction(forKey: "target")
            plate.colorBlendFactor = 0
        }
    }
}
