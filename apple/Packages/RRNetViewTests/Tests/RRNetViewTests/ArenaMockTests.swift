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

    private func client() -> ArenaClient {
        let arena = ArenaClient()
        let catalog = RaidCatalog(cards: [], classes: [RaidClass(id: "cleric", name: "Cleric", powerName: "Faith")],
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
}
