import Foundation
import RRRules

enum NativeGame {
    static let base: RuleValue = {
        let url = Bundle.module.url(forResource: "balance", withExtension: "json")!
        return RuleValue(try! JSONSerialization.jsonObject(with: Data(contentsOf: url)))
    }()
    static let json = base.json
    static let tournament = query("tournamentBalance", ["balance": base.raw])
    static let doubles = query("twoVTwoBalance", ["balance": base.raw])
    static func query(_ operation: String, _ arguments: [String: Any] = [:]) -> RuleValue {
        gameRule(operation, arguments)
    }
    static func event(_ operation: String, _ arguments: [String: Any] = [:]) -> RuleValue {
        var request = arguments
        request["op"] = operation
        return nativeResponse(request, call: rr_tournament_query, free: rr_tournament_free)
    }
}

/// Values the two app entry points need before they construct their networking sessions.
public enum SharedGame {
    public static var banner: String { NativeGame.query("banner", ["balance": NativeGame.base.raw]).text }
    public static var botNames: [String] { NativeGame.base.bots.names.strings }
    public static var countdown: Int64 { NativeGame.tournament.arena.countdownMs.long }
    public static func cleanName(_ raw: String) -> String { NativeGame.query("cleanName", ["raw": raw]).text }
    public static func nameProblem(_ raw: String) -> String? { NativeGame.query("nameProblem", ["raw": raw]).string }
    public static func hp(_ classID: String, doubles: Bool) -> Int {
        let classes = (doubles ? NativeGame.doubles : NativeGame.tournament).classes.list
        return (classes.first { $0.id.string == classID } ?? classes[0]).arenaHp.int
    }
    public static let catalog = makeCatalog(NativeGame.base)
    public static let doublesCatalog = makeCatalog(NativeGame.doubles, solo: false)

    private static func makeCatalog(_ balance: RuleValue, solo: Bool = true) -> RaidCatalog {
        let monsters = balance.monsters.list
        let abilities = balance.abilities.list
        func names(_ entries: [RuleValue]) -> [UInt32: String] {
            Dictionary(uniqueKeysWithValues: entries.map { ($0.wireId.uint, $0.name.text) })
        }
        return RaidCatalog(cards: balance.cards.list.map { card in
            let target = RaidCardTarget(rawValue: card.target.string ?? "monster")!
            return RaidCard(wireID: card.wireId.uint, name: card.name.text, cost: card.cost.int,
                element: card.element.string.flatMap(RaidElement.init(rawValue:)), damage: card.damage.number?.intValue ?? 0,
                freezes: (card.freezeMs.number?.int64Value ?? 0) > 0, shatters: card.shatters.flag, targetsAll: card.targetsAll.flag,
                primaryOnly: card.primaryOnly.flag,
                target: target, summary: NativeGame.query("cardSummary", ["card": card.raw, "heal": balance.heal.raw]).text,
                duelSummary: NativeGame.query("cardSummary", ["card": card.raw, "heal": balance.heal.raw, "duel": true, "solo": solo]).text,
                targetHint: NativeGame.query("targetHint", ["card": card.raw]).text, cardID: card.id.text, revive: card.revive.flag,
                healCatch: card.healCatch.flag, shields: ["blockMs", "dodgeMs", "guardMs", "tauntMs"].contains { (card[$0].number?.int64Value ?? 0) > 0 },
                selfHealPct: ["selfHealPct", "soloHealPct", "partyHealPct"].reduce(0) { $0 + (card[$1].number?.intValue ?? 0) }, siphon: card.siphon.flag)
        }, classes: balance.classes.list.map { RaidClass(id: $0.id.text, name: $0.name.text, powerName: $0.powerName.text, role: $0.role.text,
            raidCardCount: $0.deck.list.count, tip: $0.tip.text) },
        monsterNames: names(monsters), lootNames: names(balance.loot.list), powerMax: balance.power.max.int,
        refillPerSecond: balance.power.refillPerSecond.int, healWindowMs: balance.heal.windowMs.int, beltSlots: balance.raid.beltSlots.int,
        reviveWindowMs: Dictionary(uniqueKeysWithValues: RaidDifficulty.allCases.map { ($0, balance.raid.reviveWindowMs[$0.rawValue].int) }),
        abilities: Dictionary(uniqueKeysWithValues: abilities.map { a in
            (a.wireId.uint, RaidAbility(wireID: a.wireId.uint, name: a.name.text, kind: a.kind.text == "slam" ? .slam : a.kind.text == "heal" ? .heal : .charge,
                signature: a.signature.flag, counters: NativeGame.query("abilityCounters", ["ability": a.raw]).text, counts: a.counts.number?.intValue ?? 0))
        }), monsterArt: Dictionary(uniqueKeysWithValues: monsters.compactMap { m in
            guard let art = m.art.string, let other = monsters.first(where: { $0.id.string == art }) else { return nil }
            return (m.wireId.uint, other.wireId.uint)
        }), interruptWireID: balance.raid.interruptWireId.uint, healCatchText: NativeGame.query("healCatch", ["heal": balance.heal.raw]).text,
        wingNames: Dictionary(uniqueKeysWithValues: balance.wings.list.map { ($0.id.text, $0.name.text) }),
        betweenRoomPower: balance.raid.betweenRoomPower.int, beatStartsMs: { wire, windup in
            guard let ability = abilities.first(where: { $0.wireId.uint == wire }) else { return [] }
            return NativeGame.query("beatStarts", ["ability": ability.raw, "windupMs": windup]).list.map(\.long)
        })
    }
}
