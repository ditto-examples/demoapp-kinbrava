import Foundation
import Testing
@testable import RRNet

/// The `RR_ARENA_MOCK=2v2` look-only mock (`ArenaClient.startMock`), headless: no Ditto (`attach(ditto: nil, …)` keeps
/// the catalog and the rules, which is all the mock needs). Kotlin twins: `ArenaMockTest.leaveStopsAllMockUpdates` and
/// `membersHaveTheirClassesArenaHp` in android/net.
@MainActor
struct ArenaMockTests {
    /// Fake rules: each class's PvP HP as the real balance has it (Warrior 420, Mage 300, Cleric 300).
    final class FakeRules: ArenaRulesProvider {
        static let arenaHp = ["warrior": 420, "mage": 300, "cleric": 300, "rogue": 250]
        var matchMs: Int64 { 180_000 }
        var countdownMs: Int64 { 3_000 }
        var rulesVersion: Int { 5 }
        func makeHero(classID: String, startMs: Int64) -> ArenaHeroRules { FakeHero(maxHp: Self.arenaHp[classID] ?? 300) }
        func outcome(myHpPerMille: Int, myKo: Bool, theirHpPerMille: Int, theirKo: Bool) -> ArenaOutcome { .draw }
        func iConnect(myPeerKey: String, theirPeerKey: String) -> Bool { myPeerKey < theirPeerKey }
    }

    final class FakeHero: ArenaHeroRules {
        func seal(nowMs: Int64) {}
        func acceptsRegen(cardWireID: UInt32) -> Bool { true }
        func refusal(cardWireID: UInt32, nowMs: Int64) -> String? { nil }
        let maxHp: Int
        init(maxHp: Int) { self.maxHp = maxHp }
        func prepareCast(cardWireID: UInt32, nowMs: Int64) -> RaidCastStatus { .ok }
        func receiveHit(cardWireID: UInt32, multiplier: Float, nowMs: Int64) -> ArenaHitResult {
            ArenaHitResult(damage: 0, weakness: false, knockedOut: false)
        }
        func recordHit(cardWireID: UInt32, damage: Int, weakness: Bool, reflected: Int, nowMs: Int64) {}
        func voidKnockout() {}
        func testKnockOut(nowMs: Int64) {}
        func voidBlow(damage: Int, weakness: Bool) {}
        func sendsToOpponent(cardWireID: UInt32) -> Bool { true }
        func snapshot(nowMs: Int64) -> ArenaHeroSnapshot {
            ArenaHeroSnapshot(hp: maxHp, maxHp: maxHp, powerMilli: 0, hand: [1, 2, 3, 4], weakness: .fire, glowing: false,
                              knockedOut: false, hpPerMille: 1000)
        }
        var damageDealt: Int { 0 }
        var weaknessHits: Int { 0 }
    }

    private func client(cards: [RaidCard] = []) -> ArenaClient {
        let arena = ArenaClient()
        let catalog = RaidCatalog(cards: cards, classes: [RaidClass(id: "cleric", name: "Cleric", powerName: "Faith")],
                                  monsterNames: [:], powerMax: 10, refillPerSecond: 1)
        arena.attach(ditto: nil, catalog: catalog, provider: FakeRules(), playerID: Data([1, 2, 3, 4]))
        return arena
    }

    @Test func membersHaveTheirClassesArenaHp() {
        let arena = client()
        arena.startMock("2v2", classID: "cleric")
        #expect(arena.mock && arena.phase == .live)
        let opponents = [arena.opponent].compactMap { $0 } + arena.otherOpponents
        for o in opponents {
            #expect(o.maxHp == FakeRules.arenaHp[o.classID], "\(o.name)"); #expect((1...o.maxHp).contains(o.hp), "\(o.name)")
        }
        #expect(opponents.first { $0.name == "Mara" }?.maxHp == 420)
        for t in arena.teammates { #expect(t.maxHp == FakeRules.arenaHp[t.classID]); #expect((1...t.maxHp).contains(t.hp)) }
        arena.leave()
    }

    /// Review (round 4) on Android: the mock's ticker outlived the mock. After `leave()` nothing the mock does may touch
    /// the client: back in the lobby, no opponent, no hero, no ticks.
    @Test func leaveStopsAllMockUpdates() async throws {
        let arena = client()
        arena.startMock("2v2", classID: "cleric")
        let first = arena.me?.powerMilli
        var waited = 0
        while arena.me?.powerMilli == first, waited < 200 { try await Task.sleep(nanoseconds: 10_000_000); waited += 1 }
        #expect(arena.me?.powerMilli != first) // it ticks
        arena.leave()
        try await Task.sleep(nanoseconds: 450_000_000) // more than four tick periods
        #expect(!arena.mock); #expect(arena.phase == .lobby)
        #expect(arena.me == nil); #expect(arena.opponent == nil); #expect(arena.otherOpponents.isEmpty); #expect(arena.teammates.isEmpty)
        #expect(arena.liveSince == nil)
    }

    /// A second mock request mid-mock (or mid-match) does nothing: `startMock` runs only from the lobby.
    @Test func startMockOnlyFromTheLobby() {
        let arena = client()
        arena.startMock("2v2", classID: "cleric")
        let before = arena.opponent
        arena.startMock("2v2", classID: "cleric")
        #expect(arena.opponent == before)
        arena.leave()
    }

    /// Task 8: the duel's effect inputs follow the Arena's cast, the reports of hits both ways, a self card and NO POWER, in
    /// one numbered order, me 0 and the opponent 1 (Kotlin twin: `castHitAndNoPowerAppendFxInputs`). The mock is the live
    /// client; the steps are the client's own (`fxMyCast` …), which `cast` and the stream handler call.
    @Test func arenaFxInputsFollowCastAndHit() {
        let arena = client()
        arena.startMock("2v2", classID: "cleric")
        #expect(arena.fxInputs.isEmpty)
        let bolt = RaidCard(wireID: 2, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false,
                            targetsAll: false)
        let drain = RaidCard(wireID: 9, name: "Drain", cost: 2, element: .poison, damage: 8, freezes: false, shatters: false,
                             targetsAll: false, siphon: true)
        let ward = RaidCard(wireID: 5, name: "Ward", cost: 1, element: nil, damage: 0, freezes: false, shatters: false, targetsAll: false,
                            target: .self, shields: true)
        arena.fxMyCast(bolt)
        arena.fxMyHit(drain, ArenaHitResult(damage: 12, weakness: true, knockedOut: false))
        arena.fxTheirCast(bolt, ArenaHitResult(damage: 7, weakness: false, knockedOut: true, blocked: false, reflected: 3))
        arena.fxSelfCast(ward)
        arena.fxNoPower(bolt)
        let model: any DuelModel = arena
        let inputs = model.fxInputs
        #expect(inputs.map(\.seq) == [1, 2, 3, 4, 5, 6])
        #expect(inputs.map(\.source) == [.arenaCast, .arenaHit, .arenaCast, .arenaHit, .selfCast, .noPower])
        #expect(inputs[0] == DuelFxInput(seq: 1, source: .arenaCast, caster: 0, target: 1, cardID: 2, label: "Firebolt", element: "fire"))
        #expect(inputs[1].siphon && inputs[1].amount == 12 && inputs[1].weakness)
        #expect(inputs[2].caster == 1 && inputs[2].target == 0)
        #expect(inputs[3].knockedOut && inputs[3].reflected == 3 && inputs[3].target == 0)
        #expect(inputs[4].selfEffect == .shield && inputs[4].caster == 0 && inputs[4].target == 0)
        #expect(inputs[5].label == "Firebolt")
        arena.leave()
        #expect(arena.fxInputs.isEmpty)
    }

    /// Final review I1 (Kotlin twins: the `arena_note` handler, `ArenaKnockOutEdgeTest`): the opponent's self card from
    /// their ArenaNote is a self cast by slot 1 on their max HP, and a knockout no input reported (my own reflected blow)
    /// is one `.knockOut`; a knockout a hit reported adds none. The steps are the ones the stream handler and the `me` /
    /// `opponent` observers call.
    @Test func theirNoteAndAnUnreportedKnockOutAddFxInputs() {
        let wall = RaidCard(wireID: 104, name: "Shield Wall", cost: 3, element: nil, damage: 0, freezes: false, shatters: false,
                            targetsAll: false, target: .self, shields: true)
        let bolt = RaidCard(wireID: 2, name: "Firebolt", cost: 2, element: .fire, damage: 14, freezes: false, shatters: false,
                            targetsAll: false)
        let arena = client(cards: [wall, bolt])
        arena.startMock("2v2", classID: "cleric")
        arena.fxTheirSelfCast(104)
        arena.fxTheirSelfCast(999) // a card this phone doesn't know: nothing
        #expect(arena.fxInputs.count == 1)
        #expect(arena.fxInputs.last == DuelFxInput(seq: 1, source: .selfCast, caster: 1, target: 1, cardID: 104, label: "Shield Wall",
                                                   selfEffect: .shield))
        // My own reflected blow knocked me out: no input says so.
        arena.fxMyHit(bolt, ArenaHitResult(damage: 10, weakness: false, knockedOut: false, blocked: false, reflected: 99))
        arena.fxKnockOutEdge(ArenaFx.me, was: false, now: true)
        #expect(arena.fxInputs.last == DuelFxInput(seq: 3, source: .knockOut, caster: 1, target: 0))
        arena.fxKnockOutEdge(ArenaFx.me, was: true, now: true) // no edge
        #expect(arena.fxInputs.count == 3)
        // My hit knocked them out: the report draws the K.O., their state's edge adds none.
        arena.fxMyHit(bolt, ArenaHitResult(damage: 30, weakness: false, knockedOut: true))
        arena.fxKnockOutEdge(ArenaFx.opponent, was: false, now: true)
        #expect(arena.fxInputs.map(\.source) == [.selfCast, .arenaHit, .knockOut, .arenaHit])
        arena.leave()
        #expect(arena.fxInputs.isEmpty)
    }
}
