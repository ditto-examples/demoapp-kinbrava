import Foundation
import RRProto
import RRRules

@MainActor
public final class SharedBotEngine: BotEngine {
    private let handle: OpaquePointer
    public init(level: BotLevel, classID: String, seed: Int64 = Int64.random(in: 1...Int64.max)) {
        let skill: Int32 = switch level { case .casual: 1; case .good: 2; case .expert: 3 }
        let json = NativeGame.json
        handle = rr_raid_bot_create(json, Int32(json.utf8.count), skill, classID, seed, 0, 1)!
    }
    deinit { rr_raid_bot_destroy(handle) }

    @discardableResult
    private func step(_ op: rr_raid_bot_op, _ now: Int64 = 0, _ a: Int64 = 0, _ b: Int64 = 0, _ c: Int64 = 0,
                      fields: [Int64] = []) -> [Int64] {
        var count: Int32 = 0
        let ptr = rr_raid_bot_step(handle, Int32(op.rawValue), now, a, b, c, fields, Int32(fields.count), &count)
        precondition(count >= 0, "Unexpected native Raid bot payload")
        return Array(UnsafeBufferPointer(start: ptr, count: Int(count)))
    }
    public func seated(slot: Int) { step(RRB_SEATED, 0, Int64(slot)) }

    public func onMessage(_ bytes: Data, nowMs: Int64) {
        guard let packet = try? RREnvelope(serializedBytes: bytes) else { return }
        switch packet.body {
        case .welcome(let v): step(RRB_WELCOME, nowMs, Int64(v.slot))
        case .joinRefused: step(RRB_REFUSED, nowMs)
        case .phase(let v): step(RRB_PHASE, nowMs, Int64(v.phase.rawValue), Int64(v.roomIndex), Int64(v.difficulty.rawValue))
        case .state(let v): step(RRB_STATE, nowMs, Int64(v.tick), v.enraged ? 1 : 0, fields: Self.snapshot(v))
        case .castResult(let v): step(RRB_ACK, nowMs, Int64(v.castID))
        case .roomResults(let v):
            step(RRB_RESULTS, nowMs, Int64(v.roomIndex), v.lastRoom ? 1 : 0, fields: v.heroes.filter(\.continued).map { Int64($0.slot) })
        case .catchPrompt(let v): step(RRB_CATCH, nowMs, Int64(v.catchID), Int64(v.windowMs))
        default: break
        }
    }
    private static func snapshot(_ v: RRState) -> [Int64] {
        let drops = v.loot.filter { !$0.claimed }.map { Int64($0.lootID) }
        var fields: [Int64] = [-1, Int64(v.yourPowerTenths) * 100, -1, 0, v.interruptReady ? 1 : 0, 0,
            Int64(v.monsters.count), Int64(v.heroes.count), Int64(v.hand.count), Int64(v.belt.count), Int64(drops.count)]
        for (index, m) in v.monsters.enumerated() {
            fields += [Int64(index), m.hpPct > 0 ? 1 : 0, Int64(m.hpPct), Int64(m.glow.rawValue), m.frozen ? 1 : 0,
                       m.poisoned ? 1 : 0, m.marked ? 1 : 0, Int64(m.ability), Int64(m.abilityMs), Int64(m.abilityTarget) - 1,
                       m.boss ? 1 : 0, 0, Int64(m.id), Int64(m.setups.utf8.count)]
            fields += m.setups.utf8.map { Int64($0) }
        }
        for h in v.heroes {
            fields += [Int64(h.slot), Int64(h.hp), Int64(h.maxHp), Int64((h.life == .unspecified ? RRHeroLife.up : h.life).rawValue),
                       h.away ? 1 : 0, h.shielded ? 1 : 0, h.taunting ? 1 : 0, h.guarded ? 1 : 0, Int64(h.regenTicks)]
        }
        fields += v.hand.map(Int64.init)
        fields += v.belt.map(Int64.init)
        fields += drops
        return fields
    }

    public func tick(nowMs: Int64) -> [(ctrl: Bool, bytes: Data)] {
        let values = step(RRB_TICK, nowMs)
        return stride(from: 0, to: values.count, by: 7).map { i in
            var packet = RREnvelope()
            packet.seq = UInt32(truncatingIfNeeded: values[i + 1])
            packet.slot = UInt32(truncatingIfNeeded: values[i + 2])
            let id = UInt32(truncatingIfNeeded: values[i + 3])
            let a = values[i + 4], b = values[i + 5], c = values[i + 6]
            switch values[i] {
            case 0:
                packet.aim.cardID = id
                packet.aim.x = Float(bitPattern: UInt32(truncatingIfNeeded: a))
                packet.aim.y = Float(bitPattern: UInt32(truncatingIfNeeded: b))
            case 1:
                packet.cast.castID = id
                packet.cast.cardID = UInt32(a)
                if b >= 0 { packet.cast.target.monsterIndex = UInt32(b) }
                else if c >= 0 { packet.cast.target.heroSlot = UInt32(c) }
            case 2:
                packet.itemClaim.itemID = id
                packet.itemClaim.tapTimeMs = a
            case 3:
                packet.catchResult.catchID = id
                packet.catchResult.success = a != 0
                packet.catchResult.accuracy = Float(bitPattern: UInt32(truncatingIfNeeded: b))
            case 4: packet.continueRoom.roomIndex = id
            default: preconditionFailure("Unknown Raid bot packet")
            }
            return (values[i] != 0, try! packet.serializedData())
        }
    }

    public var gestures: [BotGestureSnapshot] {
        let values = step(RRB_GESTURES)
        let kinds: [BotGestureSnapshot.Kind] = [.card, .potion, .loot, .catchHeal, .interrupt, .continueRoom]
        return stride(from: 0, to: values.count, by: 10).map { i in
            let monster: Int? = values[i + 3] < 0 ? nil : Int(values[i + 3])
            let hero: Int? = values[i + 4] < 0 ? nil : Int(values[i + 4])
            return BotGestureSnapshot(id: Int(values[i]), kind: kinds[Int(values[i + 1])], wireID: UInt32(values[i + 2]),
                targetMonster: monster, targetHero: hero,
                startMs: values[i + 5], pressMs: values[i + 6], releaseMs: values[i + 7], wobbleSeed: Int(values[i + 8]), hit: values[i + 9] != 0)
        }
    }
}
