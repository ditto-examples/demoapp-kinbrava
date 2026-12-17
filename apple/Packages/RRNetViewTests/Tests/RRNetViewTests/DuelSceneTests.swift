#if os(macOS)
import AppKit
import Foundation
import Observation
import RRFormat
import SpriteKit
import SwiftUI
import Testing
@testable import RRNet

/// The duel as a SpriteKit scene (plan 2026-12-04 Task 9): `DuelScene` draws what `ArenaDuelView` drew, with the same
/// words, and takes the same taps and drags. Hosted headless on the Mac in an offscreen window; points are the scene's
/// (y up). A small `DuelModel` double stands in for the clients (1v1, a 2v2 tournament match, watching), and the
/// `RR_ARENA_MOCK=2v2` mock (`ArenaClient.startMock`) is drawn as it is.
@MainActor
struct DuelSceneTests {
    @Observable
    final class FakeDuel: DuelModel {
        var isLive = true
        var countdownUntil: Date?
        var countdownLine: String?
        var me: ArenaHeroSnapshot?
        var opponent: ArenaOpponent?
        var otherOpponents: [ArenaOpponent] = []
        var teammates: [ArenaTeammate] = []
        var lastHitTaken: CastFeedback?
        var lastResult: CastFeedback?
        var secondsLeft = 125
        var stage = ArenaStage.forOverride("lava_bridge") ?? ArenaStage.all[0]
        var catalogCards: RaidCatalog?
        var incomingWarning: RaidCard?
        var playerName: String? = "Freya"
        var spectating = false
        var watchLine: String?
        var watchWinner = false
        var watchWinnerKey: String?
        var partyLook: (name: String, portraitID: Int, classID: String)?
        var teams: DuelTeams?
        var fxInputs: [DuelFxInput] = []
        /// The slots `canTarget` allows (2v2).
        var targetable: Set<Int> = []

        /// Every cast the client would send (`slot` nil: where a tap goes), the refused drops ("not now"), the aims.
        var casts: [(card: UInt32, slot: Int?)] = []
        var refused: [(card: UInt32, slot: Int)] = []
        var aims: [(card: UInt32, slot: Int?, progress: Double)] = []
        var endAims = 0
        /// What the client does at a cast (the Arena: the card leaves the hand and its bolt's input arrives at once).
        var onCast: ((RaidCard) -> Void)?

        func cast(_ card: RaidCard) { casts.append((card.wireID, nil)); onCast?(card) }
        func aim(card: UInt32, progress: Double) { aims.append((card, nil, progress)) }
        func endAim() { endAims += 1 }
        func canTarget(card: UInt32, slot: Int) -> Bool { targetable.contains(slot) }
        /// As the clients: a slot `canTarget` refuses says "not now" and sends nothing.
        func cast(_ card: RaidCard, at slot: Int) {
            if canTarget(card: card.wireID, slot: slot) { casts.append((card.wireID, slot)) } else { refused.append((card.wireID, slot)) }
        }
        func aim(card: UInt32, at slot: Int?, progress: Double) { aims.append((card, slot, progress)) }
    }

    static let cards: [RaidCard] = [
        RaidCard(wireID: 1, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false, targetsAll: false,
                 summary: "14 fire damage", cardID: "firebolt"),
        RaidCard(wireID: 2, name: "Frost Lance", cost: 3, element: .ice, damage: 12, freezes: true, shatters: false, targetsAll: false,
                 summary: "12 ice damage, freezes", cardID: "frost_lance"),
        RaidCard(wireID: 3, name: "Heal", cost: 2, element: nil, damage: 0, freezes: false, shatters: false, targetsAll: false,
                 target: .allyOrSelf, summary: "Heal 30", cardID: "heal"),
        RaidCard(wireID: 4, name: "Smite", cost: 4, element: .holy, damage: 20, freezes: false, shatters: false, targetsAll: false,
                 summary: "20 holy damage", cardID: "smite"),
    ]
    static let catalog = RaidCatalog(cards: cards,
                                     classes: [RaidClass(id: "mage", name: "Mage", powerName: "Mana"),
                                               RaidClass(id: "warrior", name: "Warrior", powerName: "Rage"),
                                               RaidClass(id: "cleric", name: "Cleric", powerName: "Faith"),
                                               RaidClass(id: "rogue", name: "Rogue", powerName: "Energy")],
                                     monsterNames: [:], powerMax: 10, refillPerSecond: 1)

    private func me() -> ArenaHeroSnapshot {
        ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 10_000, hand: [1, 2, 3, 4], weakness: .fire, glowing: false,
                          knockedOut: false, hpPerMille: 833)
    }

    private func oneVOne() -> FakeDuel {
        let d = FakeDuel()
        d.catalogCards = Self.catalog
        d.me = me()
        d.opponent = ArenaOpponent(playerID: "b", peerKey: "", name: "Mira", classID: "mage", portraitID: 3, hp: 180, maxHp: 300,
                                   glow: .fire)
        return d
    }

    private func hero(_ slot: Int, _ name: String, _ cls: String, me: Bool = false, guarded: Bool = false) -> DuelHero {
        DuelHero(slot: slot, name: name, classID: cls, portraitID: slot + 2, hp: 200, maxHp: 300, hasPower: me, weakness: .ice,
                 glowing: false, knockedOut: false, shielded: false, reflecting: false, poisoned: false, marked: false, guarded: guarded,
                 isMe: me)
    }

    private func twoVTwo() -> FakeDuel {
        let d = oneVOne()
        d.teams = DuelTeams(opponents: [hero(2, "Vex", "mage"), hero(3, "Mara", "warrior", guarded: true)],
                            party: [hero(1, "Gorin", "cleric"), hero(0, "Freya", "rogue", me: true)],
                            opponentTeam: "Vex & Mara", partyTeam: "Gorin & Freya", aims: [],
                            castOn: "Cast {card} on {name}", guardedChip: "GUARDED")
        d.targetable = [2, 3]
        return d
    }

    /// The scene in an offscreen window, laid out at `size`.
    private func host(_ model: any DuelModel, size: CGSize = CGSize(width: 390, height: 780), fontScale: CGFloat = 1,
                      watchRow: String? = nil) -> (DuelScene, SKView, NSWindow) {
        let view = SKView(frame: CGRect(origin: .zero, size: size))
        let window = NSWindow(contentRect: view.frame, styleMask: .borderless, backing: .buffered, defer: false)
        window.contentView = view
        let scene = DuelScene(model: model, table: TableClient(), tablet: false, watchRow: watchRow)
        scene.playerLayout = PlayerLayout(size)
        view.presentScene(scene)
        scene.layout(size: size, fontScale: fontScale)
        scene.refresh()
        return (scene, view, window)
    }

    private func node(_ scene: SKScene, _ name: String) -> SKNode? { scene.childNode(withName: "//" + name) }

    /// A node's centre in the scene's points.
    private func center(_ scene: SKScene, _ name: String) throws -> CGPoint {
        let n = try #require(node(scene, name), "\(name)")
        let f = n.calculateAccumulatedFrame()
        return (n.parent ?? scene).convert(CGPoint(x: f.midX, y: f.midY), to: scene)
    }

    private func labels(_ root: SKNode) -> [PixelLabel] {
        var out: [PixelLabel] = []
        root.enumerateChildNodes(withName: "//*") { n, _ in if let l = n as? PixelLabel { out.append(l) } }
        return out
    }

    private func texts(_ root: SKNode) -> [String] { labels(root).compactMap(\.text).filter { !$0.isEmpty } }

    /// A press that moves `dy` points up (scene y up) from `start`, slowly, so it is no flick.
    private func drag(_ scene: DuelScene, from start: CGPoint, to end: CGPoint) {
        scene.beginPress(at: start, at: 0)
        scene.movePress(to: CGPoint(x: (start.x + end.x) / 2, y: (start.y + end.y) / 2), at: 1)
        scene.movePress(to: end, at: 2)
        scene.endPress(at: end, at: 3)
    }

    @Test func drawsEveryPartOfA1v1() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        for name in ["message", "backdrop", "opponent.1", "hand.0", "hand.1", "hand.2", "hand.3", "member.0", "clock"] {
            #expect(node(scene, name) != nil, "\(name)")
        }
        #expect(node(scene, "watchRow") == nil)
        let clock = try #require(node(scene, "clock") as? PixelLabel)
        #expect(clock.text == "2:05")
        let words = texts(scene)
        #expect(words.contains("Mira"))
        #expect(words.contains("Drag a card onto Mira"))
        #expect(words.contains { $0.hasPrefix("WEAK: FIRE") })
        #expect(words.contains("Freya (you)"))
        #expect(words.contains("Firebolt"))
        // During the countdown: no clock text.
        d.isLive = false
        d.countdownUntil = Date().addingTimeInterval(2.5)
        scene.refresh()
        #expect(clock.isHidden || (clock.text ?? "").isEmpty)
        #expect(texts(scene).contains { $0.hasSuffix("— 3") })
    }

    @Test func drawsFourHeroesIn2v2WithTeamCaptions() throws {
        let (scene, _, _) = host(twoVTwo())
        for name in ["opponent.2", "opponent.3", "member.0", "member.1"] { #expect(node(scene, name) != nil, "\(name)") }
        let words = texts(scene)
        #expect(words.contains("Vex & Mara"))
        #expect(words.contains("Gorin & Freya"))
        #expect(words.contains { $0.contains("GUARDED") })

        // The look-only mock: Vex and Mara over Gorin and you, no captions.
        let arena = ArenaClient()
        arena.attach(ditto: nil, catalog: Self.catalog, provider: ArenaMockTests.FakeRules(), playerID: Data([1, 2, 3, 4]))
        arena.startMock("2v2", classID: "cleric")
        defer { arena.leave() }
        let (mock, _, _) = host(arena)
        for name in ["opponent.1", "opponent.2", "member.0", "member.3"] { #expect(node(mock, name) != nil, "\(name)") }
        #expect(texts(mock).contains("Vex") && texts(mock).contains("Mara") && texts(mock).contains("Gorin"))
    }

    @Test func watchModeHasNoHandAndShowsTheWatchRow() throws {
        let d = oneVOne()
        d.spectating = true
        d.watchLine = "Vex hits Mira for 12"
        d.partyLook = (name: "Vex", portraitID: 2, classID: "warrior")
        let (scene, _, _) = host(d, watchRow: "Watching: Vex against Mira")
        #expect(node(scene, "hand.0") == nil)
        let row = try #require(node(scene, "watchRow") as? PixelLabel)
        #expect(row.text == "Watching: Vex against Mira")
        #expect(texts(scene).contains("Vex hits Mira for 12"))
        #expect(texts(scene).contains("Vex")) // side A's hero, no "(you)"
        #expect(!texts(scene).contains { $0.contains("(you)") })
        // No input: a tap on the opponent or a drag does nothing.
        let o = try center(scene, "opponent.1")
        drag(scene, from: CGPoint(x: o.x, y: o.y - 300), to: o)
        scene.beginPress(at: o, at: 4); scene.endPress(at: o, at: 4.1)
        #expect(d.casts.isEmpty && d.aims.isEmpty)
    }

    @Test func tapSelectsIn1v1AndCastsIn2v2() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let card = try center(scene, "hand.0")
        scene.beginPress(at: card, at: 0); scene.endPress(at: card, at: 0.1)
        #expect(d.casts.isEmpty)
        scene.refresh()
        #expect(texts(scene).contains("Now tap your opponent"))
        let o = try center(scene, "opponent.1")
        scene.beginPress(at: o, at: 1); scene.endPress(at: o, at: 1.1)
        #expect(d.casts.map(\.card) == [1])
        #expect(d.casts.first?.slot == nil)

        let t = twoVTwo()
        let (s2, _, _) = host(t)
        let c2 = try center(s2, "hand.1")
        s2.beginPress(at: c2, at: 0); s2.endPress(at: c2, at: 0.1)
        #expect(t.casts.count == 1 && t.casts.first?.card == 2 && t.casts.first?.slot == nil)
    }

    @Test func dragUpNinetyCasts() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.0")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 91))
        #expect(d.casts.map(\.card) == [1])
        #expect(d.endAims == 1)
        #expect(d.aims.last.map { abs($0.progress - 91.0 / 150) < 0.01 } == true)
    }

    @Test func dragUpEightyNineDoesNot() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.0")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 89))
        #expect(d.casts.isEmpty)
        #expect(d.endAims == 1)
        // A quick flick up the same distance casts (decision 7: 89 + 0.2 × 89 / 0.05 > 260).
        scene.beginPress(at: c, at: 10)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 40), at: 10.03)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 89), at: 10.05)
        scene.endPress(at: CGPoint(x: c.x, y: c.y + 89), at: 10.05)
        #expect(d.casts.map(\.card) == [1])
    }

    @Test func dropOnAHeroCastsAtThatSlot() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.2")
        let target = try center(scene, "member.1") // my partner: Heal goes on Gorin
        d.targetable = [1]
        drag(scene, from: c, to: target)
        #expect(d.casts.count == 1 && d.casts.first?.card == 3 && d.casts.first?.slot == 1)
        #expect(d.aims.last?.slot == 1)
        #expect(d.endAims == 1)
    }

    @Test func dropOnAHeroThatCantTakeTheCardDoesNot() throws {
        let d = twoVTwo()
        d.targetable = [3]
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.0")
        let vex = try center(scene, "opponent.2")
        // While over Vex the card may not land there: Vex's ring is the warning colour.
        scene.beginPress(at: c, at: 0)
        scene.movePress(to: vex, at: 1)
        scene.refresh()
        #expect(scene.dropRingColor(slot: 2) == FxColor.of(.dropWarn).withAlphaComponent(1)) // the module's drop ring (Task 10)
        #expect(scene.dropRingColor(slot: 3) != nil) // Mara may take it: faint gold
        scene.endPress(at: vex, at: 2)
        #expect(d.casts.isEmpty)
        #expect(d.refused.count == 1 && d.refused.first?.slot == 2) // the client's "not now", as today
        #expect(d.endAims == 1)
    }

    @Test func layoutChangeCancelsTheDrag() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.0")
        scene.beginPress(at: c, at: 0)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 50), at: 1)
        #expect(!d.aims.isEmpty)
        scene.layout(size: CGSize(width: 780, height: 390), fontScale: 1) // rotated
        #expect(d.endAims == 1)
        scene.endPress(at: CGPoint(x: c.x, y: c.y + 200), at: 2)
        #expect(d.casts.isEmpty)
        #expect(d.endAims == 1)
    }

    /// Final review I2: a new hand mid-drag (a tournament's arrives 100–300 ms after a cast) keeps the drag on its card, at
    /// that card's new place (Cocos keeps `draggingCard` by id).
    @Test func handChangeDuringADragKeepsTheDrag() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.1") // Frost Lance
        scene.beginPress(at: c, at: 0)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 50), at: 1)
        d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 10_000, hand: [2, 4, 3, 1], weakness: .fire, glowing: false,
                                 knockedOut: false, hpPerMille: 833)
        scene.refresh()
        #expect(d.endAims == 0)
        #expect(scene.press?.cardIndex == 0)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 70), at: 2)
        scene.endPress(at: CGPoint(x: c.x, y: c.y + 120), at: 3)
        #expect(d.casts.map(\.card) == [2])
        #expect(d.aims.allSatisfy { $0.card == 2 })
        #expect(d.endAims == 1)
    }

    /// Final review I2: the dragged card leaving the hand ends the drag, with no cast.
    @Test func draggedCardLeavingTheHandCancels() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let c = try center(scene, "hand.1")
        scene.beginPress(at: c, at: 0)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 50), at: 1)
        d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 10_000, hand: [1, 3, 4], weakness: .fire, glowing: false,
                                 knockedOut: false, hpPerMille: 833)
        scene.refresh()
        #expect(d.endAims == 1)
        #expect(scene.press == nil)
        scene.endPress(at: CGPoint(x: c.x, y: c.y + 120), at: 3)
        #expect(d.casts.isEmpty)
    }

    @Test func namesNotSlots() throws {
        let slot = try Regex(#"\bP\d\b"#)
        for model in [oneVOne(), twoVTwo()] {
            let (scene, _, _) = host(model)
            for t in texts(scene) { #expect(t.firstMatch(of: slot) == nil, "\(t)") }
        }
    }

    @Test func textScaleIsCapped() throws {
        let (scene, _, _) = host(oneVOne(), fontScale: 2)
        #expect(abs(scene.fightTextScale - 1.3) < 0.001)
        #expect(abs(scene.messageTextScale - 1.15) < 0.001)
        let clock = try #require(node(scene, "clock") as? PixelLabel)
        #expect(abs(clock.fontSize - 18 * 1.3) < 0.01)
        let message = try #require(node(scene, "message"))
        let expected = CGFloat(2 * FightMessage.Layout.inset + FightMessage.Layout.gap)
            + CGFloat(FightMessage.Layout.firstLine + FightMessage.Layout.secondLine) * 1.15
        #expect(abs(((message as? MessageCardNode)?.cardHeight ?? 0) - expected) < 0.5)
    }

    /// Fix round 1 (I1): a press that starts on the opponent and swipes away is no tap (SwiftUI's tap failed once the
    /// finger moved), so it casts nothing; a press that ends off the opponent casts nothing either.
    @Test func swipeStartingOnOpponentDoesNotCast() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let card = try center(scene, "hand.0")
        scene.beginPress(at: card, at: 0); scene.endPress(at: card, at: 0.1) // pick Firebolt
        let o = try center(scene, "opponent.1")
        // A swipe of 40 pt that comes back onto the opponent: it moved, so no tap.
        scene.beginPress(at: o, at: 1)
        scene.movePress(to: CGPoint(x: o.x + 40, y: o.y), at: 1.1)
        scene.endPress(at: o, at: 1.2)
        #expect(d.casts.isEmpty)
        // A press released far below the opponent, in one step.
        scene.beginPress(at: o, at: 2)
        scene.endPress(at: CGPoint(x: o.x, y: o.y - 300), at: 2.1)
        #expect(d.casts.isEmpty)
        // A real tap still casts.
        scene.beginPress(at: o, at: 3)
        scene.movePress(to: CGPoint(x: o.x + 3, y: o.y), at: 3.05)
        scene.endPress(at: CGPoint(x: o.x + 3, y: o.y), at: 3.1)
        #expect(d.casts.map(\.card) == [1])
    }

    /// Fix round 1 (I2): with nothing changing, 60 frames assign no label text or colour; a model change shows next frame.
    @Test func refreshWithNoModelChangeTouchesNoLabel() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        scene.safetyInterval = .infinity
        scene.refresh() // registers the observation
        let ids = labels(scene).map { ObjectIdentifier($0) }
        let before = texts(scene)
        PixelLabel.assignments = 0
        for _ in 0..<60 { scene.refresh() }
        #expect(PixelLabel.assignments == 0)
        #expect(labels(scene).map { ObjectIdentifier($0) } == ids)
        #expect(texts(scene) == before)
        // A change the scene read: the next frame shows it.
        d.lastResult = CastFeedback(id: 1, text: "Firebolt hit Vex: 14", good: true, combo: false, seq: 3)
        scene.refresh()
        #expect(texts(scene).contains("Firebolt hit Vex: 14"))
    }

    /// Fix round 1 (Minor 5): a phone on its side at the fight's largest text: the arena is shorter than the opponent card,
    /// which is clipped by the arena (SwiftUI's `clipped()`) and takes taps only where it shows.
    @Test func shortArenaClipsTheOpponent() throws {
        let (scene, _, _) = host(oneVOne(), size: CGSize(width: 844, height: 390), fontScale: 1.3)
        let opponent = try #require(node(scene, "opponent.1") as? OpponentCardNode)
        let backdrop = try #require(node(scene, "backdrop"))
        #expect(opponent.parent is SKCropNode)
        let arenaTop = backdrop.convert(CGPoint.zero, to: scene).y
        let cardTop = opponent.convert(CGPoint.zero, to: scene).y
        #expect(cardTop > arenaTop) // taller than the arena: without the clip it would cover the Message card
        let hit = try #require(scene.heroFrames[1])
        #expect(hit.maxY <= arenaTop + 0.5)
    }

    /// Fix round 1 (Minor 4): swapping the model mid-drag ends the aim on the old model, not the new one.
    @Test func modelSwapEndsTheOldAim() throws {
        let old = oneVOne(), new = oneVOne()
        let (scene, _, _) = host(old)
        let c = try center(scene, "hand.0")
        scene.beginPress(at: c, at: 0)
        scene.movePress(to: CGPoint(x: c.x, y: c.y + 50), at: 1)
        scene.model = new
        #expect(old.endAims == 1)
        #expect(new.endAims == 0)
    }

    /// Fix round 1 (Minor 8): a longer watch row is fitted again when it changes.
    @Test func watchRowRefitsWhenItChanges() throws {
        let d = oneVOne()
        d.spectating = true
        let (scene, _, _) = host(d, watchRow: "Watching: Vex against Mira")
        let row = try #require(node(scene, "watchRow") as? PixelLabel)
        let size = row.fontSize
        let long = "Watching: " + String(repeating: "Bartholomew the Unyielding and ", count: 4) + "Mira"
        scene.watchRow = long
        scene.refresh()
        #expect(row.text == long)
        #expect(row.fontSize < size)
    }

    // MARK: Task 10: effects, VoiceOver, Reduce Motion

    /// Runs `frames` scene updates at 60 Hz from `start` (seconds); returns the time after the last.
    @discardableResult
    private func run(_ scene: DuelScene, frames: Int, from start: TimeInterval) -> TimeInterval {
        var t = start
        for _ in 0..<frames { t += 1.0 / 60; scene.update(t) }
        return t
    }

    private func hit(_ seq: Int64, caster: Int = 1, target: Int = 0, amount: Int = 14) -> DuelFxInput {
        DuelFxInput(seq: seq, source: .arenaHit, caster: caster, target: target, cardID: 1, label: "Firebolt", element: "fire",
                    amount: amount)
    }

    private func element(_ ax: DuelAccessibility, _ id: String) -> NSAccessibilityElement? {
        ax.elements.first { $0.accessibilityIdentifier() == id }
    }

    @Test func aHitShowsAPopNode() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        var t = run(scene, frames: 2, from: 0) // primes the input gate with the empty list
        #expect(scene.effects.pool.visibleTexts.isEmpty)
        d.fxInputs = [hit(1)]
        t = run(scene, frames: 18, from: t) // 0.3 s
        #expect(scene.effects.pool.visibleTexts.contains("-14"), "\(scene.effects.pool.visibleTexts)")
        _ = t
    }

    /// Final review M1: the Arena's cast takes the card out of the hand at once (the hand is rebuilt before the effects read
    /// the new input), yet my bolt leaves from where I let the card go, not from my portrait (Cocos keeps the release point).
    @Test func arenaBoltLeavesFromTheCastCard() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        var t = run(scene, frames: 2, from: 0) // primes the input gate with the empty list
        d.onCast = { card in
            d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 6_000, hand: [1, 2, 3], weakness: .fire, glowing: false,
                                     knockedOut: false, hpPerMille: 833)
            d.fxInputs = [DuelFxInput(seq: 1, source: .arenaCast, caster: 0, target: 1, cardID: card.wireID, label: card.name,
                                      element: "holy")]
        }
        let c = try center(scene, "hand.3") // Smite
        let portrait = try center(scene, "member.0")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 120))
        #expect(d.casts.map(\.card) == [4])
        t = run(scene, frames: 1, from: t)
        var discs: [CGPoint] = []
        scene.effects.engine.frame { if $0.shape == .disc { discs.append($0.center) } }
        #expect(!discs.isEmpty)
        for p in discs {
            #expect(abs(p.x - c.x) < 3, "\(p) from \(c)")
            #expect(p.y > c.y + 100, "\(p) from \(c)")
            #expect(hypot(p.x - portrait.x, p.y - portrait.y) > 40, "\(p) is at my portrait \(portrait)")
        }
        _ = t
    }

    // ── Card flight: a card of mine cast without a drag flies from its hand spot to its target (cpp/fx `cardFlightAt`). ──

    /// The Arena's cast as `ArenaClient` makes it: the card leaves the hand and its bolt's input arrives at once.
    private func castLeavesTheHand(_ d: FakeDuel) {
        d.onCast = { card in
            d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 6_000, hand: d.me!.hand.filter { $0 != card.wireID }, weakness: .fire,
                                     glowing: false, knockedOut: false, hpPerMille: 833)
            d.fxInputs.append(DuelFxInput(seq: Int64(d.fxInputs.count + 1), source: .arenaCast, caster: 0, target: 1, cardID: card.wireID,
                                          label: card.name, element: "fire"))
        }
    }

    @Test func aTapCastCardFliesToItsTarget() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        castLeavesTheHand(d)
        var t = run(scene, frames: 2, from: 0) // primes the input gate
        let card = try center(scene, "hand.0"), o = try center(scene, "opponent.1")
        scene.beginPress(at: card, at: 0); scene.endPress(at: card, at: 0.1) // picks Firebolt
        scene.beginPress(at: o, at: 1); scene.endPress(at: o, at: 1.1)       // casts it on the opponent
        #expect(d.casts.map(\.card) == [1])
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 1)
        let flight = try #require(scene.effects.flights.first { $0.flying })
        #expect(flight.cardID == 1)
        // From the card I tapped to the opponent's portrait (the bolt's aim).
        // (where it stands picked: lifted 14 pt)
        #expect(hypot(flight.start.x - card.x, flight.start.y - card.y - 14) < 6, "\(flight.start) from \(card)")
        let aim = try #require(scene.effects.anchors.first { $0.slot == 1 }?.center)
        #expect(flight.end == aim)
        t = run(scene, frames: 6, from: t) // 0.1 s: on its way up, smaller
        #expect(flight.position.y > card.y + 40 && flight.xScale < 1)
        t = run(scene, frames: 12, from: t) // 0.3 s: arrived and gone
        #expect(scene.effects.flying == 0)
        _ = t
    }

    @Test func aDragReleasedCastDoesNotFly() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        castLeavesTheHand(d)
        var t = run(scene, frames: 2, from: 0)
        let c = try center(scene, "hand.3")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 120))
        #expect(d.casts.map(\.card) == [4])
        t = run(scene, frames: 3, from: t)
        var discs = 0
        scene.effects.engine.frame { if $0.shape == .disc { discs += 1 } }
        #expect(discs > 0) // the bolt flies as today
        #expect(scene.effects.flying == 0)
        _ = t
    }

    @Test func anAutoPlayCastFliesFromTheHandAndReducedDoesNot() throws {
        // A cast I didn't touch (auto-play): no release point; the card already left the hand when its input is read.
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        let heal = try center(scene, "hand.2")
        let partner = try center(scene, "member.1")
        d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 8_000, hand: [1, 2, 4], weakness: .fire, glowing: false,
                                 knockedOut: false, hpPerMille: 833)
        d.fxInputs = [DuelFxInput(seq: 1, source: .tourneyAssist, caster: 0, target: 1, cardID: 3, label: "Heal", healed: 30)]
        t = run(scene, frames: 1, from: t)
        let flight = try #require(scene.effects.flights.first { $0.flying })
        #expect(hypot(flight.start.x - heal.x, flight.start.y - heal.y) < 12, "\(flight.start) from \(heal)")
        #expect(flight.end == scene.effects.anchors.first { $0.slot == 1 }?.center) // my partner
        #expect(hypot(flight.end.x - partner.x, flight.end.y - partner.y) < 200)
        t = run(scene, frames: 18, from: t)
        #expect(scene.effects.flying == 0)
        // An "all" card reports a hit on each opponent in one batch: one flight. Someone else's cast: none.
        d.fxInputs += [DuelFxInput(seq: 2, source: .tourneyHit, caster: 0, target: 2, cardID: 1, amount: 5),
                       DuelFxInput(seq: 3, source: .tourneyHit, caster: 0, target: 3, cardID: 1, amount: 5),
                       DuelFxInput(seq: 4, source: .tourneyHit, caster: 2, target: 0, cardID: 2, amount: 5)]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 1)
        t = run(scene, frames: 18, from: t)
        // Reduced: no flight, as before.
        scene.effects.motion.override = true
        d.fxInputs.append(DuelFxInput(seq: 5, source: .tourneyHit, caster: 0, target: 2, cardID: 4, amount: 5))
        t = run(scene, frames: 2, from: t)
        #expect(scene.effects.flying == 0)
        _ = t
    }

    /// Fix round 1, I1: a tournament hit comes back from the host well after the bolt origin's 600 ms; a card I let go from
    /// a drag still doesn't fly then. The mark is used up: the next tap cast of the same card flies.
    @Test func aDragReleasedCastWhoseHitComesBackLateDoesNotFly() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        let c = try center(scene, "hand.0"), vex = try center(scene, "opponent.2")
        drag(scene, from: c, to: vex)
        #expect(d.casts.map(\.card) == [1])
        t = run(scene, frames: 48, from: t) // 0.8 s: the host's answer
        d.fxInputs = [DuelFxInput(seq: 1, source: .tourneyHit, caster: 0, target: 2, cardID: 1, amount: 5)]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 0)
        t = run(scene, frames: 18, from: t)
        // A tap cast of the same card: the mark is gone, it flies.
        scene.noteCastOrigin(cardID: 1)
        d.fxInputs.append(DuelFxInput(seq: 2, source: .tourneyHit, caster: 0, target: 2, cardID: 1, amount: 5))
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 1)
        _ = t
    }

    /// Fix round 2: a drag that springs back casts nothing and leaves no drag mark, so a later auto-play cast of that card
    /// flies.
    @Test func aSpringBackDragLeavesNoMark() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        let c = try center(scene, "hand.3")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 30)) // under the cast line, slowly: back to the hand
        #expect(d.casts.isEmpty)
        t = run(scene, frames: 2, from: t)
        d.fxInputs = [DuelFxInput(seq: 1, source: .arenaCast, caster: 0, target: 1, cardID: 4, label: "Smite", element: "holy")]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 1)
        _ = t
    }

    /// Fix round 2: a 1v1 tap that only picks a card leaves that card's pending drag mark alone: its hit, still on its way,
    /// doesn't fly.
    @Test func aSelectOnlyTapKeepsAPendingDragMark() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        let c = try center(scene, "hand.3")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 120))
        #expect(d.casts.map(\.card) == [4])
        t = run(scene, frames: 12, from: t)
        let home = try center(scene, "hand.3")
        scene.beginPress(at: home, at: 10); scene.endPress(at: home, at: 10.1) // picks Smite, casts nothing
        #expect(d.casts.count == 1)
        d.fxInputs = [DuelFxInput(seq: 1, source: .arenaCast, caster: 0, target: 1, cardID: 4, label: "Smite", element: "holy")]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 0)
        _ = t
    }

    /// Fix round 1, M6: an "all" card's two hits may straddle a frame: still one flight.
    @Test func anAllCardsHitsInTwoFramesFlyOnce() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        d.fxInputs = [DuelFxInput(seq: 1, source: .tourneyHit, caster: 0, target: 2, cardID: 1, amount: 5)]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 1)
        d.fxInputs.append(DuelFxInput(seq: 2, source: .tourneyHit, caster: 0, target: 3, cardID: 1, amount: 5))
        t = run(scene, frames: 2, from: t)
        #expect(scene.effects.flying == 1)
        _ = t
    }

    /// Fix round 1, M1: watching, nobody's card flies (the watched hero's slot is not mine).
    @Test func watchingFliesNothing() throws {
        let d = twoVTwo()
        d.spectating = true
        let (scene, _, _) = host(d, watchRow: "Watching")
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        d.fxInputs = [DuelFxInput(seq: 1, source: .tourneyHit, caster: 0, target: 2, cardID: 1, amount: 5)]
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.flying == 0)
        _ = t
    }

    /// Fix round 1, M4: the retired hand is kept only when a card left it, so a relayout (a rotation) leaves no stale points.
    @Test func aRelayoutKeepsNoRetiredHand() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        castLeavesTheHand(d)
        var t = run(scene, frames: 2, from: 0)
        scene.layout(size: CGSize(width: 780, height: 390), fontScale: 1)
        scene.refresh()
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.retiredHand.isEmpty)
        // A card that left: kept, alone.
        let c = try center(scene, "hand.3")
        drag(scene, from: c, to: CGPoint(x: c.x, y: c.y + 120))
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.retiredHand.map(\.cardID) == [4])
        _ = t
    }

    /// Fix round 1, M7: a flight node keeps each card's face it built: a card that flies again reuses it.
    @Test func aFlightNodeCachesFacesByCard() throws {
        let node = CardFlightNode()
        let size = CGSize(width: 80, height: 110)
        node.launch(card: Self.cards[0], size: size, textScale: 1, from: .zero, to: CGPoint(x: 0, y: 100), clock: 0)
        let firebolt = try #require(node.face)
        node.launch(card: Self.cards[1], size: size, textScale: 1, from: .zero, to: CGPoint(x: 0, y: 100), clock: 1)
        #expect(node.face !== firebolt && firebolt.isHidden)
        node.launch(card: Self.cards[0], size: size, textScale: 1, from: .zero, to: CGPoint(x: 0, y: 100), clock: 2)
        #expect(node.face === firebolt && !firebolt.isHidden)
        // A new size builds again.
        node.launch(card: Self.cards[0], size: CGSize(width: 60, height: 90), textScale: 1, from: .zero, to: .zero, clock: 3)
        #expect(node.face !== firebolt)
    }

    /// Final review M4: the pool holds the module's worst frame (`RRFX_MAX_*`: six bolts of six discs and eight bursts of up
    /// to three discs at once), so a busy moment draws every disc the module asks for.
    @Test func poolHoldsTheModulesWorstFrame() throws {
        let (scene, _, _) = host(oneVOne())
        let pool = scene.effects.pool
        #expect(pool.discs.count == FxEngine.maxDrawables(.disc))
        #expect(pool.rings.count == FxEngine.maxDrawables(.ring))
        #expect(pool.pops.count == FxEngine.maxDrawables(.text))
        // Six bolts in flight and eight heal bursts: every disc of the frame is drawn.
        let fx = scene.effects.engine
        fx.push([DuelFxInput(seq: 1, source: .noPower, caster: 0, target: 0)]) // the first batch (the backlog rule's)
        fx.step(0.01)
        var inputs: [DuelFxInput] = []
        for i in 0..<8 { inputs.append(DuelFxInput(seq: Int64(2 + i), source: .selfCast, caster: i % 2, target: i % 2, amount: 5, selfEffect: .heal)) }
        for i in 0..<6 { inputs.append(DuelFxInput(seq: Int64(10 + i), source: .arenaCast, caster: 0, target: 1)) }
        fx.push(inputs)
        fx.step(0.1)
        var discs = 0
        fx.frame { if $0.shape == .disc { discs += 1 } }
        #expect(discs == FxEngine.maxDrawables(.disc), "\(discs)")
        pool.draw(fx)
        #expect(pool.visibleDiscs == discs)
    }

    @Test func nodeCountIsStableAcrossFrames() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        func count() -> Int { var n = 0; scene.enumerateChildNodes(withName: "//*") { _, _ in n += 1 }; return n }
        var t: TimeInterval = 0
        var seq: Int64 = 0
        func frame() {
            // Every frame a new hit, a cast or a partner card, between the four heroes (a busy 2v2).
            seq += 1
            let caster = Int(seq % 4), target = Int((seq + 2) % 4)
            let source: DuelFxInput.Source = seq % 3 == 0 ? .tourneyAssist : .tourneyHit
            d.fxInputs = Array((d.fxInputs + [DuelFxInput(seq: seq, source: source, caster: caster, target: target, cardID: 1,
                                                          label: "Firebolt", element: "fire", amount: 5 + Int(seq % 9),
                                                          weakness: seq % 5 == 0, knockedOut: seq % 50 == 0)]).suffix(DuelFxInput.max))
            t += 1.0 / 60
            scene.update(t)
        }
        for _ in 0..<10 { frame() }
        let early = count()
        for _ in 0..<290 { frame() }
        #expect(count() == early)
        #expect(scene.effects.pool.visibleDiscs + scene.effects.pool.visibleTexts.count > 0)
    }

    @Test func reduceMotionFlipsTheEngine() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        var t = run(scene, frames: 2, from: 0)
        d.fxInputs = [DuelFxInput(seq: 1, source: .arenaCast, caster: 1, target: 0, cardID: 1, label: "Firebolt", element: "fire")]
        t = run(scene, frames: 6, from: t) // 0.1 s: the bolt is charging or in flight
        #expect(scene.effects.pool.visibleDiscs > 0)
        scene.effects.motion.override = true
        #expect(scene.effects.engine.level == .reduced)
        t = run(scene, frames: 1, from: t)
        #expect(scene.effects.pool.visibleDiscs == 0)
        d.fxInputs.append(hit(2))
        t = run(scene, frames: 6, from: t)
        #expect(scene.effects.pool.visibleTexts.contains("-14"))
        #expect(scene.effects.pool.visibleDiscs == 0)
    }

    @Test func accessibilityHasCastActions() throws {
        let (scene, _, _) = host(oneVOne())
        let ax = try #require(scene.accessibility)
        for i in 0..<4 {
            let card = try #require(element(ax, "hand.\(i)"), "hand.\(i)")
            #expect(card.accessibilityCustomActions()?.map(\.name) == ["Cast"])
        }
        #expect(element(ax, "opponent.1")?.accessibilityRole() == .button)
        #expect(element(ax, "opponent.1")?.accessibilityHelp() == "Select a card first")
        let me = element(ax, "member.0")?.accessibilityLabel() ?? ""
        #expect(me.hasPrefix("You, Freya, ") && me.hasSuffix(", 250 / 300 HP"), "\(me)")

        let d = twoVTwo()
        let (s2, _, _) = host(d)
        let a2 = try #require(s2.accessibility)
        let vex = try #require(element(a2, "opponent.2"))
        let names = vex.accessibilityCustomActions()?.map(\.name) ?? []
        #expect(names.contains("Cast Firebolt on Vex"))
        #expect(names.allSatisfy { $0.hasPrefix("Cast ") && $0.hasSuffix(" on Vex") })
        #expect(!names.contains { $0.contains("P2") || $0.contains("slot") })
        let action = try #require(vex.accessibilityCustomActions()?.first { $0.name == "Cast Frost Lance on Vex" })
        _ = action.handler?()
        #expect(d.casts.count == 1 && d.casts.first?.card == 2 && d.casts.first?.slot == 2)
        // Gorin (my partner) can't take any card here: no actions.
        #expect(element(a2, "member.1")?.accessibilityCustomActions()?.isEmpty ?? true)
    }

    @Test func incomingIsLabelled() throws {
        let d = oneVOne()
        d.opponent?.incomingCard = 1
        d.incomingWarning = Self.cards[0]
        let (scene, _, _) = host(d)
        let ax = try #require(scene.accessibility)
        #expect(element(ax, "incoming.1")?.accessibilityLabel() == "Incoming Firebolt, Fire")
        #expect(ax.announced == ["Incoming Firebolt, Fire"])
        scene.refresh()
        #expect(ax.announced.count == 1)
    }

    @Test func watchedWinnerAnnouncedOnce() throws {
        let d = oneVOne()
        d.spectating = true
        d.watchLine = "Vex hits Mira for 12"
        let (scene, _, _) = host(d, watchRow: "Watching: Vex against Mira")
        let ax = try #require(scene.accessibility)
        #expect(ax.announced.isEmpty)
        d.watchWinner = true
        d.watchWinnerKey = "r1m0|a"
        d.watchLine = "Warrior wins!"
        scene.refresh(); scene.refresh()
        d.watchLine = "Vex wins!" // the names fill in: the same key, no second announcement
        scene.refresh()
        #expect(ax.announced == ["Warrior wins!"])
        d.watchWinnerKey = "r1m1|b"
        d.watchLine = "Mira wins!"
        scene.refresh()
        #expect(ax.announced == ["Warrior wins!", "Mira wins!"])
    }

    /// Task 9 leftover (a): a model swap forgets the old model's pending observation, so a change of the new one shows
    /// on the next frame (not after the 0.5 s backstop), and a late change of the old one is ignored.
    @Test func modelSwapObservesTheNewModel() throws {
        let old = oneVOne(), new = oneVOne()
        let (scene, _, _) = host(old)
        scene.safetyInterval = .infinity
        scene.refresh()
        scene.model = new
        scene.refresh() // the swap's own refresh, under a fresh observation
        new.lastResult = CastFeedback(id: 1, text: "Firebolt hit Mira: 14", good: true, combo: false, seq: 3)
        scene.refresh()
        #expect(texts(scene).contains("Firebolt hit Mira: 14"))
    }

    /// Fix round 1 (I-1): INCOMING! coming and going adds and drops only its own element; every other element is the same
    /// object (VoiceOver's focus stays), and no layout change is posted. A real change of the set (the hand) posts one.
    @Test func incomingToggleKeepsTheOtherElements() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        let ax = try #require(scene.accessibility)
        func others() -> [ObjectIdentifier] {
            ax.elements.filter { !($0.accessibilityIdentifier() ?? "").hasPrefix("incoming.") }.map(ObjectIdentifier.init)
        }
        let before = others()
        #expect(ax.layoutPosts == 0) // none on the first build
        d.opponent?.incomingCard = 1
        d.incomingWarning = Self.cards[0]
        Thread.sleep(forTimeInterval: 0.12) // INCOMING! is re-read 10 times a second
        scene.refresh()
        #expect(element(ax, "incoming.1") != nil)
        #expect(others() == before)
        d.opponent?.incomingCard = 0
        d.incomingWarning = nil
        Thread.sleep(forTimeInterval: 0.12)
        scene.refresh()
        #expect(element(ax, "incoming.1") == nil)
        #expect(others() == before)
        #expect(ax.layoutPosts == 0)
        // The hand changes: a layout change, once; the heroes keep their elements.
        let opponent = element(ax, "opponent.1").map(ObjectIdentifier.init)
        d.me = ArenaHeroSnapshot(hp: 250, maxHp: 300, powerMilli: 10_000, hand: [1, 2, 3], weakness: .fire, glowing: false,
                                 knockedOut: false, hpPerMille: 833)
        scene.refresh()
        #expect(ax.layoutPosts == 1)
        #expect(element(ax, "opponent.1").map(ObjectIdentifier.init) == opponent)
    }

    /// Fix round 1 (I-3): the lift eases over the module's time at full level and is there at once when reduced.
    @Test func cardLiftEasesOverTheModulesTime() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        let card = try #require(node(scene, "hand.0") as? HandCardNode)
        let up = FxEngine.lift(1).scale
        let c = try center(scene, "hand.0")
        scene.beginPress(at: c, at: 0); scene.endPress(at: c, at: 0.05) // picks it
        scene.update(10)
        scene.update(10 + 1.0 / 60)
        #expect(card.xScale > 1.0005 && card.xScale < up - 0.0005, "\(card.xScale)")
        run(scene, frames: 20, from: 10 + 1.0 / 60)
        #expect(abs(card.xScale - up) < 0.0001)

        scene.effects.motion.override = true
        let other = try #require(node(scene, "hand.1") as? HandCardNode)
        let c1 = try center(scene, "hand.1")
        scene.beginPress(at: c1, at: 20); scene.endPress(at: c1, at: 20.05)
        scene.refresh()
        #expect(abs(other.xScale - up) < 0.0001)
    }

    /// Fix round 1 (I-4): a drag's moves refresh only what the press shows: no VoiceOver rebuild, no read of the effect
    /// inputs.
    @Test func dragMovesDoNotRebuildAccessibilityOrReadFxInputs() throws {
        let d = twoVTwo()
        let (scene, _, _) = host(d)
        let ax = try #require(scene.accessibility)
        scene.safetyInterval = .infinity
        scene.refresh()
        let rebuilds = ax.rebuilds, reads = scene.effects.inputReads
        let c = try center(scene, "hand.0")
        scene.beginPress(at: c, at: 0)
        for k in 1...30 {
            scene.movePress(to: CGPoint(x: c.x, y: c.y + CGFloat(k) * 4), at: Double(k) * 0.016)
            scene.refresh()
        }
        #expect(!d.aims.isEmpty)
        #expect(ax.rebuilds == rebuilds)
        #expect(scene.effects.inputReads == reads)
        // A model change still rebuilds.
        d.lastResult = CastFeedback(id: 1, text: "Firebolt hit Vex: 14", good: true, combo: false, seq: 3)
        scene.refresh()
        #expect(ax.rebuilds == rebuilds + 1)
    }

    /// The spring-back: a released card goes home over `FxEngine.springBack`, not at once.
    @Test func releasedCardSpringsBack() throws {
        let d = oneVOne()
        let (scene, _, _) = host(d)
        scene.effects.motion.override = false
        let card = try #require(node(scene, "hand.0") as? HandCardNode)
        let c = try center(scene, "hand.0")
        drag(scene, from: c, to: CGPoint(x: c.x + 60, y: c.y + 40)) // not far enough to cast
        #expect(d.casts.isEmpty)
        scene.update(100)
        scene.update(100 + 1.0 / 60)
        #expect(card.position.x > card.restPosition.x + 1)
        run(scene, frames: 30, from: 100 + 1.0 / 60)
        #expect(card.position == card.restPosition)
    }

    /// `RR_VIEWTEST_SHOTS=<dir>`: PNGs of the scene (1v1, 2v2, watching) on a 390 × 780 phone and an 820 × 1100 tablet.
    /// `RR_VIEWTEST_SHOTS=<dir>`: mid-effect frames (Task 10): a 1v1 with the opponent's bolt in flight and my hit's pop,
    /// and a 2v2 with hits on both sides; at full level and at Reduce Motion's.
    @Test func writeEffectShots() throws {
        guard let dir = ProcessInfo.processInfo.environment["RR_VIEWTEST_SHOTS"] else { return }
        for reduced in [false, true] {
            for (tag, model) in [("1v1", oneVOne()), ("2v2", twoVTwo())] {
                let size = CGSize(width: 390, height: 780)
                let (scene, view, _) = host(model, size: size)
                scene.effects.motion.override = reduced
                var t = run(scene, frames: 2, from: 0)
                let two = model.teams != nil
                model.fxInputs = [
                    DuelFxInput(seq: 1, source: two ? .tourneyHit : .arenaHit, caster: two ? 0 : 0, target: two ? 2 : 1, cardID: 1,
                                label: "Firebolt", element: "fire", amount: 28, weakness: true),
                    DuelFxInput(seq: 2, source: two ? .tourneyHit : .arenaCast, caster: two ? 3 : 1, target: two ? 1 : 0, cardID: 2,
                                label: "Frost Lance", element: "ice", amount: two ? 12 : 0),
                ]
                t = run(scene, frames: two ? 14 : 8, from: t)
                guard let tex = view.texture(from: scene) else { continue }
                let rep = NSBitmapImageRep(cgImage: tex.cgImage())
                try rep.representation(using: .png, properties: [:])?
                    .write(to: URL(fileURLWithPath: dir).appendingPathComponent("fx-\(tag)-\(reduced ? "reduced" : "full").png"))
                _ = t
            }
        }
    }

    /// The opponent card keeps one height for the whole match (user, 2026-11-22: "the enemy card is growing and shrinking - it
    /// should be static in height"), moved here from the SwiftUI `OpponentCardFace` test: idle, INCOMING!, armed, a glowing
    /// weakness and knocked out, at the default and the fight's largest text scale, the node's height never changes.
    @Test func opponentCardKeepsOneHeight() throws {
        let bolt = RaidCard(wireID: 2, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false,
                            targetsAll: false)
        func look(hp: Int, glow: RaidElement?, ko: Bool, shielded: Bool) -> OpponentLook {
            OpponentLook(name: "Mirabella", classID: "mage", portraitID: 3, hp: hp, maxHp: 300, glow: glow, knockedOut: ko, shielded: shielded)
        }
        for (compact, large, width) in [(false, false, 343.0), (true, false, 343.0), (false, true, 520.0), (true, false, 170.0)] {
            for scale in [CGFloat(1), 1.3] {
                let node = OpponentCardNode(width: width, compact: compact, large: large, scale: scale)
                let h = node.height
                var reference: CGFloat?
                let states: [(OpponentLook?, RaidCard?, SKColor?)] = [
                    (look(hp: 180, glow: nil, ko: false, shielded: false), nil, nil),
                    (look(hp: 180, glow: nil, ko: false, shielded: false), bolt, SKColor(RaidElement.fire.color)),
                    (look(hp: 180, glow: nil, ko: false, shielded: true), nil, SKColor(Palette.gold)),
                    (look(hp: 0, glow: .poison, ko: true, shielded: false), nil, nil),
                    (nil, nil, nil)]
                for (l, card, ring) in states {
                    node.set(l, incoming: card, ring: ring)
                    #expect(node.height == h, "compact \(compact) large \(large) w \(width) scale \(scale)")
                    // The drawn extent is the same too, apart from the INCOMING! badge's half above the reserve.
                    let f = node.calculateAccumulatedFrame().height
                    if let r = reference { #expect(abs(f - r) <= 10, "drawn \(f) vs \(r)") } else { reference = f }
                }
            }
        }
    }

    /// The party's cards fit the height the duel gives the party (`ArenaDuelLayout`), moved here from the SwiftUI
    /// `ArenaPartyStack` test: your card (and its gauge) is whole inside the party area for 1v1 and 2v2, on an iPhone SE, a
    /// large iPhone, the same in landscape, and a wide (large-card) column, at the default and the largest text scale.
    /// In portrait every card fits; in phone landscape the 2v2 teammate gives way. Your gauge is at least `ArenaLayout.gaugeDp`.
    @Test func partyFitsItsSplit() throws {
        for (w, h) in [(343, 520), (408, 760), (720, 330), (712, 960)] {
            for two in [false, true] {
                for scale in [1.0, 1.3] {
                    let size = CGSize(width: w, height: h)
                    let (scene, _, _) = host(two ? twoVTwo() : oneVOne(), size: size, fontScale: scale)
                    // The party area the scene was given (the same split it computes: `ArenaDuelLayout`).
                    let message = try #require(node(scene, "message") as? MessageCardNode)
                    let split = ArenaDuelLayout.of(widthDp: w, heightDp: h, messageScale: max(1, Double(message.cardHeight) / Double(FightMessage.Layout.cardHeight)),
                                                   fontScale: scale, tight: scene.playerLayout.tight, partySize: two ? 2 : 1).split
                    let area = CGFloat(split.party)
                    let me = try #require(scene.memberNodes.first { $0.name == "member.0" }, "\(w)x\(h) two \(two) \(scale)")
                    #expect(me.position.y <= 0.5, "\(w)x\(h) two \(two) scale \(scale) tight \(scene.playerLayout.tight): top above the area; card \(me.height) of \(area)")
                    #expect(-(me.position.y - me.height) <= area + 0.5,
                            "\(w)x\(h) two \(two) scale \(scale): my card bottom \(-(me.position.y - me.height)) of \(area)")
                    if h >= 520 {
                        #expect(scene.memberNodes.count == (two ? 2 : 1), "\(w)x\(h) two \(two): every card fits")
                    }
                }
            }
        }
        #expect(ArenaMemberCard.gaugeHeight(isMe: true, large: false) >= CGFloat(ArenaLayout.gaugeDp))
        #expect(ArenaMemberCard.gaugeHeight(isMe: true, large: true) >= CGFloat(ArenaLayout.gaugeDp))
    }

    @Test func writeShots() throws {
        guard let dir = ProcessInfo.processInfo.environment["RR_VIEWTEST_SHOTS"] else { return }
        let w = oneVOne(); w.spectating = true; w.watchLine = "Vex hits Mira for 12"
        let cases: [(String, FakeDuel, String?)] = [("1v1", oneVOne(), nil), ("2v2", twoVTwo(), nil), ("watch", w, "Watching: Vex against Mira")]
        for (tag, model, row) in cases {
            for (dev, size, tablet) in [("phone", CGSize(width: 390, height: 780), false), ("tablet", CGSize(width: 820, height: 1100), true)] {
                let (scene, view, _) = host(model, size: size, watchRow: row)
                scene.tablet = tablet
                scene.layout(size: size, fontScale: 1)
                scene.refresh()
                guard let tex = view.texture(from: scene), let cg = Optional(tex.cgImage()) else { continue }
                let rep = NSBitmapImageRep(cgImage: cg)
                try rep.representation(using: .png, properties: [:])?
                    .write(to: URL(fileURLWithPath: dir).appendingPathComponent("duel-scene-\(tag)-\(dev).png"))
            }
        }
    }
}
#endif
