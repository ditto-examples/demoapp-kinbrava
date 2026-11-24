#if os(macOS)
import Foundation
import Testing
@testable import RRNet

/// `RR_HERO` selects a saved hero for this launch only: switches are never saved (AGENTS.md), so the saved selection
/// stays as it was. A hero the switch creates is saved. Kotlin twin: `HeroSwitchTest.selectingIsForThisLaunchOnly`.
@MainActor
@Suite(.serialized)
struct CharacterRosterSwitchTests {
    private let defaults = UserDefaults.standard

    private func withSaved(_ heroes: [HeroCharacter], selected: String, env: [String: String], _ body: () throws -> Void) rethrows {
        let oldHeroes = defaults.data(forKey: "characters"), oldSelected = defaults.string(forKey: "selectedCharacter")
        defaults.set(try! JSONEncoder().encode(heroes), forKey: "characters")
        defaults.set(selected, forKey: "selectedCharacter")
        for (k, v) in env { setenv(k, v, 1) }
        defer {
            for k in env.keys { unsetenv(k) }
            if let oldHeroes { defaults.set(oldHeroes, forKey: "characters") } else { defaults.removeObject(forKey: "characters") }
            if let oldSelected { defaults.set(oldSelected, forKey: "selectedCharacter") } else { defaults.removeObject(forKey: "selectedCharacter") }
        }
        try body()
    }

    private let heroes = [HeroCharacter(id: "a", name: "Alpha", classID: "warrior", portraitID: 1),
                          HeroCharacter(id: "b", name: "Beta", classID: "mage", portraitID: 2)]

    @Test func selectingASavedHeroIsNotSaved() {
        withSaved(heroes, selected: "a", env: ["RR_HERO": "Beta"]) {
            let roster = CharacterRoster()
            #expect(roster.selected?.id == "b")
            #expect(defaults.string(forKey: "selectedCharacter") == "a")
            #expect(roster.characters.count == 2)
        }
    }

    @Test func aCreatedHeroIsSaved() {
        withSaved(heroes, selected: "a", env: ["RR_HERO": "Beta", "RR_CLASS": "rogue"]) {
            let roster = CharacterRoster()
            #expect(roster.characters.count == 3)
            #expect(roster.selected?.name == "Beta" && roster.selected?.classID == "rogue")
            #expect(defaults.string(forKey: "selectedCharacter") == roster.selected?.id)
        }
    }
}
#endif
