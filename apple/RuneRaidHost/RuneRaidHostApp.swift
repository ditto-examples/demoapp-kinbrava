import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidHostApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var table = TableHost(rules: SharedRaidRules())

    var body: some Scene {
        WindowGroup {
            HostLobbyView(table: table, bootstrap: dittoBootstrap)
                .task {
                    print("[RuneRaid] \(RuneRaidRules.shared.banner())")
                    DebugSnapshots.startIfRequested()
                    dittoBootstrap.setHost(table: table.joinCode) // presence metadata: the mesh graph's HOST node
                    await dittoBootstrap.start()
                    await table.start(ditto: dittoBootstrap.ditto)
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
            case let l as RaidEvent.LootDropped:
                return .lootDropped(lootID: Int(l.lootId), itemWireID: UInt32(l.itemWireId))
            case let l as RaidEvent.LootClaimed:
                return .lootClaimed(lootID: Int(l.lootId), itemWireID: UInt32(l.itemWireId), playerID: l.playerId)
            case let r as RaidEvent.RoomCleared:
                return .roomCleared(roomIndex: Int(r.roomIndex), clean: r.clean, points: Int(r.points))
            default:
                return nil
            }
        }
    }

    func snapshot(nowMs: Int64) -> RaidSnapshot {
        let v = room.view(nowMs: nowMs)
        let monsters = v.monsters.map { m in
            RaidMonsterSnapshot(index: Int(m.index), wireID: UInt32(m.wireId), name: m.name, elite: m.tier != .grunt,
                                hp: Int(m.hp), maxHp: Int(m.maxHp), hpPercent: Int(m.hpPercent),
                                weakness: RaidElement(kotlinName: m.weakness.name) ?? .physical,
                                glowing: m.glowing, frozen: m.frozen, poisoned: m.poisoned, marked: m.marked)
        }
        let players = v.players.map { p in
            RaidPlayerSnapshot(id: p.id, classID: p.classId, powerMilli: Int(p.powerMilli), hand: p.hand.map { UInt32($0.intValue) },
                               hp: Int(p.hp), maxHp: Int(p.maxHp), downMs: Int(p.downMs), blocking: p.blocking, dodging: p.dodging,
                               guardedBy: p.guardedBy, taunting: p.taunting)
        }
        let loot = v.loot.map { RaidLootSnapshot(lootID: Int($0.lootId), itemWireID: UInt32($0.itemWireId), name: $0.name, claimedBy: $0.claimedBy) }
        return RaidSnapshot(roomIndex: Int(v.roomIndex), kind: RaidRoomKind(kotlinName: v.kind.name), wing: v.wing, monsters: monsters,
                            cleared: v.cleared, players: players, loot: loot, score: Int(v.score), combos: Int(v.combos),
                            knockdowns: Int(v.knockdowns))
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
                         summary: CardText.shared.summary(card: c), targetHint: CardText.shared.targetHint(card: c))
            },
            classes: balance.classes.map { RaidClass(id: $0.id, name: $0.name, powerName: $0.powerName, role: $0.role) },
            monsterNames: Dictionary(uniqueKeysWithValues: balance.monsters.map { (UInt32($0.wireId), $0.name) }),
            lootNames: Dictionary(uniqueKeysWithValues: balance.loot.map { (UInt32($0.wireId), $0.name) }),
            powerMax: Int(balance.power.max),
            refillPerSecond: Int(balance.power.refillPerSecond),
            healWindowMs: Int(balance.heal.windowMs)
        )
    }
}
