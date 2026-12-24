import Foundation
import RRFormat
import Testing
@testable import RRNet

@MainActor
struct RosterUpgradeTests {
    @Test func keepLegacySelectionAndClaimsWhileAddingNewHeroes() throws {
        let suite = "RosterUpgradeTests." + UUID().uuidString
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set(Data(#"[{"id":"v8","name":"Mira","classID":"cleric","portraitID":24}]"#.utf8), forKey: "characters")
        defaults.set("v8", forKey: "selectedCharacter")
        defaults.set("preserved", forKey: "claimCodes")
        let roster = CharacterRoster(defaults: defaults)
        let original = HeroCharacter(id: "v8", name: "Mira", classID: "cleric", portraitID: 24)
        #expect(roster.selected == original)
        let added = ["druid", "warlock", "ranger", "monk"].enumerated().map { i, id in
            HeroCharacter(name: "Player" + String(i), classID: id, portraitID: 25 + i)
        }
        for hero in added { roster.save(hero) }
        let loaded = CharacterRoster(defaults: defaults)
        #expect(loaded.characters == [original] + added)
        #expect(loaded.selected == added.last)
        loaded.select(original.id)
        #expect(CharacterRoster(defaults: defaults).selected == original)
        #expect(defaults.string(forKey: "claimCodes") == "preserved")
    }

    @Test func rejectOlderPeers() {
        #expect(StreamHub.protocolVersion == 14)
        #expect(!ArenaLobbyRules.sameProtocol(theirs: 13, mine: Int(StreamHub.protocolVersion)))
        #expect(!ArenaLobbyRules.joinable(matchRules: 8, myRules: 13))
    }
}
