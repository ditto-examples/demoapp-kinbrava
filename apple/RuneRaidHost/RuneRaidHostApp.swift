import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidHostApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var table = TableHost(rules: SharedRaidRules())
    @Environment(\.scenePhase) private var scenePhase

    #if os(macOS)
    private static let willTerminate = NSApplication.willTerminateNotification
    #else
    private static let willTerminate = UIApplication.willTerminateNotification
    #endif

    var body: some Scene {
        WindowGroup {
            HostLobbyView(table: table, bootstrap: dittoBootstrap)
                .launchSplash() // Kinbrava Mesh / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
                // Leaving during a run: save the run's record so far, so the players' codes find it (event stats).
                .onChange(of: scenePhase) { _, phase in
                    guard phase == .background else { return }
                    #if os(iOS)
                    // iOS seldom sends willTerminate (a swipe-kill sends none): ask for background time so the write ends.
                    let task = BackgroundTask.begin()
                    table.saveRunInProgress(wait: false) { BackgroundTask.end(task) }
                    #else
                    table.saveRunInProgress(wait: false)
                    #endif
                }
                .onReceive(NotificationCenter.default.publisher(for: Self.willTerminate)) { _ in
                    table.saveRunInProgress(wait: true)
                }
                .task {
                    AppLog.log("\(RuneRaidRules.shared.banner())")
                    DebugSnapshots.startIfRequested()
                    dittoBootstrap.setHost(table: table.joinCode) // presence metadata: the mesh graph's HOST node
                    dittoBootstrap.status.installStatsRules(SharedStatsRules()) // leaderboard and claims (shared Kotlin rules)
                    await dittoBootstrap.start()
                    // Host bots: the shared Kotlin bot plays empty seats (names from balance.json bots.names).
                    table.botFactory = { level, classID in SharedBotEngine(level: level, classID: classID) }
                    table.botNames = (Balance.companion.default_.bots?.names ?? []).map { $0 }
                    await table.start(ditto: dittoBootstrap.ditto)
                    // RR_HOST_BOTS=warrior:good,cleric:expert (test runs): seat host bots at launch.
                    for spec in (ProcessInfo.processInfo.environment["RR_HOST_BOTS"] ?? "").split(separator: ",") {
                        let parts = spec.split(separator: ":").map(String.init)
                        table.addBot(classID: parts[0], level: parts.count > 1 ? BotLevel(rawValue: parts[1]) ?? .good : .good)
                    }
                    // RR_TOUR=1: start the transport tour at launch (unattended demos, test runs).
                    if ProcessInfo.processInfo.environment["RR_TOUR"] == "1" { table.setTour(true, bootstrap: dittoBootstrap) }
                }
        }
    }
}

/// RRNet's `RaidRules` over the shared Kotlin `RaidRoom` (shared/…/rules/Raid.kt).
/// Only translation lives here; every rule is in Kotlin.
final class SharedRaidRules: RaidRules {
    private let balance = Balance.companion.default_
    private let room: RaidRoom
    let catalog: RaidCatalog

    init() {
        room = RaidRoom(balance: balance, seed: Int64(Date().timeIntervalSince1970))
        catalog = RaidCatalog.shared(balance)
    }

    var started: Bool { room.started }

    var difficulty: RaidDifficulty {
        get {
            switch room.difficulty {
            case .easy: .easy
            case .hard: .hard
            default: .normal
            }
        }
        set {
            room.difficulty = switch newValue {
            case .easy: .easy
            case .normal: .normal
            case .hard: .hard
            }
        }
    }

    func setAway(id: String, away: Bool, nowMs: Int64) { room.setAway(id: id, away: away, nowMs: nowMs) }

    func vote(id: String, difficulty: RaidDifficulty) {
        let pick: Difficulty = switch difficulty {
        case .easy: .easy
        case .normal: .normal
        case .hard: .hard
        }
        room.vote(id: id, difficulty: pick)
    }
    func setHostDifficulty(_ difficulty: RaidDifficulty?) {
        room.setHostDifficulty(pick: difficulty.map(Self.kotlin))
    }
    var lockedDifficulty: RaidDifficulty? { room.lockedDifficulty.map(Self.swift) }
    var pendingHostDifficulty: RaidDifficulty?? { room.pendingHostDifficulty.map { $0.pick.map(Self.swift) } }

    private static func kotlin(_ d: RaidDifficulty) -> Difficulty {
        switch d {
        case .easy: .easy
        case .normal: .normal
        case .hard: .hard
        }
    }
    private static func swift(_ d: Difficulty) -> RaidDifficulty {
        switch d {
        case .easy: .easy
        case .hard: .hard
        default: .normal
        }
    }
    func reset(nowMs: Int64) { room.reset(nowMs: nowMs) }
    func requestDittoOffice() -> Bool { room.requestDittoOffice() }
    func clearDittoOffice() -> Bool { room.clearDittoOffice() }
    var specialRun: String? { room.dittoOffice ? RaidRoom.companion.DITTO_OFFICE : nil }
    func end() { room.end() }

    func continueRoom(id: String, roomIndex: Int, nowMs: Int64) -> Bool {
        room.continueRoom(id: id, roomIndex: Int32(truncatingIfNeeded: roomIndex), nowMs: nowMs)
    }

    func hostContinue(nowMs: Int64) -> Bool { room.hostContinue(nowMs: nowMs) }

    func results(nowMs: Int64) -> RaidResultsSnapshot? {
        guard let r = room.results(nowMs: nowMs) else { return nil }
        func stats(_ s: RaidStats) -> RaidHeroStats { RaidHeroStats(damage: Int(s.damage), healing: Int(s.healing), saves: Int(s.saves)) }
        return RaidResultsSnapshot(
            roomIndex: Int(r.roomIndex), kind: RaidRoomKind(kotlinName: r.kind.name), wing: r.wing, roomCount: Int(r.roomCount),
            roomPoints: Int(r.roomPoints), score: Int(r.score), roomMs: Int(r.roomMs), runMs: Int(r.runMs),
            combos: Int(r.combos), runCombos: Int(r.runCombos),
            heroes: r.heroes.map { h in
                RaidHeroResultSnapshot(id: h.id, classID: h.classId, room: stats(h.room), run: stats(h.run), continued: h.continued, away: h.away)
            },
            ready: Int(r.ready), needed: Int(r.needed), msLeft: Int(r.msLeft), lastRoom: r.lastRoom)
    }

    func runRecord(runID: String, startedAtMs: Int64, endedAtMs: Int64, hostCode: String, tableLabel: String,
                   eventName: String?, seats: [RunSeatInput], nowMs: Int64) -> Stats.RunRecord? {
        let kotlinSeats = seats.map {
            RunSeat(playerId: $0.playerID, heroId: $0.heroID, deviceCode: $0.deviceCode, characterName: $0.characterName,
                    portraitId: Int32($0.portraitID), isBot: $0.isBot, codeHash: $0.codeHash)
        }
        guard let r = RunRecords.shared.fromRoom(room: room, nowMs: nowMs, runId: runID, startedAtMs: startedAtMs, endedAtMs: endedAtMs,
                                                 hostCode: hostCode, tableLabel: tableLabel, eventName: eventName, seats: kotlinSeats)
        else { return nil }
        // Kotlin record → RRNet's Swift twin (same fields), which writes the Ditto document.
        return Stats.RunRecord(
            runId: r.runId, startedAtMs: r.startedAtMs, endedAtMs: r.endedAtMs, hostCode: r.hostCode, tableLabel: r.tableLabel,
            eventName: r.eventName, difficulty: r.difficulty, outcome: Stats.RunOutcome(rawValue: r.outcome.wire) ?? .ended,
            score: Int(r.score), roomsCleared: Int(r.roomsCleared), hasBots: r.hasBots, team: r.team,
            players: r.players.map { p in
                Stats.RunPlayerRow(heroId: p.heroId, deviceCode: p.deviceCode, characterName: p.characterName, classId: p.classId,
                                   portraitId: Int(p.portraitId), isBot: p.isBot, damage: Int(p.damage), healing: Int(p.healing),
                                   saves: Int(p.saves), codeHash: p.codeHash)
            })
    }

    func abilityDamage(abilityWireID: UInt32, targetMaxHp: Int) -> Int {
        Int(room.abilityDamage(abilityWireId: Int32(truncatingIfNeeded: abilityWireID), targetMaxHp: Int32(targetMaxHp)))
    }

    private func hit(_ a: RaidEvent.MonsterAttack) -> RaidHit {
        RaidHit(monsterIndex: Int(a.monsterIndex), targetID: a.targetId, damage: Int(a.damage), blocked: a.blocked,
                dodged: a.dodged, guardID: a.guardId, knockedDown: a.knockedDown)
    }

    private func telegraph(_ t: Telegraph) -> RaidTelegraphSnapshot {
        RaidTelegraphSnapshot(abilityWireID: UInt32(t.abilityWireId), targetID: t.targetId, startMs: t.startMs, landsAtMs: t.landsAtMs)
    }

    func addPlayer(id: String, classID: String, nowMs: Int64) -> Bool {
        room.addPlayer(id: id, classId: classID, nowMs: nowMs)
    }

    func removePlayer(id: String) { room.removePlayer(id: id) }
    func startRoom(nowMs: Int64) { room.startRoom(nowMs: nowMs, roomKind: nil) }
    func tick(nowMs: Int64) -> Bool { room.tick(nowMs: nowMs) }

    func cast(playerID: String, cardWireID: UInt32, monsterIndex: Int, targetPlayerID: String?, nowMs: Int64) -> RaidCastOutcome {
        let o = room.cast(playerId: playerID, cardWireId: Int32(truncatingIfNeeded: cardWireID), nowMs: nowMs,
                          monsterIndex: Int32(monsterIndex), targetPlayerId: targetPlayerID)
        let status: RaidCastStatus = switch o.status {
        case .ok: .ok
        case .noPower: .noPower
        case .noTarget: .noTarget
        case .knockedDown: .knockedDown
        default: .invalid
        }
        return RaidCastOutcome(status: status, cardWireID: cardWireID, damage: Int(o.damage), weakness: o.weaknessHit,
                               combo: o.combo, shattered: o.shattered, froze: o.froze, killed: o.killed,
                               combos: o.combos.compactMap { RaidCombo(kotlinName: $0.name) }, kills: Int(o.kills),
                               monsterIndex: Int(o.monsterIndex), targetPlayerID: o.targetPlayerId, catchID: Int(o.catchId))
    }

    func catchResult(playerID: String, catchID: Int, success: Bool, accuracy: Float, nowMs: Int64) -> Int? {
        room.catchResult(playerId: playerID, catchId: Int32(catchID), success: success, accuracy: accuracy, nowMs: nowMs)?.intValue
    }

    func claimLoot(playerID: String, lootID: Int, nowMs: Int64) -> Bool {
        room.claimLoot(playerId: playerID, lootId: Int32(lootID), nowMs: nowMs)
    }

    func drainEvents() -> [RaidHostEvent] {
        room.drainEvents().compactMap { e -> RaidHostEvent? in
            switch e {
            case let a as RaidEvent.MonsterAttack:
                return .monsterAttack(monsterIndex: Int(a.monsterIndex), targetID: a.targetId, damage: Int(a.damage),
                                      blocked: a.blocked, dodged: a.dodged, guardID: a.guardId, knockedDown: a.knockedDown)
            case let p as RaidEvent.PoisonTick:
                return .poisonTick(monsterIndex: Int(p.monsterIndex), damage: Int(p.damage), killed: p.killed)
            case let s as RaidEvent.Splash:
                return .splash(byID: s.byId, damage: Int(s.damage), kills: Int(s.kills))
            case let c as RaidEvent.CatchPrompt:
                return .catchPrompt(catchID: Int(c.catchId), fromID: c.fromId, toID: c.toId, windowMs: Int(c.windowMs))
            case let h as RaidEvent.Healed:
                let q: RaidCatchQuality? = switch h.quality {
                case .perfect: .perfect
                case .caught: .caught
                case .missed: .missed
                default: nil
                }
                return .healed(fromID: h.fromId, toID: h.toId, amount: Int(h.amount), quality: q)
            case let d as RaidEvent.HeroDown:
                return .heroDown(id: d.id)
            case let u as RaidEvent.HeroUp:
                return .heroUp(id: u.id, revivedBy: u.revivedBy)
            case let d as RaidEvent.HeroDied:
                return .heroDied(id: d.id)
            case let i as RaidEvent.ItemUsed:
                return .itemUsed(byID: i.byId, toID: i.toId, itemWireID: UInt32(i.itemWireId))
            case let l as RaidEvent.RaidLost:
                return .raidLost(roomIndex: Int(l.roomIndex), score: Int(l.score))
            case let l as RaidEvent.LootDropped:
                return .lootDropped(lootID: Int(l.lootId), itemWireID: UInt32(l.itemWireId))
            case let l as RaidEvent.LootClaimed:
                return .lootClaimed(lootID: Int(l.lootId), itemWireID: UInt32(l.itemWireId), playerID: l.playerId)
            case let r as RaidEvent.RoomCleared:
                return .roomCleared(roomIndex: Int(r.roomIndex), clean: r.clean, points: Int(r.points))
            case let t as RaidEvent.AbilityTelegraph:
                return .abilityTelegraph(monsterIndex: Int(t.telegraph.monsterIndex), telegraph: telegraph(t.telegraph))
            case let l as RaidEvent.AbilityLanded:
                return .abilityLanded(monsterIndex: Int(l.monsterIndex), abilityWireID: UInt32(l.abilityWireId), hits: l.hits.map(hit))
            case let i as RaidEvent.AbilityInterrupted:
                return .abilityInterrupted(monsterIndex: Int(i.monsterIndex), abilityWireID: UInt32(i.abilityWireId), byID: i.byId)
            case let e as RaidEvent.Enraged:
                return .enraged(roomIndex: Int(e.roomIndex))
            case let w as RaidEvent.RaidWon:
                return .raidWon(score: Int(w.score))
            case let r as RaidEvent.ResultsUpdated:
                return .resultsUpdated(roomIndex: Int(r.roomIndex))
            case let r as RaidEvent.MonsterRecovered:
                return .monsterRecovered(monsterIndex: Int(r.monsterIndex), abilityWireID: UInt32(r.abilityWireId),
                                         amount: Int(r.amount), hp: Int(r.hp))
            case let p as RaidEvent.PhaseTwo:
                return .phaseTwo(monsterIndex: Int(p.monsterIndex))
            default:
                return nil
            }
        }
    }

    func snapshot(nowMs: Int64) -> RaidSnapshot {
        let v = room.view(nowMs: nowMs)
        let monsters = v.monsters.map { m in
            RaidMonsterSnapshot(index: Int(m.index), wireID: UInt32(m.wireId), name: m.name, elite: m.tier == .elite,
                                hp: Int(m.hp), maxHp: Int(m.maxHp), hpPercent: Int(m.hpPercent),
                                weakness: RaidElement(kotlinName: m.weakness.name) ?? .physical,
                                glowing: m.glowing, frozen: m.frozen, poisoned: m.poisoned, marked: m.marked,
                                boss: m.boss, telegraph: m.telegraph.map(telegraph))
        }
        let players = v.players.map { p in
            RaidPlayerSnapshot(id: p.id, classID: p.classId, powerMilli: Int(p.powerMilli), hand: p.hand.map { UInt32($0.intValue) },
                               hp: Int(p.hp), maxHp: Int(p.maxHp), downMs: Int(p.downMs), blocking: p.blocking, dodging: p.dodging,
                               guardedBy: p.guardedBy, taunting: p.taunting,
                               life: p.life == .dead ? .dead : (p.life == .unconscious ? .unconscious : .up),
                               reviveWindowMs: Int(p.reviveWindowMs), away: p.away, shieldMs: Int(p.shieldMs),
                               belt: p.belt.map { UInt32($0.intValue) }, lastHitBy: Int(p.lastHitBy),
                               vote: p.vote.map { $0 == .easy ? .easy : ($0 == .hard ? .hard : .normal) },
                               interruptReady: p.interruptReady)
        }
        let loot = v.loot.map { RaidLootSnapshot(lootID: Int($0.lootId), itemWireID: UInt32($0.itemWireId), name: $0.name, claimedBy: $0.claimedBy) }
        return RaidSnapshot(roomIndex: Int(v.roomIndex), kind: RaidRoomKind(kotlinName: v.kind.name), wing: v.wing, monsters: monsters,
                            cleared: v.cleared, players: players, loot: loot, score: Int(v.score), combos: Int(v.combos),
                            knockdowns: Int(v.knockdowns), lost: v.lost, roomMsLeft: Int(v.roomMsLeft), enraged: v.enraged,
                            won: v.won, roomCount: Int(v.roomCount))
    }
}

extension RaidCatalog {
    /// Card, class, monster and loot names from the shared Balance (balance/balance.json).
    static func shared(_ balance: Balance) -> RaidCatalog {
        RaidCatalog(
            cards: balance.cards.map { c in
                RaidCard(wireID: UInt32(c.wireId), name: c.name, cost: Int(c.cost),
                         element: c.element.flatMap { RaidElement(kotlinName: $0.name) }, damage: Int(c.damage),
                         freezes: c.freezeMs > 0, shatters: c.shatters, targetsAll: c.targetsAll,
                         target: RaidCardTarget(kotlinName: c.target.name),
                         summary: CardText.shared.summary(card: c, heal: balance.heal), targetHint: CardText.shared.targetHint(card: c), cardID: c.id,
                         revive: c.revive, healCatch: c.healCatch)
            },
            classes: balance.classes.map { RaidClass(id: $0.id, name: $0.name, powerName: $0.powerName, role: $0.role) },
            monsterNames: Dictionary(uniqueKeysWithValues: balance.monsters.map { (UInt32($0.wireId), $0.name) }),
            lootNames: Dictionary(uniqueKeysWithValues: balance.loot.map { (UInt32($0.wireId), $0.name) }),
            powerMax: Int(balance.power.max),
            refillPerSecond: Int(balance.power.refillPerSecond),
            healWindowMs: Int(balance.heal.windowMs),
            beltSlots: Int(balance.raid.beltSlots),
            reviveWindowMs: Dictionary(uniqueKeysWithValues: balance.raid.reviveWindowMs.map { (k, v) in
                (k == .easy ? RaidDifficulty.easy : (k == .hard ? .hard : .normal), Int(truncating: v))
            }),
            abilities: Dictionary(uniqueKeysWithValues: balance.abilities.map { a in
                (UInt32(a.wireId), RaidAbility(wireID: UInt32(a.wireId), name: a.name,
                                               kind: a.kind == .slam ? .slam : (a.kind == .heal ? .heal : .charge),
                                               signature: a.signature, counters: AbilityText.shared.counters(def: a), counts: Int(a.counts)))
            }),
            monsterArt: Dictionary(uniqueKeysWithValues: balance.monsters.compactMap { m in
                m.art.map { art in (UInt32(m.wireId), UInt32(balance.monster(id: art).wireId)) }
            }),
            interruptWireID: UInt32(balance.raid.interruptWireId),
            healCatchText: CardText.shared.healCatch(heal: balance.heal),
            // Room results: the wing's name in the title, and the power the next room starts with.
            wingNames: Dictionary(uniqueKeysWithValues: balance.wings.map { ($0.id, $0.name) }),
            betweenRoomPower: Int(balance.raid.betweenRoomPower),
            // Always Rock's three-count (shared AbilityCounts), for the animated monster's beats.
            beatStartsMs: { wireID, windupMs in
                guard let def = Balance.companion.default_.abilities.first(where: { $0.wireId == Int32(truncatingIfNeeded: wireID) })
                else { return [] }
                return AbilityCounts.shared.beatStartsMs(def: def, windupMs: windupMs).map { $0.int64Value }
            }
        )
    }
}

/// RRNet's `BotEngine` over the shared Kotlin `BotPlayer` (shared/…/bot/BotPlayer.kt). Twin of the player app's.
@MainActor
final class SharedBotEngine: BotEngine {
    private let player: BotPlayer

    init(level: BotLevel, classID: String) {
        let skill: BotSkill = switch level {
        case .casual: .casual
        case .good: .good
        case .expert: .expert
        }
        player = BotPlayer(balance: Balance.companion.default_, skill: skill, classId: classID, seed: Int64.random(in: 1...Int64.max))
    }

    func onMessage(_ bytes: Data, nowMs: Int64) { player.onMessage(bytes: bytes.kotlinBytes, nowMs: nowMs) }

    func tick(nowMs: Int64) -> [(ctrl: Bool, bytes: Data)] {
        player.tick(nowMs: nowMs).map { ($0.topic == .ctrl, $0.bytes.data) }
    }

    var gestures: [BotGestureSnapshot] {
        player.gestures.map { g in
            let kind: BotGestureSnapshot.Kind = if g.kind == .card { .card }
                else if g.kind == .potion { .potion }
                else if g.kind == .loot { .loot }
                else if g.kind == .interrupt { .interrupt }
                else if g.kind == .continueRoom { .continueRoom } // the results screen's CONTINUE (wireID = the room index)
                else { .catchHeal }
            return BotGestureSnapshot(id: Int(g.id), kind: kind, wireID: UInt32(truncatingIfNeeded: g.wireId),
                                      targetMonster: g.targetMonster.map { Int($0.int32Value) }, targetHero: g.targetHero.map { Int($0.int32Value) },
                                      startMs: g.startMs, pressMs: g.pressMs, releaseMs: g.releaseMs, wobbleSeed: Int(g.wobbleSeed), hit: g.hit)
        }
    }

    func seated(slot: Int) { player.seated(slot: Int32(slot)) }
}

extension Data {
    var kotlinBytes: KotlinByteArray {
        let array = KotlinByteArray(size: Int32(count))
        for (i, b) in enumerated() { array.set(index: Int32(i), value: Int8(bitPattern: b)) }
        return array
    }
}

extension KotlinByteArray {
    var data: Data { Data((0..<size).map { UInt8(bitPattern: get(index: $0)) }) }
}

#if os(iOS)
/// A UIKit background task assertion around the host's mid-run save.
enum BackgroundTask {
    /// One begun task. Ended once: by the write finishing or by iOS's expiration handler, whichever comes first (a task
    /// that isn't ended in time, about 30 s, gets the whole app killed instead of suspended).
    final class Token: @unchecked Sendable {
        private let lock = NSLock()
        private var id = UIBackgroundTaskIdentifier.invalid
        fileprivate func set(_ v: UIBackgroundTaskIdentifier) { lock.withLock { id = v } }
        fileprivate func take() -> UIBackgroundTaskIdentifier { lock.withLock { defer { id = .invalid }; return id } }
    }

    @MainActor static func begin() -> Token {
        let token = Token()
        let id = UIApplication.shared.beginBackgroundTask(withName: "runeraid-run-record") {
            AppLog.log("stats: background task expired before the run record finished", level: .error)
            // iOS needs the task ended before this handler returns, so end it right here (it runs on the main thread),
            // through the same lock as the completion path so it is never ended twice.
            let id = token.take()
            if id != .invalid { UIApplication.shared.endBackgroundTask(id) }
        }
        token.set(id)
        return token
    }

    /// The completion path (from a detached task): hops to the main actor to end the task.
    static func end(_ token: Token) {
        let id = token.take()
        guard id != .invalid else { return }
        Task { @MainActor in UIApplication.shared.endBackgroundTask(id) }
    }
}
#endif

/// RRNet's `StatsRules` over the shared Kotlin stats rules (shared/…/stats: `Leaderboard`, `RecordLookup`, `Claims`,
/// `PhoneCodes`). Only translation lives here; the synced JSON is parsed once per change (`StatsData.version`).
/// Twin of the player app's (RuneRaidPlayerApp.swift).
final class SharedStatsRules: StatsRules {
    /// One parse of a `StatsData`, immutable once built: `StatsSync` makes it on its queue (`prepare`), the screens read it
    /// on the main thread, and neither ever sees the other half-way.
    private final class Parsed: @unchecked Sendable {
        let version: Int
        let runs: [RunRecord]
        let arena: [ArenaRecord]
        let claims: [ClaimRecord]
        let names: [String: String]
        init(_ data: StatsData) {
            version = data.version
            runs = RecordDocs.shared.runsFromJson(json: data.runs)
            arena = RecordDocs.shared.arenaResultsFromJson(json: data.arena)
            claims = RecordDocs.shared.claimsFromJson(json: data.claims)
            names = Leaderboard.shared.latestNames(runs: runs, arena: arena)
        }
    }
    private let lock = NSLock()
    private var cache: Parsed?

    /// The parse for `data`'s version, made outside the lock (a slow parse never blocks a reader of the older one).
    private func parse(_ data: StatsData) -> Parsed {
        if let c = lock.withLock({ cache }), c.version == data.version { return c }
        let made = Parsed(data)
        lock.withLock { if (cache?.version ?? -1) < made.version { cache = made } }
        return made
    }

    func prepare(_ data: StatsData) { _ = parse(data) }

    func boards(_ data: StatsData, event: String?) -> StatsBoards {
        let p = parse(data)
        let v = Leaderboard.shared.build(runs: p.runs, arena: p.arena, eventName: event)
        func player(_ p: PlayerRank) -> StatsPlayerRow {
            StatsPlayerRow(rank: Int(p.rank), heroKey: "\(p.heroId)@\(p.deviceCode)", name: p.name, classID: p.classId,
                           portraitID: Int(p.portraitId), value: Int(p.value), playedAtMs: p.playedAtMs, tableLabel: p.tableLabel,
                           difficulty: p.difficulty)
        }
        return StatsBoards(
            teams: v.teams.map { b in
                StatsDifficultyBoard(difficulty: b.difficulty, teams: b.teams.map { t in
                    StatsTeamRow(rank: Int(t.rank), names: t.names, score: Int(t.score), playedAtMs: t.playedAtMs,
                                 tableLabel: t.tableLabel, runID: "\(t.hostCode)/\(t.runId)")
                })
            },
            damage: v.damage.map(player), healing: v.healing.map(player),
            arena: v.arena.map { a in
                StatsArenaRow(rank: Int(a.rank), heroKey: "\(a.heroId)@\(a.deviceCode)", name: a.name, classID: a.classId,
                              portraitID: Int(a.portraitId), wins: Int(a.wins), matches: Int(a.matches), winPercent: Int(a.winPercent),
                              lastPlayedAtMs: a.lastPlayedAtMs)
            })
    }

    func lookup(codeHash: String, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return RecordLookup.shared.byCodeHash(codeHash: codeHash, runs: p.runs, arena: p.arena).map { hit($0, p) }
    }

    func search(name: String, fromMs: Int64, toMs: Int64, _ data: StatsData) -> [StatsHit] {
        let p = parse(data)
        return RecordLookup.shared.byName(query: name, fromMs: fromMs, toMs: toMs, runs: p.runs, arena: p.arena).map { hit($0, p) }
    }

    func codeStatus(recordID: String, codeHash: String?, _ data: StatsData) -> StatsCodeStatus {
        let p = parse(data)
        let s = PhoneCodes.shared.status(recordId: recordID, codeHash: codeHash, runs: p.runs, arena: p.arena, claims: p.claims)
        return StatsCodeStatus(registered: s.registered, ranked: s.ranked, claim: Self.state(s.claim.state), hit: s.hit.map { hit($0, p) })
    }

    private static func state(_ s: ClaimState) -> StatsClaimState {
        switch s {
        case .claimed: .claimed
        case .claimedTwice: .claimedTwice
        default: .unclaimed
        }
    }

    private func hit(_ h: LookupHit, _ p: Parsed) -> StatsHit {
        let claim = h.codeHash.map { Claims.shared.status(codeHash: $0, claims: p.claims) }
        let marks = claim?.claims.map { StatsClaimMark(hostCode: $0.hostCode, claimedAtMs: $0.claimedAtMs) } ?? []
        let state = claim.map { Self.state($0.state) } ?? .unclaimed
        if let r = h.run, let row = h.row {
            return StatsHit(kind: .run, recordID: r.runId, codeHash: h.codeHash, playedAtMs: r.endedAtMs, eventName: r.eventName,
                            tableLabel: r.tableLabel, hostCode: r.hostCode,
                            team: r.players.map { p.names[$0.heroId] ?? $0.characterName }, difficulty: r.difficulty, outcome: r.outcome.wire,
                            characterName: p.names[row.heroId] ?? row.characterName, classID: row.classId, portraitID: Int(row.portraitId),
                            score: Int(r.score), damage: Int(row.damage), healing: Int(row.healing), saves: Int(row.saves), hpLeft: 0,
                            opponentName: "", hasBots: r.hasBots, claim: state, claims: marks)
        }
        let a = h.arena!
        let outcome = a.outcome == .win ? "win" : (a.outcome == .lose ? "lose" : "draw")
        return StatsHit(kind: .arena, recordID: a.matchId, codeHash: h.codeHash, playedAtMs: a.playedAtMs, eventName: a.eventName,
                        tableLabel: "", hostCode: "", team: [a.me.characterName, a.opponent.characterName], difficulty: "",
                        outcome: outcome, characterName: p.names[a.me.heroId] ?? a.me.characterName, classID: a.me.classId,
                        portraitID: Int(a.me.portraitId), score: 0, damage: Int(a.damageDealt), healing: 0, saves: 0, hpLeft: Int(a.hpLeft),
                        opponentName: p.names[a.opponent.heroId] ?? a.opponent.characterName, hasBots: a.hasBots, claim: state, claims: marks)
    }
}
