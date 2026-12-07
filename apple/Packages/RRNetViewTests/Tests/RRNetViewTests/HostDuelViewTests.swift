#if os(macOS)
import AppKit
import RRFormat
import SpriteKit
import SwiftUI
import Testing
@testable import RRNet

/// The booth's live match as a SpriteKit scene (plan 2026-12-04 Task 11, `BoothDuelScene`): the stage strip, a card per
/// fighter, the hit log and the watcher strip, with the same words as the SwiftUI `HostDuelView` drew, plus the shared
/// module's hit effects fed by the host's own `fxHits`. Hosted headless on the Mac in an offscreen window.
/// `RR_VIEWTEST_SHOTS=<dir>` also writes PNGs of the scene and of today's SwiftUI booth. Also the registration tiles'
/// grouping (`BoothTiles`).
@MainActor
struct HostDuelViewTests {
    private var text: TourneyHostText {
        var t = TourneyHostText(modeRaid: "x", modeTournament: "x", format: "x", oneVOne: "x", twoVTwo: "x", open: "x", opening: "x", entrants: "x", bot: "x", remove: "x", removeMessage: "x", removeConfirm: "x", removeKeep: "x", cancel: "x", cancelTitle: "x", cancelMessage: "x", cancelConfirm: "x", cancelKeep: "x", cancelling: "x", cancelFailed: "x", idleTitle: "x", idleLine: "x", raidPaused: "x", openFailed: "x", openNoSync: "x", raidStarting: "x", start: "x", startTitle: "x", startMessage: "x", startConfirm: "x", startKeep: "x", starting: "x", startFailed: "x", startLocked: "x", notFullAnyMore: "x", ladder: "x", champion: "x", championTbd: "x", cancelRunningMessage: "x", newTournament: "x", nextMatch: "x", startMatch: "x", startingIn: "Starting in {n}", boothWins: "{name} wins!", replayLine: "x", forfeitConfirm: "x", forfeitKeep: "x", restart: "x", restartTitle: "x", restartMessage: "x", restartConfirm: "x", restartKeep: "x", saving: "x", stillSaving: "x", winsByForfeit: "x", changeResult: "x", changeConfirm: "x", changeKeep: "x", resumeTitle: "x", resume: "x", resuming: "x", won: "x", against: "against", teamWins: "{team} win", teamWinsByForfeit: "{team} win by forfeit", pingNotLinked: "x", pingBluetooth: "x", pingBusy: "x", pingBot: "x", pingLegend: "x", watchingStrip: "x", waitingForPartner: "x", championsTitle: "x", championsLine: "x", matchTitle: "MATCH {n}", bracketWin: "WIN", championTitle: "x")
        t.replayLine = "Draw! The match is played again"
        t.winsByForfeit = "{name} wins by forfeit"
        t.watchingStrip = "WATCHING ({n} of {cap}):"
        t.pingNotLinked = "not linked"
        t.pingBot = "BOT"
        return t
    }

    private let seats = [
        TourneyMatchSeat(slot: 0, playerId: "a", name: "Vex", heroClass: "warrior", portraitId: 1, bot: false, team: 0),
        TourneyMatchSeat(slot: 1, playerId: "b", name: "Gorin", heroClass: "cleric", portraitId: 2, bot: false, team: 0),
        TourneyMatchSeat(slot: 2, playerId: "c", name: "Mara", heroClass: "mage", portraitId: 3, bot: false, team: 1),
        TourneyMatchSeat(slot: 3, playerId: "d", name: "Ash", heroClass: "rogue", portraitId: 4, bot: true, team: 1),
    ]
    private var duelSeats: [TourneyMatchSeat] {
        [TourneyMatchSeat(slot: 0, playerId: "a", name: "Vex", heroClass: "warrior", portraitId: 1, bot: false, team: 0),
         TourneyMatchSeat(slot: 1, playerId: "c", name: "Mara", heroClass: "mage", portraitId: 3, bot: false, team: 1)]
    }

    private func hero(_ hp: Int, _ max: Int) -> TourneyHeroSnapshot {
        TourneyHeroSnapshot(hp: hp, maxHp: max, powerMilli: 0, hand: [], weakness: "fire", glowing: hp < 100, knockedOut: hp == 0)
    }

    private func feed(_ phase: TourneyWatchPhase = .live, msLeft: Int64 = 125_000, forfeit: Bool = false, hits: [TourneyWatchHit]? = nil,
                      four: Bool = true) -> TourneyWatchFeed {
        TourneyWatchFeed(matchID: "r1m0", phase: phase, msLeft: msLeft,
                         heroes: four ? [0: hero(400, 540), 1: hero(0, 300), 2: hero(200, 270), 3: hero(250, 280)]
                                      : [0: hero(400, 540), 1: hero(60, 270)],
                         hits: hits ?? [TourneyWatchHit(seq: 2, assist: TourneyWatchAssist(caster: 1, target: 0, card: 1, healed: 30,
                                                                                         power: 0, revived: false, shielded: false,
                                                                                         guarded: false))],
                         forfeit: forfeit)
    }

    private func hit(_ seq: Int, caster: Int = 0, target: Int = 2) -> TourneyWatchHit {
        TourneyWatchHit(seq: seq, caster: caster, target: target, card: 1, damage: 12, weakness: false, blocked: false, reflected: false,
                        knockedOut: false, poison: false, selfCast: false)
    }

    /// A track with a sample every second for seconds 0–9 and 40–59 of the minute ending at `now` (a gap between).
    private func gappyTrack(now: Int64) -> PingTrack {
        var t = PingTrack()
        let first = now / 1000 - 59
        for s in Int64(0)..<60 where s < 10 || s >= 40 { t.record(ms: s < 10 ? 30 : 170, atMs: (first + s) * 1000 + 100) }
        return t
    }

    /// The duel tests' cards and Mana Gift (a partner's power gift, wire id 206 as in the balance).
    static let catalog = RaidCatalog(cards: DuelSceneTests.cards + [
        RaidCard(wireID: 206, name: "Mana Gift", cost: 3, element: nil, damage: 0, freezes: false, shatters: false, targetsAll: false,
                 target: .ally, cardID: "mana_gift"),
    ], classes: DuelSceneTests.catalog.classes, monsterNames: [:], powerMax: 10, refillPerSecond: 1)

    private func input(_ feed: TourneyWatchFeed, seats: [TourneyMatchSeat]? = nil, fxHits: @escaping () -> [TourneyWatchHit] = { [] },
                       watchers: [TourneyHostRow] = [], track: PingTrack? = nil, now: Int64 = 1_000_000,
                       gutter: CGFloat = 0) -> BoothDuelScene.Input {
        let seats = seats ?? self.seats
        return BoothDuelScene.Input(
            feed: feed, seats: seats, stage: ArenaStage.forSeed(1), catalog: Self.catalog,
            line: { h in h.assist != nil ? "Gorin heals Vex" : "Vex hits Mara with Firebolt (\(h.seq))" }, text: text,
            teamName: { $0 == 0 ? "Vex & Gorin" : "Mara & Ash" }, scale: 1, height: nil, width: nil, roundTitle: "ROUND 1",
            track: { _ in track }, nowMs: { now }, watchers: { watchers }, watchCap: 4, fxHits: fxHits, gutter: gutter)
    }

    /// The scene in an offscreen window at `size`, laid out and refreshed once (its ping tick too).
    private func host(_ input: BoothDuelScene.Input, size: CGSize = CGSize(width: 900, height: 700)) -> (BoothDuelScene, SKView, NSWindow) {
        let view = DuelSKView(frame: CGRect(origin: .zero, size: size))
        let window = NSWindow(contentRect: view.frame, styleMask: .borderless, backing: .buffered, defer: false)
        window.contentView = view
        let scene = BoothDuelScene(input: input)
        view.presentScene(scene)
        scene.layout(size: size)
        scene.refresh()
        return (scene, view, window)
    }

    private func node(_ scene: SKScene, _ name: String) -> SKNode? { scene.childNode(withName: "//" + name) }

    private func texts(_ root: SKNode) -> [String] {
        var out: [String] = []
        root.enumerateChildNodes(withName: "//*") { n, _ in
            if let l = n as? SKLabelNode, !l.isHidden { out.append(l.text ?? l.attributedText?.string ?? "") }
        }
        return out.filter { !$0.isEmpty }
    }

    private func count(_ root: SKNode) -> Int {
        var n = 0
        root.enumerateChildNodes(withName: "//*") { _, _ in n += 1 }
        return n
    }

    @Test func boothDrawsStageCardsLogAndWatchers() throws {
        let kai = TourneyHostRow(id: "k", name: "Kai", classID: "mage", portraitID: 5, bot: false, teamLine: "", overLimit: false,
                                 className: "Mage")
        let (scene, _, _) = host(input(feed(), watchers: [kai]))
        for name in ["stage", "banner", "fighter.0", "fighter.1", "fighter.2", "fighter.3", "ping.0", "ping.1", "ping.2",
                     "hitlog.0", "hitlog.1", "hitlog.2", "watchers"] {
            #expect(node(scene, name) != nil, "\(name)")
        }
        // A bot has no graph, and reads BOT.
        #expect(node(scene, "ping.3") == nil)
        let all = texts(scene)
        #expect(all.contains("Gorin heals Vex"))
        #expect(all.contains("Vex & Gorin") && all.contains("Mara & Ash"))
        #expect(all.contains("WATCHING (1 of 4):") && all.contains("Kai"))
        #expect(all.contains("BOT"))
        #expect(all.contains("400 / 540 HP"))
        // The two sides side by side: side A's cards left of side B's, and the stage on top of them.
        let a = try #require(node(scene, "fighter.0")).calculateAccumulatedFrame()
        let b = try #require(node(scene, "fighter.2")).calculateAccumulatedFrame()
        let stage = try #require(node(scene, "stage")).calculateAccumulatedFrame()
        #expect(a.maxX < b.minX && abs(a.maxY - b.maxY) < 1)
        #expect(stage.minY >= a.maxY - 0.5)
        // The hit log under the cards, the watchers under the log.
        let log = try #require(node(scene, "hitlog.0")).calculateAccumulatedFrame()
        let watchers = try #require(node(scene, "watchers")).calculateAccumulatedFrame()
        #expect(log.maxY < a.minY && watchers.maxY < log.minY)
        // VoiceOver: a card is one element with the combined label; the hit lines are elements.
        let items = scene.accessibilityItems()
        let card = try #require(items.first { $0.id == "fighter.0" })
        #expect(card.label.contains("Vex · Warrior") && card.label.contains("400 / 540 HP"))
        #expect(items.contains { $0.id == "hitlog.0" && $0.label == "Gorin heals Vex" })
        #expect(!items.contains { $0.id == "hitlog.1" }) // an empty row says nothing
        #expect(items.first { $0.id == "team.0" }?.traits.contains(.header) == true)
        let banner = try #require(items.first { $0.id == "banner" })
        #expect(banner.traits.contains(.updatesFrequently) && banner.label == "2:05")
    }

    @Test func boothBannerFollowsThePhase() throws {
        func banner(_ f: TourneyWatchFeed, seats: [TourneyMatchSeat]? = nil) -> String? {
            let (scene, _, _) = host(input(f, seats: seats))
            return scene.bannerText
        }
        #expect(banner(feed(.countdown, msLeft: 2_400)) == "Starting in 3")
        #expect(banner(feed(.live, msLeft: 125_000)) == "2:05")
        #expect(banner(feed(.finished(winnerTeam: 1))) == "Mara & Ash win")
        #expect(banner(feed(.finished(winnerTeam: 0), forfeit: true)) == "Vex & Gorin win by forfeit")
        #expect(banner(feed(.finished(winnerTeam: 1), four: false), seats: duelSeats) == "Mara wins!")
        #expect(banner(feed(.finished(winnerTeam: 0), forfeit: true, four: false), seats: duelSeats) == "Vex wins by forfeit")
        #expect(banner(feed(.replay)) == "Draw! The match is played again")
        // The clock moves with the feed, on the same scene.
        let (scene, _, _) = host(input(feed(.live, msLeft: 125_000)))
        scene.input.feed = feed(.live, msLeft: 61_000)
        scene.refresh()
        #expect(scene.bannerText == "1:01")
        // The winner's card is gold-ringed, the loser's dimmed.
        scene.input.feed = feed(.finished(winnerTeam: 0))
        scene.refresh()
        #expect(try #require(node(scene, "fighter.2")).alpha == 0.75)
        #expect(try #require(node(scene, "fighter.0")).alpha == 1)
    }

    @Test func boothPlaysHostHits() throws {
        var hits: [TourneyWatchHit] = []
        let (scene, _, _) = host(input(feed(), fxHits: { hits }))
        scene.effects.motion.override = false
        let engine = scene.effects.engine
        #expect(engine.gatePrimed && engine.gateLast == 0) // the first (empty) list primed the module's gate
        hits = (1...10).map { hit($0, caster: $0 % 2 == 0 ? 0 : 2, target: $0 % 2 == 0 ? 2 : 0) }
        // The feed keeps six; the host's fxHits keep all ten, and all ten reach the module.
        scene.input.feed = feed(hits: Array(hits.reversed().prefix(TourneyWatchFeed.maxHits)))
        scene.refresh(dt: 1.0 / 60)
        #expect(engine.gateLast == 10)
        // The bolts fly, then pop on the cards.
        for _ in 0..<30 { scene.refresh(dt: 1.0 / 60) }
        #expect(!scene.effects.pool.visibleTexts.isEmpty)
        // A new match resets the engine: the old pops go at once, and its first list only primes (nothing plays).
        var f = feed()
        f.matchID = "r1m1"
        hits = [hit(1)]
        scene.input.feed = f
        scene.refresh(dt: 1.0 / 60)
        #expect(scene.effects.matchID == "r1m1")
        #expect(engine.gatePrimed && engine.gateLast == 1)
        #expect(scene.effects.pool.visibleTexts.isEmpty && scene.effects.pool.visibleDiscs == 0)
        for _ in 0..<20 { scene.refresh(dt: 1.0 / 60) }
        #expect(scene.effects.pool.visibleTexts.isEmpty && scene.effects.pool.visibleDiscs == 0)
    }

    /// Fix 1 (I-1): the content sits the board's padding in, so a pop on an edge card's portrait stays inside the view.
    @Test func edgePopsStayInsideTheView() throws {
        var hits: [TourneyWatchHit] = []
        let g: CGFloat = 24
        let size = CGSize(width: 900 + 2 * g, height: 700)
        let (scene, _, _) = host(input(feed(), fxHits: { hits }, gutter: g), size: size)
        scene.effects.motion.override = false
        #expect(scene.content.position.x == g && scene.fxOverlay.position == scene.content.position)
        let left = try #require(node(scene, "fighter.0")).calculateAccumulatedFrame()
        #expect(abs(scene.content.convert(CGPoint(x: left.minX, y: 0), to: scene).x - g) < 2, "\(left)") // its frame's 1.2 pt line
        // A long self-cast name pops over the left card's portrait, and one over the right card's.
        func selfCast(_ seq: Int, _ slot: Int) -> TourneyWatchHit {
            TourneyWatchHit(seq: seq, caster: slot, target: slot, card: 2, damage: 0, weakness: false, blocked: false, reflected: false,
                            knockedOut: false, poison: false, selfCast: true)
        }
        hits = [selfCast(1, 0), selfCast(2, 3)]
        scene.input.feed = feed()
        var widest: (minX: CGFloat, maxX: CGFloat) = (.infinity, -.infinity)
        for _ in 0..<20 {
            scene.refresh(dt: 1.0 / 60)
            for p in scene.effects.pool.pops where !p.isHidden {
                let f = p.calculateAccumulatedFrame()
                let a = scene.fxOverlay.convert(CGPoint(x: f.minX, y: 0), to: scene), b = scene.fxOverlay.convert(CGPoint(x: f.maxX, y: 0), to: scene)
                widest = (min(widest.minX, a.x), max(widest.maxX, b.x))
            }
        }
        #expect(widest.minX < widest.maxX, "the pops showed")
        // At its peak scale an 11-letter name ("FROST LANCE", as the shot's "Shadowstep!") reaches 1.5 pt past the gutter
        // (−25.5 pt without it).
        #expect(widest.minX >= -2 && widest.maxX <= size.width + 2, "\(widest)")
        // VoiceOver's card frame moves in with the content.
        let item = try #require(scene.accessibilityItems().first { $0.id == "fighter.0" })
        #expect(abs(item.frame.minX - g) < 1)
    }

    /// Fix 1 (I-4): a partner's power gift pops its name and draws no pips or discs (the booth has no power gauge).
    @Test func powerGiftDrawsNoPips() throws {
        var hits: [TourneyWatchHit] = []
        let (scene, _, _) = host(input(feed(), fxHits: { hits }))
        scene.effects.motion.override = false
        hits = [TourneyWatchHit(seq: 5, assist: TourneyWatchAssist(caster: 1, target: 0, card: 206, healed: 0, power: 3, revived: false,
                                                                   shielded: false, guarded: false))]
        scene.input.feed = feed()
        var texts: Set<String> = []
        for _ in 0..<20 {
            scene.refresh(dt: 1.0 / 60)
            #expect(scene.effects.pool.visibleDiscs == 0 && scene.effects.pool.visibleRings == 0)
            texts.formUnion(scene.effects.pool.visibleTexts)
        }
        #expect(texts == ["MANA GIFT"])
    }

    /// Minor 11: a restart's countdown (no heroes) forgets the HP tracks, so the new State's bars start full, not sliding.
    @Test func restartSnapsTheBars() throws {
        let (scene, _, _) = host(input(feed()))
        for _ in 0..<5 { scene.refresh(dt: 1.0 / 60) }
        let card = try #require(scene.fighters.first { $0.seat.slot == 2 })
        #expect(abs(card.bar.fraction - 200.0 / 270) < 0.01)
        scene.input.feed = TourneyWatchFeed(matchID: "r1m0", phase: .countdown, msLeft: 3_000, heroes: [:], hits: [])
        scene.refresh(dt: 1.0 / 60)
        #expect(scene.effects.hp.isEmpty && card.bar.fraction == 1)
        var f = feed()
        f.heroes[2] = hero(270, 270)
        scene.input.feed = f
        scene.refresh(dt: 1.0 / 60)
        #expect(card.bar.fraction == 1)
    }

    @Test func boothPingGraphHasAGapWhereNoSample() throws {
        let now: Int64 = 1_000_000
        let (scene, _, _) = host(input(feed(), track: gappyTrack(now: now), now: now))
        let graph = try #require(node(scene, "ping.0") as? BoothPingGraphNode)
        // Two runs of readings with a gap between: no line across the gap.
        #expect(graph.runs == 2)
        #expect(graph.bins.prefix(10).allSatisfy { $0 == 30 } && graph.bins[10..<40].allSatisfy { $0 == nil })
        // The two runs are in their steps' colours (green, red), the dashed line at 150 ms.
        #expect(graph.strokedBands == [.good, .poor])
        #expect(graph.hasDashedLine)
        // No samples: an empty well, no line.
        let (empty, _, _) = host(input(feed(), track: nil, now: now))
        #expect((node(empty, "ping.0") as? BoothPingGraphNode)?.runs == 0)
    }

    @Test func boothNamesNotSlots() throws {
        let (scene, _, _) = host(input(feed(hits: [hit(3)]), fxHits: { [] }))
        let all = texts(scene)
        for name in ["Vex", "Gorin", "Mara", "Ash"] { #expect(all.contains { $0.contains(name) }, "\(name)") }
        let words = all + scene.accessibilityItems().map(\.label)
        for slot in ["P0", "P1", "P2", "P3", "P4", "slot"] {
            #expect(!words.contains { $0.contains(slot) }, "\(slot)")
        }
    }

    @Test func boothNodeCountStable() throws {
        var hits: [TourneyWatchHit] = []
        let now: Int64 = 1_000_000
        let (scene, _, _) = host(input(feed(), fxHits: { hits }, track: gappyTrack(now: now), now: now))
        scene.effects.motion.override = false
        for i in 0..<5 { scene.refresh(dt: 1.0 / 60); _ = i }
        let before = count(scene)
        for frame in 0..<300 {
            if frame % 3 == 0 { hits.append(hit(frame + 1, caster: frame % 2 == 0 ? 0 : 3, target: frame % 2 == 0 ? 3 : 0)) }
            if hits.count > 32 { hits.removeFirst(hits.count - 32) }
            var f = feed(msLeft: 125_000 - Int64(frame) * 16)
            f.heroes[3] = hero(250 - frame / 3, 280)
            scene.input.feed = f
            scene.refresh(dt: 1.0 / 60)
            if frame % 60 == 0 { scene.pingTick() }
        }
        #expect(count(scene) == before)
    }

    /// The scene mid-effect, 2v2 and 1v1 (review shots only; today's SwiftUI booth is compared on the simulator).
    @Test func writeBoothShots() throws {
        guard let dir = ProcessInfo.processInfo.environment["RR_VIEWTEST_SHOTS"] else { return }
        let now: Int64 = 1_000_000
        let size = CGSize(width: 900, height: 700)
        for (tag, f, s) in [("2v2", feed(), seats), ("1v1", feed(four: false), duelSeats)] {
            var hits: [TourneyWatchHit] = []
            let (scene, view, _) = host(input(f, seats: s, fxHits: { hits }, track: gappyTrack(now: now), now: now), size: size)
            scene.effects.motion.override = false
            hits = [hit(1, caster: 0, target: s.count == 4 ? 2 : 1)]
            scene.input.feed = f
            for _ in 0..<14 { scene.refresh(dt: 1.0 / 60) }
            if let tex = view.texture(from: scene) {
                try NSBitmapImageRep(cgImage: tex.cgImage()).representation(using: .png, properties: [:])?
                    .write(to: URL(fileURLWithPath: dir).appendingPathComponent("booth-scene-\(tag).png"))
            }
        }
    }

    private func row(_ id: String, team: String = "", teamName: String = "") -> TourneyHostRow {
        TourneyHostRow(id: id, name: id, classID: "mage", portraitID: 1, bot: false, teamLine: "x", overLimit: false,
                       className: "Mage", teamID: team, teamName: teamName)
    }

    /// 2v2: a counted team is one tile headed by its name, in the first member's place; anyone else a tile of their own
    /// headed "waiting for a partner". 1v1: a tile per person, no header.
    @Test func registrationTilesGroupTeams() {
        let rows = [row("a", team: "T1", teamName: "A & C"), row("b"), row("c", team: "T1", teamName: "A & C"), row("d")]
        let tiles = BoothTiles.of(rows, twoVTwo: true, waitingForPartner: "WAIT")
        #expect(tiles.map(\.header) == ["A & C", "WAIT", "WAIT"])
        #expect(tiles.map { $0.rows.map(\.id) } == [["a", "c"], ["b"], ["d"]])
        let solo = BoothTiles.of(rows, twoVTwo: false, waitingForPartner: "WAIT")
        #expect(solo.count == 4 && solo.allSatisfy { $0.header == nil && $0.rows.count == 1 })
    }
}
#endif
