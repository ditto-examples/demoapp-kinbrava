import RRNet
import RRShared
import SwiftUI

@main
struct RuneRaidPlayerApp: App {
    @State private var dittoBootstrap = DittoBootstrap()
    @State private var client = TableClient()
    @State private var arena = ArenaClient()
    @State private var roster = CharacterRoster()

    var body: some Scene {
        WindowGroup {
            PlayerView(client: client, arena: arena, roster: roster, status: dittoBootstrap.status, bootstrap: dittoBootstrap)
                .task {
                    // Name rules from the shared Kotlin rules (PlayerNames).
                    roster.cleanName = { PlayerNames.shared.clean(raw: $0) }
                    roster.nameProblem = { PlayerNames.shared.problem(name: $0) }
                    let bootstrap = dittoBootstrap, client = client, arena = arena
                    roster.onSelect = { hero in
                        client.classID = hero.classID
                        client.portraitID = hero.portraitID
                        arena.playerName = hero.name
                        bootstrap.setPlayer(name: hero.name, classID: hero.classID, portraitID: hero.portraitID)
                    }
                    roster.announce() // before start: the first presence handshake already carries the name
                    print("[RuneRaid] \(RuneRaidRules.shared.banner())")
                    DebugSnapshots.startIfRequested()
                    await dittoBootstrap.start()
                    let catalog = RaidCatalog.shared(Balance.companion.default_)
                    client.attach(bootstrap: dittoBootstrap, catalog: catalog)
                    arena.attach(ditto: dittoBootstrap.ditto, catalog: catalog, provider: SharedArenaRules(), playerID: client.playerIDData)
                    arena.autoStartIfRequested(classID: client.classID, portraitID: client.portraitID)
                }
        }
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

/// RRNet's Arena protocols over the shared Kotlin `ArenaHero` / `ArenaRules` (shared/…/rules/Arena.kt).
final class SharedArenaRules: ArenaRulesProvider {
    private let balance = Balance.companion.default_
    var matchMs: Int64 { balance.arena.matchMs }
    var countdownMs: Int64 { balance.arena.countdownMs }

    func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules {
        SharedArenaHero(ArenaHero(balance: balance, classId: classID, startMs: startMs))
    }

    func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome {
        switch ArenaRules.shared.result(myHpPerMille: Int32(myHpPerMille), myKo: myKo, theirHpPerMille: Int32(theirHpPerMille), theirKo: theirKo) {
        case .win: return .win
        case .lose: return .lose
        default: return .draw
        }
    }

    func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool {
        ArenaRules.shared.iConnect(myPeerKey: myPeerKey, theirPeerKey: theirPeerKey)
    }
}

final class SharedArenaHero: ArenaHeroRules {
    private let hero: ArenaHero
    init(_ hero: ArenaHero) { self.hero = hero }

    func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus {
        switch hero.prepareCast(cardWireId: Int32(truncatingIfNeeded: cardWireID), nowMs: nowMs) {
        case .ok: return .ok
        case .noPower: return .noPower
        default: return .invalid
        }
    }

    func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult {
        let r = hero.receiveHit(cardWireId: Int32(truncatingIfNeeded: cardWireID), multiplier: multiplier, nowMs: nowMs)
        return ArenaHitResult(damage: Int(r.damage), weakness: r.weakness, knockedOut: r.knockedOut, blocked: r.blocked, reflected: Int(r.reflected))
    }

    func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64) {
        hero.recordHit(cardWireId: Int32(truncatingIfNeeded: cardWireID), damage: Int32(damage), weakness: weakness,
                       reflected: Int32(reflected), nowMs: nowMs)
    }

    func sendsToOpponent(cardWireID: UInt32) -> Bool { hero.sendsToOpponent(cardWireId: Int32(truncatingIfNeeded: cardWireID)) }

    func snapshot(nowMs: Int64) -> ArenaHeroSnapshot {
        let v = hero.view(nowMs: nowMs)
        return ArenaHeroSnapshot(hp: Int(v.hp), maxHp: Int(v.maxHp), powerMilli: Int(v.powerMilli),
                                 hand: v.hand.map { UInt32($0.intValue) },
                                 weakness: RaidElement(kotlinName: v.weakness.name) ?? .physical,
                                 glowing: v.glowing, knockedOut: v.knockedOut, hpPerMille: Int(v.hpPerMille),
                                 shielded: v.shielded, reflecting: v.reflecting, poisoned: v.poisoned, marked: v.marked)
    }

    var damageDealt: Int { Int(hero.damageDealt) }
    var weaknessHits: Int { Int(hero.weaknessHits) }
}
