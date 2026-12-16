#if os(macOS)
import Foundation
import Testing
@testable import RRNet

/// The opponent card's HP before their first ArenaState: their class's full `arenaHp` (through the rules provider), an
/// unknown class counting as the first. Kotlin twin: `ArenaHpTest` (android/core).
@MainActor
struct ArenaHpTests {
    @Test func countdownOpponentHp() {
        let arena = ArenaClient()
        let catalog = RaidCatalog(cards: [], classes: [RaidClass(id: "mage", name: "Mage", powerName: "Mana"),
                                                       RaidClass(id: "warrior", name: "Warrior", powerName: "Action")],
                                  monsterNames: [:], powerMax: 10, refillPerSecond: 1)
        arena.attach(ditto: nil, catalog: catalog, provider: ArenaMockTests.FakeRules(), playerID: Data([1, 2, 3, 4]))
        #expect(arena.arenaHp(classID: "warrior") == 420)
        #expect(arena.arenaHp(classID: "mage") == 300)
        #expect(arena.arenaHp(classID: "bard") == 300) // unknown: the first class (mage)
    }
}
#endif
