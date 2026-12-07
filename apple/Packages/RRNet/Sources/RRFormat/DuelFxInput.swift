import Foundation

/// One raw input for the duel's hit effects, named by hero slot: the shared module `cpp/fx` (`rrfx::Input`, through
/// `FxEngine`) maps it to the effects, so no effect word or number is typed here. In the Arena (1v1, no slots on the wire) my
/// slot is 0 and the opponent's 1; in a tournament match the slots are the wire's. `label` is the card's catalog name,
/// `element` its element's lowercase name ("" for none), `cardID` its wire id (the renderer finds the card a bolt leaves
/// from by it). `aimed`: the tournament's `aimed_slot`, -1 when absent (never equal to `target`). `reflected`: the Arena's
/// number, in the tournament 1 = yes. Newest last, at most `max`, numbered by `seq`.
/// Kotlin twin: android/core `DuelFxInput` (the same fields and rules, the same test vectors).
public struct DuelFxInput: Equatable, Sendable {
    /// `knockOut`: a knockout no hit reported (the Arena's state edge past `ArenaKoLatch`), the K.O. alone.
    public enum Source: Sendable, Equatable { case arenaCast, arenaHit, selfCast, noPower, tourneyHit, tourneyAssist, knockOut }

    /// What a card cast on its caster does, from the card's stats (`selfCast`).
    public enum SelfEffect: Sendable, Equatable { case cast, heal, shield }

    public var seq: Int64
    public var source: Source
    public var caster: Int
    public var target: Int
    public var aimed: Int
    public var cardID: UInt32
    public var label: String
    public var element: String
    public var amount: Int
    public var weakness: Bool
    public var blocked: Bool
    public var knockedOut: Bool
    public var poison: Bool
    public var siphon: Bool
    public var reflected: Int
    public var selfEffect: SelfEffect
    public var healed: Int
    public var power: Int
    public var revived: Bool
    public var shielded: Bool
    public var guarded: Bool

    public init(seq: Int64, source: Source, caster: Int, target: Int, aimed: Int = -1, cardID: UInt32 = 0, label: String = "",
                element: String = "", amount: Int = 0, weakness: Bool = false, blocked: Bool = false, knockedOut: Bool = false,
                poison: Bool = false, siphon: Bool = false, reflected: Int = 0, selfEffect: SelfEffect = .cast, healed: Int = 0,
                power: Int = 0, revived: Bool = false, shielded: Bool = false, guarded: Bool = false) {
        self.seq = seq; self.source = source; self.caster = caster; self.target = target; self.aimed = aimed; self.cardID = cardID
        self.label = label; self.element = element; self.amount = amount; self.weakness = weakness; self.blocked = blocked
        self.knockedOut = knockedOut; self.poison = poison; self.siphon = siphon; self.reflected = reflected
        self.selfEffect = selfEffect; self.healed = healed; self.power = power; self.revived = revived; self.shielded = shielded
        self.guarded = guarded
    }

    /// The inputs a duel keeps (newest last).
    public static let max = 32

    /// A tournament hit or partner card as the match client core keeps it (`fxHits`, in fight and watch mode). A card the
    /// caster cast on itself is a `.selfCast` (its name pops, as the module's tournament self cast does).
    public static func from(_ hit: TourneyWatchHit, name: (UInt32) -> String?, element: (UInt32) -> String?) -> DuelFxInput {
        let card = UInt32(clamping: hit.card)
        let label = name(card) ?? ""
        let elementName = element(card) ?? ""
        if let a = hit.assist {
            return DuelFxInput(seq: Int64(hit.seq), source: .tourneyAssist, caster: a.caster, target: a.target, cardID: UInt32(clamping: a.card),
                               label: label, element: elementName, healed: a.healed, power: a.power, revived: a.revived,
                               shielded: a.shielded, guarded: a.guarded)
        }
        // The module's contract: never aimed == target for an unguarded hit.
        let aimed = hit.aimed.flatMap { $0 >= 0 && $0 != hit.target ? $0 : nil } ?? -1
        return DuelFxInput(seq: Int64(hit.seq), source: hit.selfCast && !hit.poison ? .selfCast : .tourneyHit, caster: hit.caster,
                           target: hit.target, aimed: aimed, cardID: card, label: label, element: elementName, amount: hit.damage,
                           weakness: hit.weakness, blocked: hit.blocked, knockedOut: hit.knockedOut, poison: hit.poison,
                           reflected: hit.reflected ? 1 : 0)
    }

    /// A card `caster` cast on itself, with what it does from its stats (the replay controller's pick): a block, dodge,
    /// guard or taunt is a `.shield`; a heal is a `.heal` of its percentage of `maxHp` (at least 1); anything else a `.cast`.
    public static func selfCast(seq: Int64, caster: Int, card: DuelFxCard, maxHp: Int) -> DuelFxInput {
        let effect: SelfEffect = card.shields ? .shield : (card.selfHealPct > 0 ? .heal : .cast)
        return DuelFxInput(seq: seq, source: .selfCast, caster: caster, target: caster, cardID: card.id, label: card.name,
                           element: card.element, amount: effect == .heal ? selfHealAmount(card, maxHp: maxHp) : 0, selfEffect: effect)
    }

    /// A self heal's HP: the card's percentage of `maxHp`, at least 1.
    public static func selfHealAmount(_ card: DuelFxCard, maxHp: Int) -> Int { Swift.max(1, maxHp * card.selfHealPct / 100) }

    /// `list` with `inputs` appended, keeping the newest `max`.
    public static func append(_ list: [DuelFxInput], _ inputs: [DuelFxInput]) -> [DuelFxInput] {
        let all = list + inputs
        return all.count > max ? Array(all.suffix(max)) : all
    }

    /// A tournament duel's inputs: the core's `fxHits`, and (fighting only) my cast the host refused for want of power as
    /// `.noPower` at the refusal's own seq (the core numbers both in one order), sorted by seq, the newest `max`.
    /// Kotlin twin: `CocosDuelAdapter.fxInputs`.
    public static func tourney(hits: [TourneyWatchHit], castFeedback: TourneyClientFeedback?, watching: Bool, mySlot: Int?,
                               name: (UInt32) -> String?, element: (UInt32) -> String?) -> [DuelFxInput] {
        let inputs = hits.map { from($0, name: name, element: element) }
        guard !watching, let me = mySlot, let refusal = castFeedback, refusal.kind == .refused(.noPower) else { return inputs }
        let card = UInt32(clamping: refusal.card)
        let noPower = DuelFxInput(seq: Int64(refusal.seq), source: .noPower, caster: me, target: me, cardID: card,
                                  label: name(card) ?? "", element: element(card) ?? "")
        return Array((inputs + [noPower]).sorted { $0.seq < $1.seq }.suffix(max))
    }
}

/// What the effects need of a card (RRNet's `RaidCard.fx` makes one from the catalog): its wire id, name, element's
/// lowercase name ("" for none), whether it shields its caster (a block, dodge, guard or taunt), its heal percentage on the
/// caster (self + solo + party), and whether it siphons.
public struct DuelFxCard: Equatable, Sendable {
    public var id: UInt32
    public var name: String
    public var element: String
    public var shields: Bool
    public var selfHealPct: Int
    public var siphon: Bool
    public init(id: UInt32, name: String, element: String, shields: Bool, selfHealPct: Int, siphon: Bool) {
        self.id = id; self.name = name; self.element = element; self.shields = shields; self.selfHealPct = selfHealPct
        self.siphon = siphon
    }
}

/// The Arena's effect inputs: `ArenaClient` appends them to its `fxInputs` at my cast, at an incoming cast, at the report
/// of my hit, at my self card and the opponent's (their ArenaNote), at NO_POWER and at a knockout no input reported
/// (`ArenaKoLatch.edge`). My slot is 0, the opponent's 1. Numbers every input in order.
/// Kotlin twin: android/core `ArenaFx`.
public struct ArenaFx: Sendable {
    /// The Arena's slots (no slots on its wire).
    public static let me = 0
    public static let opponent = 1

    private var nextSeq: Int64 = 1

    public init() {}

    private mutating func seq() -> Int64 { defer { nextSeq += 1 }; return nextSeq }

    /// My card cast at the opponent: the bolt leaves now.
    public mutating func myCast(_ list: [DuelFxInput], card: DuelFxCard) -> [DuelFxInput] {
        DuelFxInput.append(list, [DuelFxInput(seq: seq(), source: .arenaCast, caster: Self.me, target: Self.opponent, cardID: card.id,
                                              label: card.name, element: card.element)])
    }

    /// What my cast did, as the opponent's phone reports it (`card` nil: a cast this phone no longer knows).
    public mutating func myHit(_ list: [DuelFxInput], card: DuelFxCard?, damage: Int, weakness: Bool, blocked: Bool, knockedOut: Bool,
                               reflected: Int) -> [DuelFxInput] {
        DuelFxInput.append(list, [hit(Self.me, Self.opponent, card, damage, weakness, blocked, knockedOut, reflected)])
    }

    /// The opponent's card at me, and what it did here, at once.
    public mutating func theirCast(_ list: [DuelFxInput], card: DuelFxCard?, damage: Int, weakness: Bool, blocked: Bool,
                                   knockedOut: Bool, reflected: Int) -> [DuelFxInput] {
        let cast = DuelFxInput(seq: seq(), source: .arenaCast, caster: Self.opponent, target: Self.me, cardID: card?.id ?? 0,
                               label: card?.name ?? "", element: card?.element ?? "")
        return DuelFxInput.append(list, [cast, hit(Self.opponent, Self.me, card, damage, weakness, blocked, knockedOut, reflected)])
    }

    /// A card I cast on myself (`DuelFxInput.selfCast`).
    public mutating func selfCast(_ list: [DuelFxInput], card: DuelFxCard, maxHp: Int) -> [DuelFxInput] {
        DuelFxInput.append(list, [DuelFxInput.selfCast(seq: seq(), caster: Self.me, card: card, maxHp: maxHp)])
    }

    /// A card the opponent cast on themselves (their ArenaNote), on their `maxHp`.
    public mutating func theirSelfCast(_ list: [DuelFxInput], card: DuelFxCard, maxHp: Int) -> [DuelFxInput] {
        DuelFxInput.append(list, [DuelFxInput.selfCast(seq: seq(), caster: Self.opponent, card: card, maxHp: maxHp)])
    }

    /// `slot` knocked out with no input that said so: the K.O. alone, from the other hero.
    public mutating func knockOut(_ list: [DuelFxInput], slot: Int) -> [DuelFxInput] {
        DuelFxInput.append(list, [DuelFxInput(seq: seq(), source: .knockOut, caster: slot == Self.me ? Self.opponent : Self.me,
                                              target: slot)])
    }

    /// A card I couldn't afford.
    public mutating func noPower(_ list: [DuelFxInput], card: DuelFxCard) -> [DuelFxInput] {
        DuelFxInput.append(list, [DuelFxInput(seq: seq(), source: .noPower, caster: Self.me, target: Self.me, cardID: card.id,
                                              label: card.name, element: card.element)])
    }

    private mutating func hit(_ caster: Int, _ target: Int, _ card: DuelFxCard?, _ damage: Int, _ weakness: Bool, _ blocked: Bool,
                              _ knockedOut: Bool, _ reflected: Int) -> DuelFxInput {
        DuelFxInput(seq: seq(), source: .arenaHit, caster: caster, target: target, cardID: card?.id ?? 0, label: card?.name ?? "",
                    element: card?.element ?? "", amount: damage, weakness: weakness, blocked: blocked, knockedOut: knockedOut,
                    siphon: card?.siphon == true && damage > 0, reflected: reflected)
    }
}

/// Task 7 fix 1: the Arena's knockouts drawn once. A knockout an `ArenaFx` hit reported (the module draws its K.O.) latches
/// that slot until `reset` (a new match), so the hero's state turning knocked out later draws no second K.O. A knockout no
/// input reported (my own reflected blow) still draws, from the state's edge (`edge`).
/// Kotlin twin: android/core `ArenaKoLatch` (the same rules and test vectors).
public struct ArenaKoLatch: Sendable {
    private var reported: Set<Int> = []

    public init() {}

    public mutating func reset() { reported.removeAll() }

    /// Notes the knockouts `inputs` report (each hit's target). Passing the same inputs again changes nothing.
    public mutating func note(_ inputs: [DuelFxInput]) {
        for i in inputs where i.knockedOut && i.source == .arenaHit { reported.insert(i.target) }
    }

    /// The state's knockout edge for `slot` draws a K.O. only when no input reported that knockout.
    public func edgeDraws(_ slot: Int) -> Bool { !reported.contains(slot) }

    /// `slot`'s knockout state went from `was` to `now`: on the edge (not, then knocked out) that no input reported, `list`
    /// with one `ArenaFx.knockOut` appended; else nil (nothing to add).
    public func edge(_ list: [DuelFxInput], fx: inout ArenaFx, slot: Int, was: Bool, now: Bool) -> [DuelFxInput]? {
        guard now, !was, edgeDraws(slot) else { return nil }
        return fx.knockOut(list, slot: slot)
    }
}
