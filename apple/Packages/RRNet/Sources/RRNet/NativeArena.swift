import Foundation
import RRRules

private let elements: [RaidElement] = [.physical, .fire, .ice, .holy, .poison, .nature, .shadow]
private func ordinal(_ element: RaidElement?) -> Int32 { element.flatMap(elements.firstIndex).map(Int32.init) ?? -1 }
private func perMille(_ hp: Int, _ maxHp: Int) -> Int { maxHp > 0 ? hp * 1000 / maxHp : 0 }
private func hand(_ read: (UnsafeMutablePointer<Int32>?, Int32) -> Int32) -> [Int32] {
    let size = read(nil, 0)
    var cards = [Int32](repeating: 0, count: Int(size))
    _ = read(&cards, size)
    return cards
}

public final class SharedArenaRules: ArenaRulesProvider {
    public init() {}
    public var matchMs: Int64 { NativeGame.base.arena.matchMs.long }
    public var countdownMs: Int64 { NativeGame.base.arena.countdownMs.long }
    public var rulesVersion: Int { NativeGame.base.version.int }
    public func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules { NativeHero(classID, startMs)! }
    public func makeHero(classID: String, startMs: Int64, drawKey: String) -> ArenaHeroRules {
        NativeHero(classID, startMs, key: drawKey)!
    }
    public func makeWitness(theirClassID: String, drawKey: String) -> ArenaWitnessRules? {
        NativeHero(theirClassID, 0, key: drawKey).map(NativeWitness.init)
    }
    public func makeBot() -> ArenaBotRules? { SharedArenaBot() }
    public func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool {
        NativeGame.query("iConnect", ["myPeerKey": myPeerKey, "theirPeerKey": theirPeerKey]).flag
    }
    public func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome {
        ArenaOutcome(rawValue: NativeGame.query("arenaOutcome", ["myHpPerMille": myHpPerMille, "myKo": myKo,
            "theirHpPerMille": theirHpPerMille, "theirKo": theirKo]).text)!
    }
}
private extension ArenaHitResult {
    init(_ hit: rr_arena_hit) {
        self.init(damage: Int(hit.damage), weakness: hit.weak != 0, knockedOut: hit.knocked_out != 0,
                  blocked: hit.blocked != 0, reflected: Int(hit.reflected))
    }
    var native: rr_arena_hit {
        rr_arena_hit(damage: Int32(clamping: damage), weak: weakness ? 1 : 0, knocked_out: knockedOut ? 1 : 0,
                     blocked: blocked ? 1 : 0, reflected: Int32(clamping: reflected))
    }
}

private final class NativeHero: ArenaHeroRules {
    let handle: OpaquePointer
    init?(_ classID: String, _ start: Int64, key: String? = nil) {
        let json = NativeGame.json
        guard let options = try? JSONEncoder().encode(["drawKey": key ?? classID]),
              let ptr = rr_game_hero(json, Int32(json.utf8.count), classID, start, String(decoding: options, as: UTF8.self)) else { return nil }
        handle = ptr
    }
    deinit { rr_arena_destroy(handle) }
    func seal(nowMs: Int64) { rr_arena_seal(handle, nowMs) }
    func acceptsRegen(cardWireID: UInt32) -> Bool {
        rr_arena_accepts_regen(handle, Int32(bitPattern: cardWireID)) != 0
    }
    func refusal(cardWireID: UInt32, nowMs: Int64) -> String? {
        let reason = String(cString: rr_arena_refusal(handle, Int32(bitPattern: cardWireID), nowMs))
        return reason.isEmpty ? nil : reason
    }
    func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus {
        switch rr_arena_cast(handle, Int32(bitPattern: cardWireID), nowMs, 0) {
        case RR_CAST_OK: .ok
        case RR_CAST_NO_POWER: .noPower
        default: .invalid
        }
    }
    func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult {
        ArenaHitResult(rr_arena_land(handle, Int32(bitPattern: cardWireID), multiplier, nowMs, -1))
    }
    func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64) {
        rr_arena_record_damage(handle, Int32(bitPattern: cardWireID), Int32(clamping: damage), weakness ? 1 : 0, Int32(clamping: reflected), nowMs)
    }
    func voidKnockout() { rr_arena_void_knockout(handle) }
    func testKnockOut(nowMs: Int64) { rr_arena_knockout(handle, nowMs) }
    func voidBlow(damage: Int, weakness: Bool) { rr_arena_void_blow(handle, Int32(clamping: damage), weakness ? 1 : 0) }
    func sendsToOpponent(cardWireID: UInt32) -> Bool { rr_arena_attack(handle, Int32(bitPattern: cardWireID)) != 0 }
    func snapshot(nowMs: Int64) -> ArenaHeroSnapshot {
        let v = rr_arena_snapshot(handle, nowMs)
        return ArenaHeroSnapshot(hp: Int(v.hp), maxHp: Int(v.max_hp), powerMilli: Int(v.power_milli),
            hand: hand { rr_arena_hand(handle, $0, $1) }.map(UInt32.init(bitPattern:)), weakness: elements[Int(v.weakness)],
            glowing: v.glowing != 0, knockedOut: v.hp == 0, hpPerMille: perMille(Int(v.hp), Int(v.max_hp)),
            shielded: v.shielded != 0, reflecting: v.reflecting != 0, poisoned: v.poisoned != 0, marked: v.marked != 0,
            effects: String(cString: rr_arena_effects(handle, nowMs)))
    }
    var damageDealt: Int { Int(rr_arena_damage(handle)) }
    var weaknessHits: Int { Int(rr_arena_weakness_hits(handle)) }
}

private final class NativeWitness: ArenaWitnessRules {
    let shadow: NativeHero
    let handle: OpaquePointer
    init(_ shadow: NativeHero) {
        self.shadow = shadow
        handle = rr_witness_create(shadow.handle)!
    }
    deinit { rr_witness_destroy(handle) }
    func iCast(castID: UInt32, cardWireID: UInt32, multiplier: Float, localMs: Int64) {
        rr_witness_sent(handle, castID, Int32(bitPattern: cardWireID), multiplier, localMs)
    }
    func iAnswered(theirCastID: UInt32, damage: Int, weakness: Bool, reflected: Int, localMs: Int64) {
        rr_witness_answered(handle, theirCastID, rr_arena_hit(damage: Int32(clamping: damage), weak: weakness ? 1 : 0,
            knocked_out: 0, blocked: 0, reflected: Int32(clamping: reflected)), localMs)
    }
    func theyCast(seq: UInt32, atMs: Int64, castID: UInt32, cardWireID: UInt32, localMs: Int64) {
        rr_witness_cast(handle, seq, atMs, castID, Int32(bitPattern: cardWireID), localMs)
    }
    func theyTook(seq: UInt32, atMs: Int64, myCastID: UInt32, claimed: ArenaHitResult, localMs: Int64) -> ArenaHitResult {
        ArenaHitResult(rr_witness_took(handle, seq, atMs, myCastID, claimed.native, localMs))
    }
    func theyRecorded(seq: UInt32, atMs: Int64, theirCastID: UInt32, localMs: Int64) {
        rr_witness_record(handle, seq, atMs, theirCastID, localMs)
    }
    func theirEnd(claim: ArenaEnd, atMs: Int64, logSeq: UInt32, localMs: Int64, matchMinusLocalMs: Int64, clockKnown: Bool) -> ArenaEnd {
        let input = rr_arena_end(stamp: rr_stamp(ms: claim.death?.ms ?? 0, counter: Int32(clamping: claim.death?.counter ?? 0)),
            dead: claim.death == nil ? 0 : 1, hp_per_mille: Int32(clamping: claim.hpPerMille))
        let v = rr_witness_end(handle, logSeq, atMs, input, localMs, matchMinusLocalMs, clockKnown ? 1 : 0)
        return ArenaEnd(death: v.dead == 0 ? nil : Hlc(ms: v.stamp.ms, counter: Int(v.stamp.counter)), hpPerMille: Int(v.hp_per_mille))
    }
    var verified: Bool { rr_witness_verified(handle) != 0 }
    var dispute: String? { rr_witness_dispute(handle).map { String(cString: $0) } }
}

public final class SharedArenaBot: ArenaBotRules, TourneyTargets {
    private let handle: OpaquePointer
    public init(doubles: Bool = false) {
        let json = doubles ? NativeGame.doubles.json : NativeGame.json
        handle = rr_game_arena_bot(json, Int32(json.utf8.count), 5)!
    }
    deinit { rr_bot_destroy(handle) }
    public func pick(hand: [UInt32], powerMilli: Int, hpPerMille: Int, shielded: Bool, opponentGlow: RaidElement?) -> UInt32? {
        let fields: [Int32] = [Int32(hpPerMille), Int32(powerMilli), -1, 0, shielded ? 1 : 0, 0, 1000, 0, ordinal(opponentGlow), 0, 0, 0]
        let id = rr_bot_pick(handle, fields, 2, 0, hand.map(Int32.init(bitPattern:)), Int32(hand.count), 1)
        return id < 0 ? nil : UInt32(id)
    }
    public func cardAim(_ card: Int) -> TourneyCardAim? {
        let aims: [TourneyCardAim] = [.opponent, .partner, .revive, .me, .meOrPartner]
        let i = Int(rr_bot_tap(handle, Int32(clamping: card)))
        return aims.indices.contains(i) ? aims[i] : nil
    }
    private func fields(_ heroes: [Int: TourneyHeroSnapshot]) -> [Int32]? {
        var values: [Int32] = []
        for i in 0..<4 {
            guard let h = heroes[i] else { return nil }
            let glow = h.glowing ? ordinal(RaidElement(rawValue: h.weakness) ?? .physical) : -1
            values += [Int32(perMille(h.hp, h.maxHp)), Int32(h.powerMilli), glow, h.knockedOut ? 1 : 0, h.shielded ? 1 : 0, h.guarded ? 1 : 0]
        }
        return values
    }
    public func botTarget(heroes: [Int: TourneyHeroSnapshot], slot: Int, card: Int) -> Int? {
        guard let fields = fields(heroes) else { return nil }
        let target = rr_bot_target(handle, fields, 4, Int32(clamping: slot), Int32(clamping: card))
        return target < 0 ? nil : Int(target)
    }
    public func teamPick(_ heroes: [Int: TourneyHeroSnapshot], _ slot: Int) -> Int? {
        guard let fields = fields(heroes), let cards = heroes[slot]?.hand else { return nil }
        let id = rr_bot_pick(handle, fields, 4, Int32(clamping: slot), cards.map(Int32.init(clamping:)), Int32(cards.count), 0)
        return id < 0 ? nil : Int(id)
    }
}

public final class SharedTourneyMatchRules: TourneyMatchRules {
    private var room: OpaquePointer?
    private var count = 0
    public init() {}
    deinit { rr_room_destroy(room) }
    public func begin(classIds: [String], botSlots: Set<Int>, startMs: Int64) {
        rr_room_destroy(room)
        let mask = botSlots.filter { (0..<4).contains($0) }.reduce(UInt32(0)) { $0 | (1 << $1) }
        let json = NativeGame.json
        room = rr_game_arena_room(json, Int32(json.utf8.count), RuleValue(classIds).json, startMs, mask)
        count = classIds.count
        if room == nil { AppLog.log("tourney match: invalid native room configuration", level: .error) }
    }
    public func cast(slot: Int, card: Int, target: Int, nowMs: Int64) -> TourneyCastStatus {
        guard let room else { return .invalid }
        switch rr_room_cast(room, Int32(clamping: slot), Int32(clamping: card), Int32(clamping: target), nowMs) {
        case 0: return .ok
        case 1: return .noPower
        case 3: return .noTarget
        case 4: return .knockedDown
        default: return .invalid
        }
    }
    public func tick(nowMs: Int64) { if let room { rr_room_tick(room, nowMs) } }
    public func forfeit(team: Int, nowMs: Int64) { if let room { rr_room_forfeit(room, Int32(clamping: team), nowMs) } }
    public var result: TourneyRoomResult? {
        guard let room else { return nil }
        let r = rr_room_result_of(room)
        guard r.ended != 0 else { return nil }
        let reasons: [TourneyMatchEnd] = [.knockout, .timeHp, .timeDamage, .replay, .forfeit]
        let hp = (0..<count).map {
            let h = rr_room_view(room, Int32($0), r.at)
            return perMille(Int(h.hp), Int(h.max_hp))
        }
        return TourneyRoomResult(winnerTeam: r.winner < 0 ? nil : Int(r.winner), how: reasons[Int(r.reason)-1], hpPerMille: hp,
                                 damageDealt: (0..<count).map { Int(rr_room_damage(room, Int32($0))) }, endedAtMs: r.at)
    }
    public func view(slot: Int, nowMs: Int64) -> TourneyRoomSnapshot {
        guard let room else { return TourneyRoomSnapshot(heroes: [], remainingMs: 0, result: nil) }
        let heroes = (0..<count).map { i in
            let h = rr_room_view(room, Int32(i), nowMs)
            let own = slot == i
            let sharedPower = own || (count == 4 && slot >= 0 && (slot ^ 1) == i)
            var snapshot = TourneyHeroSnapshot(hp: Int(h.hp), maxHp: Int(h.max_hp), powerMilli: sharedPower ? Int(h.power_milli) : 0,
                hand: own ? hand { rr_room_hand(room, Int32(i), $0, $1) }.map(Int.init) : [],
                weakness: elements[Int(h.weakness)].rawValue, glowing: h.glowing != 0, knockedOut: h.hp == 0,
                shielded: h.shielded != 0, reflecting: h.reflecting != 0, poisoned: h.poisoned != 0, marked: h.marked != 0,
                guarded: rr_room_guarded(room, Int32(i)) != 0, effects: String(cString: rr_room_effects(room, Int32(i), nowMs)))
            snapshot.blockedCards = snapshot.hand.filter { rr_room_accepts_regen(room, Int32(i), Int32($0)) == 0 }
            return snapshot
        }
        return TourneyRoomSnapshot(heroes: heroes, remainingMs: rr_room_remaining(room), result: result,
            teamPerMille: [Int(rr_room_team_share(room, 0)), Int(rr_room_team_share(room, 1))])
    }
    public func drainEvents() -> [TourneyRoomEvent] {
        guard let room else { return [] }
        var events: [TourneyRoomEvent] = []
        var e = rr_room_event()
        while rr_room_event_next(room, &e) != 0 {
            let event: TourneyRoomEvent
            switch e.kind {
            case 1: event = .hit(casterSlot: Int(e.caster), targetSlot: Int(e.target), aimedSlot: Int(e.aimed), card: Int(e.card),
                damage: Int(e.damage), weakness: e.weak != 0, blocked: e.blocked != 0, reflected: Int(e.reflected), knockedOut: e.knocked_out != 0)
            case 2: event = .assist(TourneyWatchAssist(caster: Int(e.caster), target: Int(e.target), card: Int(e.card), healed: Int(e.healed),
                power: Int(e.power), revived: e.revived != 0, shielded: e.shielded != 0, guarded: e.guarded != 0))
            case 3: event = .poison(slot: Int(e.target), damage: Int(e.damage))
            case 4: event = .selfCast(slot: Int(e.caster), card: Int(e.card))
            case 5: event = .knockedOut(slot: Int(e.target), atMs: e.at)
            case 6: event = .finished(result!)
            default: preconditionFailure("Unexpected native Arena event")
            }
            events.append(event)
        }
        return events
    }
}
