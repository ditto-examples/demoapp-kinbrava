import Foundation
import RRRules

public final class SharedRaidRules: RaidRules {
    private let room: OpaquePointer
    public let catalog = SharedGame.catalog
    public init(seed: Int64 = Int64(Date().timeIntervalSince1970)) {
        let json = NativeGame.json
        room = rr_raid_create(json, Int32(json.utf8.count), seed)!
    }
    deinit { rr_raid_destroy(room) }

    @discardableResult
    private func call(_ op: String, _ fields: [String: Any] = [:]) -> RuleValue {
        var q = fields
        q["op"] = op
        return nativeResponse(q, call: { rr_raid_command(self.room, $0, $1) }, free: rr_raid_free)
    }
    private var state: RuleValue { call("properties") }
    public var started: Bool { state.started.flag }
    public var difficulty: RaidDifficulty {
        get { RaidDifficulty(rawValue: state.difficulty.text)! }
        set { call("setDifficulty", ["difficulty": newValue.rawValue]) }
    }
    public func setAway(id: String, away: Bool, nowMs: Int64) { call("setAway", ["id": id, "away": away, "nowMs": nowMs]) }
    public func vote(id: String, difficulty: RaidDifficulty) { call("vote", ["id": id, "difficulty": difficulty.rawValue]) }
    public func setHostDifficulty(_ difficulty: RaidDifficulty?) { call("setHostDifficulty", ["pick": difficulty?.rawValue as Any]) }
    public var lockedDifficulty: RaidDifficulty? { state.lockedDifficulty.string.flatMap(RaidDifficulty.init(rawValue:)) }
    public var pendingHostDifficulty: RaidDifficulty?? {
        state.pendingHostDifficulty.optional.map { $0.pick.string.flatMap(RaidDifficulty.init(rawValue:)) }
    }
    public func reset(nowMs: Int64) { call("reset", ["nowMs": nowMs]) }
    public func requestDittoOffice() -> Bool { call("requestDittoOffice").flag }
    public func clearDittoOffice() -> Bool { call("clearDittoOffice").flag }
    public var specialRun: String? { let s = state; return s.dittoOffice.flag ? s.runLabel.text : nil }
    public func end() { call("end") }
    public func continueRoom(id: String, roomIndex: Int, nowMs: Int64) -> Bool {
        call("continueRoom", ["id": id, "roomIndex": roomIndex, "nowMs": nowMs]).flag
    }
    public func hostContinue(nowMs: Int64) -> Bool { call("hostContinue", ["nowMs": nowMs]).flag }
    public func results(nowMs: Int64) -> RaidResultsSnapshot? {
        guard let r = call("results", ["nowMs": nowMs]).optional else { return nil }
        func stats(_ x: RuleValue) -> RaidHeroStats { RaidHeroStats(damage: x.damage.int, healing: x.healing.int, saves: x.saves.int) }
        return RaidResultsSnapshot(roomIndex: r.roomIndex.int, kind: RaidRoomKind(kotlinName: r.kind.text), wing: r.wing.text,
            roomCount: r.roomCount.int, roomPoints: r.roomPoints.int, score: r.score.int, roomMs: r.roomMs.int, runMs: r.runMs.int,
            combos: r.combos.int, runCombos: r.runCombos.int, heroes: r.heroes.list.map {
                RaidHeroResultSnapshot(id: $0.id.text, classID: $0.classId.text, room: stats($0.room), run: stats($0.run),
                                       continued: $0.continued.flag, away: $0.away.flag)
            }, ready: r.ready.int, needed: r.needed.int, msLeft: r.msLeft.int, lastRoom: r.lastRoom.flag)
    }
    public func runRecord(runID: String, startedAtMs: Int64, endedAtMs: Int64, hostCode: String, tableLabel: String,
                          eventName: String?, seats: [RunSeatInput], nowMs: Int64) -> Stats.RunRecord? {
        let rows: [[String: Any]] = seats.map { ["playerId": $0.playerID, "heroId": $0.heroID, "deviceCode": $0.deviceCode,
            "characterName": $0.characterName, "portraitId": $0.portraitID, "isBot": $0.isBot, "codeHash": $0.codeHash as Any] }
        guard let doc = call("runRecord", ["document": true, "seats": rows, "runId": runID, "hostCode": hostCode,
            "startedAtMs": startedAtMs, "endedAtMs": endedAtMs, "eventName": eventName as Any, "tableLabel": tableLabel]).optional else { return nil }
        return Stats.RunRecord(document: doc.object)
    }
    public func abilityDamage(abilityWireID: UInt32, targetMaxHp: Int) -> Int {
        call("abilityDamage", ["abilityWireId": abilityWireID, "targetMaxHp": targetMaxHp]).int
    }

    private func hit(_ a: RuleValue) -> RaidHit {
        RaidHit(monsterIndex: a.monsterIndex.int, targetID: a.targetId.text, damage: a.damage.int, blocked: a.blocked.flag,
                dodged: a.dodged.flag, guardID: a.guardId.string, knockedDown: a.knockedDown.flag)
    }

    private func telegraph(_ t: RuleValue) -> RaidTelegraphSnapshot {
        RaidTelegraphSnapshot(abilityWireID: t.abilityWireId.uint, targetID: t.targetId.string, startMs: t.startMs.long, landsAtMs: t.landsAtMs.long)
    }

    public func addPlayer(id: String, classID: String, nowMs: Int64) -> Bool {
        call("addPlayer", ["id": id, "classId": classID, "nowMs": nowMs]).flag
    }
    public func removePlayer(id: String) { call("removePlayer", ["id": id]) }
    public func startRoom(nowMs: Int64) { call("startRoom", ["nowMs": nowMs]) }
    public func tick(nowMs: Int64) -> Bool { call("tick", ["nowMs": nowMs]).flag }

    public func cast(playerID: String, cardWireID: UInt32, monsterIndex: Int, targetPlayerID: String?, nowMs: Int64) -> RaidCastOutcome {
        let r = call("cast", ["id": playerID, "cardWireId": cardWireID, "monsterIndex": monsterIndex,
                              "targetPlayerId": targetPlayerID as Any, "nowMs": nowMs])
        let status: RaidCastStatus = switch r.status.text {
        case "OK": .ok
        case "NO_POWER": .noPower
        case "NO_TARGET": .noTarget
        case "KNOCKED_DOWN": .knockedDown
        default: .invalid
        }
        return RaidCastOutcome(status: status, cardWireID: cardWireID, damage: r.damage.number?.intValue ?? 0,
            weakness: r.weaknessHit.flag, combo: r.combo.flag, shattered: r.shattered.flag, froze: r.froze.flag, killed: r.killed.flag,
            combos: (r.combos.raw as? [String] ?? []).compactMap(RaidCombo.init(kotlinName:)), kills: r.kills.number?.intValue ?? 0,
            monsterIndex: r.monsterIndex.number?.intValue ?? -1, targetPlayerID: r.targetPlayerId.string, catchID: r.catchId.number?.intValue ?? 0)
    }
    public func catchResult(playerID: String, catchID: Int, success: Bool, accuracy: Float, nowMs: Int64) -> Int? {
        let score: Any = accuracy.isFinite ? NSNumber(value: accuracy) : NSNull()
        return call("catchResult", ["id": playerID, "catchId": catchID, "success": success, "accuracy": score, "nowMs": nowMs]).number?.intValue
    }
    public func claimLoot(playerID: String, lootID: Int, nowMs: Int64) -> Bool {
        call("claimLoot", ["id": playerID, "lootId": lootID, "nowMs": nowMs]).flag
    }

    public func drainEvents() -> [RaidHostEvent] {
        call("drainEvents").list.compactMap { e -> RaidHostEvent? in
            switch e.type.text {
            case "MonsterAttack":
                let a = e
                return .monsterAttack(monsterIndex: a.monsterIndex.int, targetID: a.targetId.text, damage: a.damage.int,
                                      blocked: a.blocked.flag, dodged: a.dodged.flag, guardID: a.guardId.string, knockedDown: a.knockedDown.flag)
            case "PoisonTick":
                let p = e
                return .poisonTick(monsterIndex: p.monsterIndex.int, damage: p.damage.int, killed: p.killed.flag)
            case "Splash":
                let s = e
                return .splash(byID: s.byId.text, damage: s.damage.int, kills: s.kills.int)
            case "CatchPrompt":
                let c = e
                return .catchPrompt(catchID: c.catchId.int, fromID: c.fromId.text, toID: c.toId.text, windowMs: c.windowMs.int)
            case "Healed":
                let h = e
                let q: RaidCatchQuality? = switch h.quality.string {
                case "PERFECT": .perfect
                case "CAUGHT": .caught
                case "MISSED": .missed
                default: nil
                }
                return .healed(fromID: h.fromId.text, toID: h.toId.text, amount: h.amount.int, quality: q)
            case "HeroDown":
                let d = e
                return .heroDown(id: d.id.text)
            case "HeroUp":
                let u = e
                return .heroUp(id: u.id.text, revivedBy: u.revivedBy.string)
            case "HeroDied":
                let d = e
                return .heroDied(id: d.id.text)
            case "ItemUsed":
                let i = e
                return .itemUsed(byID: i.byId.text, toID: i.toId.text, itemWireID: i.itemWireId.uint)
            case "RaidLost":
                let l = e
                return .raidLost(roomIndex: l.roomIndex.int, score: l.score.int)
            case "LootDropped":
                let l = e
                return .lootDropped(lootID: l.lootId.int, itemWireID: l.itemWireId.uint)
            case "LootClaimed":
                let l = e
                return .lootClaimed(lootID: l.lootId.int, itemWireID: l.itemWireId.uint, playerID: l.playerId.text)
            case "RoomCleared":
                let r = e
                return .roomCleared(roomIndex: r.roomIndex.int, clean: r.clean.flag, points: r.points.int)
            case "AbilityTelegraph":
                let t = e
                return .abilityTelegraph(monsterIndex: t.telegraph.monsterIndex.int, telegraph: telegraph(t.telegraph))
            case "AbilityLanded":
                let l = e
                return .abilityLanded(monsterIndex: l.monsterIndex.int, abilityWireID: l.abilityWireId.uint, hits: l.hits.list.map(hit))
            case "AbilityInterrupted":
                let i = e
                return .abilityInterrupted(monsterIndex: i.monsterIndex.int, abilityWireID: i.abilityWireId.uint, byID: i.byId.text)
            case "Enraged":
                let e = e
                return .enraged(roomIndex: e.roomIndex.int)
            case "RaidWon":
                let w = e
                return .raidWon(score: w.score.int)
            case "ResultsUpdated":
                let r = e
                return .resultsUpdated(roomIndex: r.roomIndex.int)
            case "RoomStarted":
                let r = e
                return .roomStarted(roomIndex: r.roomIndex.int, kind: r.kind.text, wing: r.wing.text, runStart: r.runStart.flag)
            case "MonsterDied":
                let d = e
                return .monsterDied(monsterIndex: d.monsterIndex.int, byID: d.byId.text, cause: d.cause.text)
            case "CastLanded":
                let c = e
                return .castLanded(byID: c.byId.text, cardWireID: c.cardWireId.uint, element: c.element.text, attack: c.attack.flag,
                                   weakness: c.weaknessHit.flag, kills: c.kills.int, heal: c.heal.flag)
            case "MonsterRecovered":
                let r = e
                return .monsterRecovered(monsterIndex: r.monsterIndex.int, abilityWireID: r.abilityWireId.uint,
                                         amount: r.amount.int, hp: r.hp.int)
            case "PhaseTwo":
                let p = e
                return .phaseTwo(monsterIndex: p.monsterIndex.int)
            default:
                return nil
            }
        }
    }

    public func snapshot(nowMs: Int64) -> RaidSnapshot {
        let v = call("view", ["nowMs": nowMs])
        let monsters = v.monsters.list.map { m in
            RaidMonsterSnapshot(index: m.index.int, wireID: m.wireId.uint, name: m.name.text, elite: m.tier.string == "elite",
                                hp: m.hp.int, maxHp: m.maxHp.int, hpPercent: NativeGame.query("hpPercent", ["hp": m.hp.int, "maxHp": m.maxHp.int]).int,
                                weakness: RaidElement(kotlinName: m.weakness.text) ?? .physical,
                                glowing: m.glowing.flag, frozen: m.frozen.flag, poisoned: m.poisoned.flag, marked: m.marked.flag, setups: m.setups.text,
                                boss: m.boss.flag, telegraph: m.telegraph.optional.map(telegraph))
        }
        let players = v.players.list.map { p in
            RaidPlayerSnapshot(id: p.id.text, classID: p.classId.text, powerMilli: p.powerMilli.int, hand: p.hand.list.map { $0.uint },
                               hp: p.hp.int, maxHp: p.maxHp.int, downMs: p.downMs.int, blocking: p.blocking.flag, dodging: p.dodging.flag,
                               guardedBy: p.guardedBy.string, regenTicks: p.regenTicks.int, ward: p.ward.int, taunting: p.taunting.flag,
                               life: p.life.string == "DEAD" ? .dead : (p.life.string == "UNCONSCIOUS" ? .unconscious : .up),
                               reviveWindowMs: p.reviveWindowMs.int, away: p.away.flag, shieldMs: p.shieldMs.int,
                               belt: p.belt.list.map { $0.uint }, lastHitBy: p.lastHitBy.int,
                               vote: p.vote.string.flatMap(RaidDifficulty.init(rawValue:)),
                               interruptReady: p.interruptReady.flag)
        }
        let loot = v.loot.list.map { RaidLootSnapshot(lootID: $0.lootId.int, itemWireID: $0.itemWireId.uint, name: $0.name.text, claimedBy: $0.claimedBy.string) }
        return RaidSnapshot(roomIndex: v.roomIndex.int, kind: RaidRoomKind(kotlinName: v.kind.text), wing: v.wing.text, monsters: monsters,
                            cleared: v.cleared.flag, players: players, loot: loot, score: v.score.int, combos: v.combos.int,
                            knockdowns: v.knockdowns.int, lost: v.lost.flag, roomMsLeft: v.roomMsLeft.int, enraged: v.enraged.flag,
                            won: v.won.flag, roomCount: v.roomCount.int)
    }
}
