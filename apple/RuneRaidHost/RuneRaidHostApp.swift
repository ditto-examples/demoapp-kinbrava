import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidHostApp: App {
    @State private var dittoBootstrap: DittoBootstrap
    @State private var table: TableHost
    /// The PvP Tournament registration (mode, OPEN / REMOVE / CANCEL, relaunch, `RR_TOURNEY` / `RR_TOURNEY_BOTS`).
    @State private var tournament: TournamentHost
    /// Removes records played only by bots: System Configuration's row and the `RR_REMOVE_BOT_RECORDS` switch.
    @State private var botCleanup: BotRecordsCleanup
    /// The launch work (Ditto, the table, RR_HOST_BOTS, the launch switches) runs once per process.
    @State private var launch = LaunchOnce()
    @Environment(\.scenePhase) private var scenePhase

    #if os(macOS)
    private static let willTerminate = NSApplication.willTerminateNotification
    #else
    private static let willTerminate = UIApplication.willTerminateNotification
    #endif

    init() {
        let bootstrap = DittoBootstrap()
        let table = TableHost(rules: SharedRaidRules())
        _dittoBootstrap = State(initialValue: bootstrap)
        _table = State(initialValue: table)
        // Phase 4: the host plays each match through the shared MatchRun (one per match), with the tournament's countdown.
        _tournament = State(initialValue: TournamentHost(
            bootstrap: bootstrap, table: table, rules: SharedTourneyHostRules(), makeRoom: { SharedTourneyMatchRules() },
            countdownMs: Balance.companion.default_.forTournament().arena.countdownMs))
        _botCleanup = State(initialValue: BotRecordsCleanup(bootstrap: bootstrap))
    }

    var body: some Scene {
        #if os(macOS)
        // One window on the Mac: a second one (File → New Window, or a restored session) opened a second Ditto on the
        // locked store and seated RR_HOST_BOTS again. With a single `Window` there is no New Window, a restore brings
        // back only it, and a launch always shows it (hardware run 2). `launch` below also keeps the launch work to once.
        Window("Kinbrava Mesh Host", id: "main") { content }
            .defaultLaunchBehavior(.presented)
        #else
        WindowGroup { content }
        #endif
    }

    /// The host's one view, with its launch work (run once per process: `launch`).
    private var content: some View {
        HostLobbyView(table: table, bootstrap: dittoBootstrap, tournament: tournament, botRecords: BotRecordsRemoval(
            status: botCleanup.status,
            count: { [botCleanup] in
                await botCleanup.botOnlyRecordCounts().map { BotRecordsFound(raids: $0.raids, arenaMatches: $0.arenaMatches, token: $0) }
            },
            remove: { [botCleanup] found in
                guard let token = found.token as? BotRecordsCleanup.BotOnlyFound else {
                    botCleanup.status.result = "The list to remove could not be read. Open the row again."
                    return
                }
                _ = await botCleanup.performRemoval(token)
            }))
            .launchSplash() // Kinbrava Mesh / Powered by Ditto, each cold launch (RR_SPLASH=0 skips)
            .pixelText() // Pixelify Sans without its "fi"/"fl" ligatures, which read as an "A" (PixelFont)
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
                // Once per process, however many windows appear (LaunchOnce).
                guard launch.claim() else { return }
                // Game sound: the saved SOUND settings (and RR_SOUND / RR_MUSIC / RR_SFX) first, then the player.
                // RR_SOUND_LOG=1 logs every command (os_log category "sound").
                SoundPlayer.shared.log = ProcessInfo.processInfo.environment["RR_SOUND_LOG"] == "1"
                SoundPlayer.shared.apply(table.settings.effective.sound)
                SoundPlayer.shared.start()
                AppLog.log("\(RuneRaidRules.shared.banner())")
                DebugSnapshots.startIfRequested()
                dittoBootstrap.setHost(table: table.joinCode) // presence metadata: the mesh graph's HOST node
                dittoBootstrap.status.installStatsRules(SharedStatsRules()) // leaderboard and claims (shared Kotlin rules)
                await dittoBootstrap.start()
                // Host bots: the shared Kotlin bot plays empty seats (names from balance.json bots.names).
                table.botFactory = { level, classID in SharedBotEngine(level: level, classID: classID) }
                table.botNames = (Balance.companion.default_.bots?.names ?? []).map { $0 }
                await table.start(ditto: dittoBootstrap.ditto)
                // PvP Tournament: re-adopt an open registration, then RR_TOURNEY=1v1|2v2 and RR_TOURNEY_BOTS (test runs).
                // RR_HOST_BOTS=warrior:good,cleric:expert (test runs): host bots, seated once a registration saved by the
                // last launch is resolved without re-adopting it (at once when nothing is saved), before RR_TOURNEY (fix6 P3).
                let hostBots = HostBotSpec.parse(ProcessInfo.processInfo.environment["RR_HOST_BOTS"])
                tournament.applyLaunchSwitches(seatHostBots: hostBots.isEmpty ? nil : {
                    for spec in hostBots {
                        table.addBot(classID: spec.classID, level: spec.level.flatMap(BotLevel.init(rawValue:)) ?? .good)
                    }
                })
                // RR_TOUR=1: start the transport tour at launch (unattended demos, test runs).
                if ProcessInfo.processInfo.environment["RR_TOUR"] == "1" { table.setTour(true, bootstrap: dittoBootstrap) }
                // RR_REMOVE_BOT_RECORDS=list|1 (lab clean-up, this launch only): list or remove the bot-only records once per process.
                if let mode = ProcessInfo.processInfo.environment["RR_REMOVE_BOT_RECORDS"] { await botCleanup.runLaunchSwitch(mode) }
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
                         revive: c.revive, healCatch: c.healCatch,
                         // The effects' self-card pick (DuelFxInput.selfCast, Kotlin DuelFxInput.selfCast).
                         shields: c.blockMs > 0 || c.dodgeMs > 0 || c.guardMs > 0 || c.tauntMs > 0,
                         selfHealPct: Int(c.selfHealPct + c.soloHealPct + c.partyHealPct), siphon: c.siphon)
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

/// The host's "remove bot-only records" (docs/superpowers/specs/2026-11-26-bot-records-cleanup-design.md): the shared
/// Kotlin rule `BotOnlyRules` picks the records from the stats this host holds (the leaderboard's parse), and
/// `StatsSync.removeRecords` deletes exactly those ids mesh-wide. Two steps, so the set the user confirms is the set
/// deleted: `botOnlyRecordCounts()` runs the rule once and returns a `BotOnlyFound` (counts to show, ids inside);
/// `removeBotOnlyRecords(_:)` deletes exactly that value's ids and never runs the rule again, so a record that syncs in
/// while the dialog is open is never removed unseen. Host only; System Configuration and the lab switch call it.
@MainActor
final class BotRecordsCleanup {
    private let bootstrap: DittoBootstrap

    init(bootstrap: DittoBootstrap) { self.bootstrap = bootstrap }

    /// The last result and whether a removal runs. Owned here (not by the sheet) so it survives the sheet closing.
    let status = BotRecordsStatus()

    /// `RR_REMOVE_BOT_RECORDS`: the records from the mesh get this long to arrive before the switch counts.
    static let settleSeconds: UInt64 = 20
    /// Give up waiting for Ditto and the stats rules after this long.
    static let readySeconds = 60
    /// The switch acts once per process: a second Mac window (Cmd-N) runs the same `.task` and must not run it again.
    private static var launchSwitchStarted = false

    /// What the rule found at one moment. Only `botOnlyRecordCounts()` makes one (the ids are private to this file), so
    /// a removal can only ever delete ids that came from the rule and were shown as these counts.
    struct BotOnlyFound: Sendable {
        /// Raids (`runs` documents) to remove.
        var raids: Int { ids.raids }
        /// Arena matches (two `arenaResults` each) to remove.
        var arenaMatches: Int { ids.arenaMatches }
        var isEmpty: Bool { ids.isEmpty }
        fileprivate let ids: Stats.RemovalSet
        /// One recognisable line per record (dry run, developer log).
        fileprivate let lines: [String]
    }

    /// Runs the rule now. nil until Ditto and the stats rules are running.
    func botOnlyRecordCounts() async -> BotOnlyFound? {
        guard bootstrap.stats != nil, let rules = bootstrap.status.statsRules as? SharedStatsRules else { return nil }
        let data = bootstrap.status.statsData // one snapshot: the lines describe exactly the picked records
        let found = rules.botOnly(data)
        let ids = Stats.RemovalSet(runs: found.runIds.map { Stats.RunID(hostCode: $0.hostCode, runId: $0.runId) },
                                   arenaResults: found.arenaIds.map { Stats.ArenaResultID(matchId: $0.matchId, heroId: $0.heroId) })
        AppLog.log("stats: bot-only records found: \(ids.raids) raids, \(ids.arenaMatches) Arena matches "
            + "(\(ids.runs.count) runs, \(ids.arenaResults.count) arenaResults documents)")
        return BotOnlyFound(ids: ids, lines: rules.botOnlyLines(found, data))
    }

    /// Removes `found` and keeps the outcome in `status` (the row reads it, also after the sheet was closed and reopened).
    func performRemoval(_ found: BotOnlyFound) async -> Stats.RemovalReport {
        guard !status.running else { return Stats.RemovalReport(failure: "A removal is already running") }
        status.running = true
        status.result = nil
        let report = await removeBotOnlyRecords(found)
        status.result = BotRecordsText.result(report)
        status.running = false
        return report
    }

    /// `RR_REMOVE_BOT_RECORDS=list|1` (host, this launch, once per process, never saved): waits for Ditto and the stats
    /// rules, gives the mesh `settleSeconds` to deliver records, counts, then `list` logs what would be removed and removes
    /// nothing, `1` removes. Every outcome writes a `stats: RR_REMOVE_BOT_RECORDS` line.
    func runLaunchSwitch(_ mode: String) async {
        guard mode == "1" || mode == "list" else {
            AppLog.log("stats: \(BotRecordsText.unknownSwitch(mode))", level: .error)
            return
        }
        guard !Self.launchSwitchStarted else { return }
        Self.launchSwitchStarted = true
        let tag = "stats: RR_REMOVE_BOT_RECORDS=\(mode)"
        func cancelled() { AppLog.log("\(tag): cancelled, nothing removed", level: .error) }
        var ready = false
        for _ in 0..<Self.readySeconds {
            if await botOnlyRecordCounts() != nil { ready = true; break }
            do { try await Task.sleep(nanoseconds: 1_000_000_000) } catch { return cancelled() }
        }
        guard ready else { AppLog.log("\(tag): not ready (Ditto or the stats rules never started in \(Self.readySeconds) s); nothing removed", level: .error); return }
        do { try await Task.sleep(nanoseconds: Self.settleSeconds * 1_000_000_000) } catch { return cancelled() }
        if Task.isCancelled { return cancelled() }
        guard let found = await botOnlyRecordCounts() else {
            AppLog.log("\(tag): not ready (the count was unavailable after the \(Self.settleSeconds) s wait); nothing removed", level: .error)
            return
        }
        if Task.isCancelled { return cancelled() }
        if mode == "list" {
            AppLog.log("\(tag): \(BotRecordsText.dryRunCounts(raids: found.raids, arenaMatches: found.arenaMatches))")
            for line in found.lines { AppLog.log("\(tag): \(line)") }
            return
        }
        guard !found.isEmpty else { AppLog.log("\(tag): found 0 raids, 0 Arena matches; removed nothing"); return }
        let report = await performRemoval(found)
        AppLog.log("\(tag): found \(found.raids) raids, \(found.arenaMatches) Arena matches; "
            + "removed \(report.raids) raids, \(report.arenaMatches)\(BotRecordsText.arenaCountIsApproximate(report) ? " (approximate)" : "") Arena matches"
            + (report.failure.map { "; failure: \($0)" } ?? ""),
            level: report.failure == nil ? .info : .error)
    }

    /// Deletes exactly `found`'s ids (the confirmed set) and reports what Ditto removed: `raids`, `arenaMatches`, and
    /// `failure` when a delete failed (the raids may still be removed then: "removed N raids; the Arena records failed,
    /// run it again"). Empty: no statement, (0, 0). Pressed twice with the same value: the second removes nothing.
    func removeBotOnlyRecords(_ found: BotOnlyFound) async -> Stats.RemovalReport {
        guard let stats = bootstrap.stats else {
            return Stats.RemovalReport(failure: "Ditto isn't running yet")
        }
        return await stats.removeRecords(found.ids)
    }
}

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

    /// The records played only by bots in `data` (shared rule `BotOnlyRules`), from the same parse the leaderboard reads.
    func botOnly(_ data: StatsData) -> BotOnlyRecords {
        let p = parse(data)
        return BotOnlyRules.shared.find(runs: p.runs, arena: p.arena)
    }

    /// One recognisable line per record `found` names (dry run), from the same parse as `botOnly` for the same data.
    func botOnlyLines(_ found: BotOnlyRecords, _ data: StatsData) -> [String] {
        let p = parse(data)
        var lines: [String] = []
        for id in found.runIds {
            guard let r = p.runs.first(where: { $0.hostCode == id.hostCode && $0.runId == id.runId }) else { continue }
            lines.append(BotRecordsText.raidLine(hostCode: r.hostCode, runId: r.runId, startedAtMs: r.startedAtMs, eventName: r.eventName,
                                                 tableLabel: r.tableLabel, difficulty: r.difficulty,
                                                 players: r.players.map { (name: $0.characterName, isBot: $0.isBot) }))
        }
        var seen = Set<String>()
        for id in found.arenaIds where seen.insert(id.matchId).inserted {
            let recs = p.arena.filter { $0.matchId == id.matchId }
            guard let first = recs.first else { continue }
            lines.append(BotRecordsText.arenaLine(matchId: id.matchId, heroNames: recs.map { $0.me.characterName },
                                                  playedAtMs: first.playedAtMs, eventName: first.eventName))
        }
        return lines
    }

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

/// RRNet's `TourneyHostRules` over the shared Kotlin registration rule (shared/…/tournament: `TourneyDocs`,
/// `Registration`). Only translation lives here: the synced JSON is parsed once per change (`TourneyData.version`), and
/// a document the shared reader rejects is skipped and logged once (`tourney: skipped <collection> <_id>`, as the
/// Kotlin `TournamentSync` does on Android).
final class SharedTourneyHostRules: TourneyHostRules {
    /// One parse of a `TourneyData`, immutable once built.
    private final class Parsed: @unchecked Sendable {
        let version: Int
        let tournaments: [TourneyDoc]
        let entries: [TourneyEntryDoc]
        init(version: Int, tournaments: [TourneyDoc], entries: [TourneyEntryDoc]) {
            self.version = version; self.tournaments = tournaments; self.entries = entries
        }
    }
    private let balance = Balance.companion.default_
    private let lock = NSLock()
    private var cache: Parsed?
    /// "<collection> <_id>" of every document already logged as skipped.
    private var skipped = Set<String>()

    var rulesVersion: Int { Int(balance.version) }

    func board(_ data: TourneyData, tournamentID: String) -> TourneyHostBoard? {
        let p = parse(data)
        guard let t = p.tournaments.first(where: { $0.tournamentId == tournamentID }) else { return nil }
        let b = Registration.shared.board(v: Registration.shared.view(t: t, entries: p.entries), balance: balance)
        return TourneyHostBoard(
            title: b.title, countLine: b.countLine, teamsLine: b.teamsLine, solosLine: b.solosLine, steps: b.steps,
            rows: b.rows.map { r in
                TourneyHostRow(id: r.playerId, name: r.name, classID: r.classId, portraitID: Int(r.portraitId), bot: r.bot,
                               teamLine: r.teamLine, overLimit: r.overLimit, className: r.className,
                               teamID: r.teamId, teamName: r.teamName)
            },
            canStart: b.canStart, startLine: b.startLine)
    }

    // MARK: Phase 3 (shared `Ladder`)

    func ladder(_ data: TourneyData, tournamentID: String) -> TourneyHostLadder? {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let l = Ladder.shared.host(t: t, text: Registration.shared.phoneText) else { return nil }
        return TourneyHostLadder(
            title: l.title, nextLine: l.nextLine, championName: l.championName,
            rounds: l.rounds.map { r in
                TourneyLadderRound(title: r.title, matches: r.matches.map { m in
                    TourneyLadderMatch(id: m.id, a: m.a, b: m.b, winner: m.winner.map { $0 == .a ? .a : .b }, next: m.next, mine: m.mine, live: m.live, tag: m.tag,
                                       line: m.line, sideA: m.sideA, sideB: m.sideB)
                })
            })
    }

    func hostRows(_ data: TourneyData, tournamentID: String) -> [TourneyHostRow] {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }) else { return [] }
        return Ladder.shared.hostRows(t: t, balance: balance).map { r in
            TourneyHostRow(id: r.playerId, name: r.name, classID: r.classId, portraitID: Int(r.portraitId), bot: r.bot,
                           teamLine: r.teamLine, overLimit: r.overLimit, className: r.className,
                           teamID: r.teamId, teamName: r.teamName)
        }
    }

    func stage(_ data: TourneyData, tournamentID: String) -> Tourney.Status? {
        parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }).flatMap { Tourney.Status(rawValue: $0.status.wire) }
    }

    func freeze(_ data: TourneyData, tournamentID: String) -> Tourney.Start? {
        let p = parse(data)
        guard let t = p.tournaments.first(where: { $0.tournamentId == tournamentID }),
              let b = Ladder.shared.freeze(v: Registration.shared.view(t: t, entries: p.entries), balance: balance) else { return nil }
        let entrants = b.entrants.values.sorted { $0.playerId < $1.playerId }.map { e in
            Tourney.Entrant(playerId: e.playerId, heroId: e.heroId, name: e.name, heroClass: e.heroClass, portraitId: Int(e.portraitId),
                            deviceCode: e.deviceCode, bot: e.bot)
        }
        // 1v1 writes no `teams` map: a team is its player (globals ruling).
        let teams = t.format == .oneVOne ? [] : b.teams.values.sorted { $0.id < $1.id }.map { team in
            Tourney.Team(id: team.id, members: team.members, name: team.name)
        }
        let matches = b.matches.compactMap(Self.match)
        guard matches.count == b.matches.count else { return nil }
        return Tourney.Start(entrants: entrants, teams: teams, matches: matches)
    }

    func testAdvance(_ data: TourneyData, tournamentID: String, count: Int, botsWin: Bool) -> Tourney.Result? {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let change = Ladder.shared.testAdvance(t: t, count: Int32(clamping: count), botsWin: botsWin) else { return nil }
        return Self.result(change)
    }

    // MARK: Phase 4 (shared `Match`)

    /// The bracket of `tournamentID` as the shared rule reads it back (`Ladder.bracketOf`); nil before START or when it
    /// can't be read whole.
    private func bracket(_ data: TourneyData, _ tournamentID: String) -> TourneyBracket? {
        parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }).flatMap { Ladder.shared.bracketOf(t: $0) }
    }

    /// A `LadderChange` as the Swift write twin, as `testAdvance`; nil when any match carries a word this build doesn't know.
    /// Phase 6: `reopen` (PLAY AGAIN on the final) is carried over, so `Tourney.resultDocument` writes `champion: null` and
    /// `status: "running"`.
    private static func result(_ change: LadderChange?) -> Tourney.Result? {
        guard let change else { return nil }
        let matches = change.matches.compactMap(Self.match)
        guard matches.count == change.matches.count else { return nil }
        return Tourney.Result(matches: matches, champion: change.champion, reopen: change.reopen)
    }

    func activeMatch(_ data: TourneyData, tournamentID: String) -> TourneyActiveMatch? {
        guard let b = bracket(data, tournamentID), let m = RRShared.Match.shared.current(t: b) else { return nil }
        return TourneyActiveMatch(matchId: m.id, live: m.status == RRShared.MatchStatus.live)
    }

    func matchSeats(_ data: TourneyData, tournamentID: String, matchID: String) -> [TourneyMatchSeat]? {
        guard let b = bracket(data, tournamentID), let seats = RRShared.Match.shared.seats(t: b, matchId: matchID) else { return nil }
        return seats.map {
            TourneyMatchSeat(slot: Int($0.slot), playerId: $0.playerId, name: $0.name, heroClass: $0.heroClass,
                             portraitId: Int($0.portraitId) ?? 0, bot: $0.bot, team: Int($0.team))
        }
    }

    func stageSeed(_ data: TourneyData, tournamentID: String, matchID: String) -> Int? {
        bracket(data, tournamentID).map { Int(RRShared.Match.shared.stageSeed(t: $0, matchId: matchID)) }
    }

    func role(_ data: TourneyData, tournamentID: String, playerID: String) -> TourneyMatchRole {
        guard let b = bracket(data, tournamentID),
              let f = RRShared.Match.shared.role(t: b, playerId: playerID) as? MatchRole.Fighter else { return .none }
        return .fighter(matchId: f.matchId, slot: Int(f.slot))
    }

    func canWatch(_ data: TourneyData, tournamentID: String, playerID: String) -> Bool {
        bracket(data, tournamentID).map { RRShared.Match.shared.canWatch(t: $0, playerId: playerID) } ?? false
    }

    func watchLine(_ hit: TourneyWatchHit, casterName: String, targetName: String, cardName: String, aimedName: String?) -> String {
        if let a = hit.assist {
            // Phase 7: a partner card's line.
            let w = WatchAssist(caster: Int32(clamping: a.caster), target: Int32(clamping: a.target), card: Int32(clamping: a.card),
                                healed: Int32(clamping: a.healed), power: Int32(clamping: a.power), revived: a.revived,
                                shielded: a.shielded, guarded: a.guarded)
            return Watch.shared.assistLine(a: w, casterName: casterName, targetName: targetName, cardName: cardName, text: Watch.shared.text)
        }
        let h = WatchHit(caster: Int32(clamping: hit.caster), target: Int32(clamping: hit.target), card: Int32(clamping: hit.card),
                         damage: Int32(clamping: hit.damage), weakness: hit.weakness, blocked: hit.blocked, reflected: hit.reflected,
                         knockedOut: hit.knockedOut, poison: hit.poison, selfCast: hit.selfCast,
                         aimed: hit.aimed.map { KotlinInt(int: Int32(clamping: $0)) })
        // Phase 7: a hit a Guard Ally took names the hero it covered.
        return Watch.shared.hitLine(hit: h, casterName: casterName, targetName: targetName, cardName: cardName, text: Watch.shared.text,
                                    aimedName: aimedName)
    }

    func teamName(_ names: [String]) -> String { TeamName.shared.of(names: names) }

    func matchNumber(_ matchID: String) -> Int? { Ladder.shared.matchNumber(matchId: matchID).map { $0.intValue } }

    func championsLine(_ data: TourneyData, tournamentID: String) -> String? {
        parse(data).tournaments.first(where: { $0.tournamentId == tournamentID })
            .flatMap { Ladder.shared.championsLine(t: $0, text: Registration.shared.hostText) }
    }

    func call(_ data: TourneyData, tournamentID: String) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap { Self.result(RRShared.Match.shared.call(t: $0)) }
    }

    func goLive(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap { Self.result(RRShared.Match.shared.goLive(t: $0, matchId: matchID)) }
    }

    func replay(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap { Self.result(RRShared.Match.shared.replay(t: $0, matchId: matchID)) }
    }

    func played(_ data: TourneyData, tournamentID: String, matchID: String, winnerTeam: Int) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap {
            Self.result(RRShared.Match.shared.played(t: $0, matchId: matchID, winnerTeam: Int32(clamping: winnerTeam)))
        }
    }

    func relaunch(_ data: TourneyData, tournamentID: String) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap { Self.result(RRShared.Match.shared.relaunch(t: $0)) }
    }

    func matchPanel(_ data: TourneyData, tournamentID: String, seats: [TourneySeatState], live: TourneyMatchLive?,
                    lastMatchID: String?, restarted: Bool, saving: TourneySavingState?) -> TourneyHostMatchPanel? {
        guard let b = bracket(data, tournamentID) else { return nil }
        // Phase 6: the engine's state of each seat (ready, connected, the no-show clock) as the shared `SeatState`.
        let states = seats.map {
            SeatState(playerId: $0.playerId, ready: $0.ready, connected: $0.connected,
                      noShowMsLeft: $0.noShowMsLeft.map { KotlinLong(value: $0) }, waitedMs: $0.waitedMs.map { KotlinLong(value: $0) })
        }
        let savingState: SavingState? = switch saving {
        case .saving: .saving
        case .stillSaving: .stillSaving
        case nil: nil
        }
        guard let p = RRShared.Match.shared.host(t: b, seats: states, live: live.map(Self.kotlin), text: Registration.shared.hostText,
                                                 lastMatchId: lastMatchID, restarted: restarted, saving: savingState)
        else { return nil }
        let button: TourneyHostMatchButton? = p.button.flatMap { b in
            b == HostMatchButton.nextMatch ? .nextMatch
                : b == HostMatchButton.startMatch ? .startMatch
                : b == HostMatchButton.startMatchWaiting ? .startMatchWaiting : nil
        }
        return TourneyHostMatchPanel(
            title: p.title, seatLines: p.seatLines, button: button, statusLine: p.statusLine,
            forfeit: p.forfeit.map {
                TourneyForfeitOffer(team: Int($0.team), label: $0.label, title: $0.title, message: $0.message, highlighted: $0.highlighted)
            },
            restart: p.restart, changeResult: p.changeResult, locked: p.locked)
    }

    // MARK: Phase 6 (shared `Match`: FORFEIT, RESTART MATCH, CHANGE RESULT)

    func forfeit(_ data: TourneyData, tournamentID: String, matchID: String, loserTeam: Int) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap {
            Self.result(RRShared.Match.shared.forfeit(t: $0, matchId: matchID, loserTeam: Int32(clamping: loserTeam)))
        }
    }

    func bracketMatch(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Match? {
        bracket(data, tournamentID)?.matches.first { $0.id == matchID }.flatMap(Self.match)
    }

    func restart(_ data: TourneyData, tournamentID: String, matchID: String) -> Tourney.Result? {
        bracket(data, tournamentID).flatMap { Self.result(RRShared.Match.shared.restart(t: $0, matchId: matchID)) }
    }

    func correct(_ data: TourneyData, tournamentID: String, matchID: String, team: Int?, how: Tourney.MatchEnd) -> Tourney.Result? {
        let end: MatchEnd = how == .forfeit ? .forfeit : .played
        return bracket(data, tournamentID).flatMap {
            Self.result(RRShared.Match.shared.correct(t: $0, matchId: matchID,
                                                     team: team.map { KotlinInt(int: Int32(clamping: $0)) }, how: end))
        }
    }

    func correctionSheet(_ data: TourneyData, tournamentID: String, matchID: String) -> TourneyCorrectionSheet? {
        guard let b = bracket(data, tournamentID),
              let sheet = RRShared.Match.shared.correctionSheet(t: b, matchId: matchID, text: Registration.shared.hostText) else { return nil }
        return TourneyCorrectionSheet(title: sheet.title, options: sheet.options.map {
            TourneyCorrectionOption(team: $0.team?.intValue, label: $0.label, confirmTitle: $0.confirmTitle,
                                    confirmMessage: $0.confirmMessage, current: $0.current)
        })
    }

    func resumeCard(_ data: TourneyData, tournamentID: String) -> TourneyResumeCard? {
        guard let b = bracket(data, tournamentID),
              let card = Ladder.shared.resumeCard(t: b, text: Registration.shared.hostText) else { return nil }
        return TourneyResumeCard(title: card.title, line: card.line, next: card.next)
    }

    /// The host engine's match as the shared rule's `MatchLive`.
    private static func kotlin(_ l: TourneyMatchLive) -> MatchLive {
        let outcome = l.outcome.map { o in
            let how: ArenaRoomEnd = switch o.how {
            case .knockout: .knockout
            case .timeHp: .timeHp
            case .timeDamage: .timeDamage
            case .replay: .replay
            case .forfeit: .forfeit
            }
            return ArenaRoomResult(winnerTeam: o.winnerTeam.map { KotlinInt(int: Int32(clamping: $0)) }, how: how,
                                   hpPerMille: o.hpPerMille.map { KotlinInt(int: Int32(clamping: $0)) },
                                   damageDealt: o.damageDealt.map { KotlinInt(int: Int32(clamping: $0)) }, endedAtMs: o.endedAtMs)
        }
        // Phase 7 Task 4: the room's own team shares (sum of HP over sum of max HP) for the live line; none known: null.
        return MatchLive(msLeft: l.msLeft, hpPerMille: l.hpPerMille.map { KotlinInt(int: Int32(clamping: $0)) }, countdown: l.countdown,
                         outcome: outcome,
                         teamPerMille: l.teamPerMille.isEmpty ? nil : l.teamPerMille.map { KotlinInt(int: Int32(clamping: $0)) })
    }

    /// A Kotlin `BracketMatch` as the Swift write twin; nil only for a wire word this build doesn't know.
    private static func match(_ m: BracketMatch) -> Tourney.Match? {
        guard let status = Tourney.MatchStatus(rawValue: m.status.wire) else { return nil }
        var how: Tourney.MatchEnd?
        if let h = m.how {
            guard let known = Tourney.MatchEnd(rawValue: h.wire) else { return nil }
            how = known
        }
        return Tourney.Match(id: m.id, round: Int(m.round), index: Int(m.index), teamA: m.teamA, teamB: m.teamB, status: status,
                             winner: m.winner, how: how, feedsMatch: m.feedsMatch)
    }

    func tournament(_ data: TourneyData, tournamentID: String) -> Tourney.TournamentDoc? {
        guard let t = parse(data).tournaments.first(where: { $0.tournamentId == tournamentID }),
              let format = Tourney.Format(rawValue: TourneyDocs.shared.formatWire(f: t.format)),
              let status = Tourney.Status(rawValue: t.status.wire) else { return nil }
        return Tourney.TournamentDoc(
            tournamentId: t.tournamentId, hostPeerKey: t.hostPeerKey, hostName: t.hostName, format: format, status: status,
            rules: t.rules?.intValue, protocol: t.protocol?.intValue, eventName: t.eventName, tableLabel: t.tableLabel,
            seed: t.seed, createdAtMs: t.createdAtMs, updatedAtMs: t.updatedAtMs)
    }

    let hostText: TourneyHostText = {
        let x = Registration.shared.hostText
        return TourneyHostText(
            modeRaid: x.modeRaid, modeTournament: x.modeTournament, format: x.format, oneVOne: x.oneVOne, twoVTwo: x.twoVTwo,
            open: x.open, opening: x.opening, entrants: x.entrants, bot: x.bot,
            remove: x.remove, removeMessage: x.removeMessage, removeConfirm: x.removeConfirm, removeKeep: x.removeKeep,
            cancel: x.cancel, cancelTitle: x.cancelTitle, cancelMessage: x.cancelMessage, cancelConfirm: x.cancelConfirm,
            cancelKeep: x.cancelKeep, cancelling: x.cancelling, cancelFailed: x.cancelFailed,
            idleTitle: x.idleTitle, idleLine: x.idleLine, raidPaused: x.raidPaused,
            openFailed: x.openFailed, openNoSync: x.openNoSync, raidStarting: x.raidStarting,
            start: x.start, startTitle: x.startTitle, startMessage: x.startMessage, startConfirm: x.startConfirm,
            startKeep: x.startKeep, starting: x.starting, startFailed: x.startFailed, startLocked: x.startLocked,
            notFullAnyMore: x.notFullAnyMore, ladder: x.ladder, champion: x.champion, championTbd: x.championTbd,
            cancelRunningMessage: x.cancelRunningMessage, newTournament: x.newTournament,
            nextMatch: x.nextMatch, startMatch: x.startMatch,
            startingIn: x.startingIn, boothWins: x.boothWins, replayLine: x.replayLine,
            forfeitConfirm: x.forfeitConfirm, forfeitKeep: x.forfeitKeep,
            restart: x.restart, restartTitle: x.restartTitle, restartMessage: x.restartMessage,
            restartConfirm: x.restartConfirm, restartKeep: x.restartKeep,
            saving: x.saving, stillSaving: x.stillSaving, winsByForfeit: x.winsByForfeit,
            changeResult: x.changeResult, changeConfirm: x.changeConfirm, changeKeep: x.changeKeep,
            resumeTitle: x.resumeTitle, resume: x.resume, resuming: x.resuming,
            won: Registration.shared.phoneText.won, against: Registration.shared.phoneText.against,
            teamWins: x.teamWins, teamWinsByForfeit: x.teamWinsByForfeit,
            pingNotLinked: x.pingNotLinked, pingBluetooth: x.pingBluetooth, pingBusy: x.pingBusy, pingBot: x.pingBot,
            pingLegend: x.pingLegend, watchingStrip: x.watchingStrip, waitingForPartner: x.waitingForPartner,
            championsTitle: x.championsTitle, championsLine: x.championsLine, matchTitle: x.matchTitle,
            bracketWin: x.bracketWin, championTitle: x.championTitle)
    }()

    func launchLine(_ state: TournamentHost.LaunchState) -> String? {
        Registration.shared.hostLaunchLine(state: Self.shared(state))
    }

    func modeLockLine(registrationOpen: Bool, raidTableInUse: Bool, inRaid: Bool, launch: TournamentHost.LaunchState,
                      tournamentRunning: Bool) -> String? {
        Registration.shared.modeLockLine(registrationOpen: registrationOpen, raidTableInUse: raidTableInUse, inRaid: inRaid,
                                         launch: Self.shared(launch), tournamentRunning: tournamentRunning)
    }

    func openLockLine(raidTableInUse: Bool, syncRunning: Bool) -> String? {
        Registration.shared.openLockLine(raidTableInUse: raidTableInUse, syncRunning: syncRunning)
    }

    func removeTitle(_ name: String) -> String { Registration.shared.removeTitle(name: name) }

    /// One case each way (Kotlin `HostLaunchState`).
    private static func shared(_ state: TournamentHost.LaunchState) -> HostLaunchState {
        switch state {
        case .ready: .ready
        case .waitingForDocuments: .waitingForDocuments
        case .cancellingSaved: .cancellingSaved
        case .heldRaidTableInUse: .heldRaidTableInUse
        case .heldCancelFailed: .heldCancelFailed
        case .heldNoSync: .heldNoSync
        }
    }

    func newTeamCodes(_ data: TourneyData, tournamentID: String, count: Int, seed: Int64) -> [String] {
        let p = parse(data)
        guard let t = p.tournaments.first(where: { $0.tournamentId == tournamentID }) else { return [] }
        return Registration.shared.doNewTeamCodes(v: Registration.shared.view(t: t, entries: p.entries), entries: p.entries,
                                                  count: Int32(clamping: count), seed: seed)
    }

    /// The parse for `data`'s version, made outside the lock.
    private func parse(_ data: TourneyData) -> Parsed {
        if let c = lock.withLock({ cache }), c.version == data.version { return c }
        let made = Parsed(
            version: data.version,
            tournaments: read(data.tournaments, collection: Tourney.Collections.tournaments) { TourneyDocs.shared.tournamentFromJson(json: $0) },
            entries: read(data.entries, collection: Tourney.Collections.entries) { TourneyDocs.shared.entryFromJson(json: $0) })
        lock.withLock { if (cache?.version ?? -1) < made.version { cache = made } }
        return made
    }

    private func read<T>(_ json: [String], collection: String, _ reader: (String) -> T?) -> [T] {
        json.compactMap { doc in
            if let parsed = reader(doc) { return parsed }
            let id = TourneyDocs.shared.idForLog(json: doc)
            if lock.withLock({ skipped.insert("\(collection) \(id)").inserted }) {
                AppLog.log("tourney: skipped \(collection) \(id)", level: .warning)
            }
            return nil
        }
    }
}

/// RRNet's `TourneyMatchRules` over the shared Kotlin `MatchRun` (shared/…/tournament/MatchRun.kt), as `SharedRaidRules`
/// wraps `RaidRoom`: one per played match, built at `begin` (the countdown's end). Only translation lives here.
final class SharedTourneyMatchRules: TourneyMatchRules {
    private let balance = Balance.companion.default_
    private var run: MatchRun?

    func begin(classIds: [String], botSlots: Set<Int>, startMs: Int64) {
        do {
            run = try MatchRun(balance: balance, classIds: classIds,
                               botSlots: Set(botSlots.map { KotlinInt(int: Int32(clamping: $0)) }), startMs: startMs)
        } catch {
            AppLog.log("tourney match: the room could not be built for \(classIds): \(error)", level: .error)
        }
    }

    func cast(slot: Int, card: Int, target: Int, nowMs: Int64) -> TourneyCastStatus {
        guard let run else { return .invalid }
        let s = run.cast(slot: Int32(clamping: slot), cardWireId: Int32(clamping: card), targetSlot: Int32(clamping: target), nowMs: nowMs)
        switch s {
        case .ok: return .ok
        case .noPower: return .noPower
        case .noTarget: return .noTarget
        case .knockedDown: return .knockedDown
        default: return .invalid
        }
    }

    func tick(nowMs: Int64) { run?.tick(nowMs: nowMs) }

    func view(slot: Int, nowMs: Int64) -> TourneyRoomSnapshot {
        guard let run else { return TourneyRoomSnapshot(heroes: [], remainingMs: 0, result: nil) }
        let v = slot < 0 ? run.spectatorView(nowMs: nowMs) : run.view(slot: Int32(clamping: slot), nowMs: nowMs)
        return TourneyRoomSnapshot(
            heroes: v.heroes.map { h in
                TourneyHeroSnapshot(hp: Int(h.hp), maxHp: Int(h.maxHp), powerMilli: Int(h.powerMilli), hand: h.hand.map { $0.intValue },
                                    weakness: h.weakness.name.lowercased(), glowing: h.glowing, knockedOut: h.knockedOut,
                                    shielded: h.shielded, reflecting: h.reflecting, poisoned: h.poisoned, marked: h.marked,
                                    guarded: h.guarded)
            },
            remainingMs: v.remainingMs, result: v.result.map(Self.result),
            teamPerMille: [Int(run.teamShare(team: 0)), Int(run.teamShare(team: 1))])
    }

    func drainEvents() -> [TourneyRoomEvent] {
        guard let run else { return [] }
        return run.drainEvents().compactMap { e -> TourneyRoomEvent? in
            switch e {
            case let x as ArenaRoomEvent.SelfCast: .selfCast(slot: Int(x.slot), card: Int(x.cardWireId))
            case let x as ArenaRoomEvent.Hit:
                .hit(casterSlot: Int(x.casterSlot), targetSlot: Int(x.targetSlot), aimedSlot: Int(x.aimedSlot), card: Int(x.cardWireId),
                     damage: Int(x.damage), weakness: x.weakness, blocked: x.blocked, reflected: Int(x.reflected), knockedOut: x.knockedOut)
            case let x as ArenaRoomEvent.Assist:
                .assist(TourneyWatchAssist(caster: Int(x.casterSlot), target: Int(x.targetSlot), card: Int(x.cardWireId),
                                           healed: Int(x.healed), power: Int(x.power), revived: x.revived, shielded: x.shielded,
                                           guarded: x.guarded))
            case let x as ArenaRoomEvent.Poison: .poison(slot: Int(x.slot), damage: Int(x.damage))
            case let x as ArenaRoomEvent.KnockedOut: .knockedOut(slot: Int(x.slot), atMs: x.atMs)
            case let x as ArenaRoomEvent.Finished: .finished(Self.result(x.result))
            default: nil
            }
        }
    }

    var result: TourneyRoomResult? { run?.result.map(Self.result) }

    func forfeit(team: Int, nowMs: Int64) { run?.forfeitTeam(team: Int32(clamping: team), nowMs: nowMs) }

    private static func result(_ r: ArenaRoomResult) -> TourneyRoomResult {
        let how: TourneyMatchEnd = switch r.how {
        case .knockout: .knockout
        case .timeHp: .timeHp
        case .timeDamage: .timeDamage
        case .replay: .replay
        default: .forfeit
        }
        return TourneyRoomResult(winnerTeam: r.winnerTeam.map { $0.intValue }, how: how, hpPerMille: r.hpPerMille.map { $0.intValue },
                                 damageDealt: r.damageDealt.map { $0.intValue }, endedAtMs: r.endedAtMs)
    }
}
