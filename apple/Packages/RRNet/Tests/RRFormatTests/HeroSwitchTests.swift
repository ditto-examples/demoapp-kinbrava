import Testing
import RRFormat

/// The `RR_HERO` / `RR_CLASS` switch's choice. Kotlin twin: `HeroSwitchTest` (same vectors).
struct HeroSwitchTests {
    private let heroes = [
        HeroSwitch.Hero(id: "a", name: "HwWar", classID: "warrior"),
        HeroSwitch.Hero(id: "b", name: "HwMage", classID: "mage"),
        HeroSwitch.Hero(id: "c", name: "Twin", classID: "rogue"),
        HeroSwitch.Hero(id: "d", name: "Twin", classID: "cleric"),
    ]

    @Test func offWithoutAName() {
        #expect(HeroSwitch.choose(heroes: heroes, name: nil, classID: "mage") == nil)
        #expect(HeroSwitch.choose(heroes: heroes, name: "", classID: nil) == nil)
    }

    @Test func selectsAnExistingHeroByName() {
        #expect(HeroSwitch.choose(heroes: heroes, name: "HwWar", classID: nil) == .select(id: "a"))
        #expect(HeroSwitch.choose(heroes: heroes, name: "HwWar", classID: "warrior") == .select(id: "a"))
        #expect(HeroSwitch.choose(heroes: heroes, name: "Twin", classID: nil) == .select(id: "c")) // the first one
        #expect(HeroSwitch.choose(heroes: heroes, name: "Twin", classID: "cleric") == .select(id: "d"))
    }

    @Test func createsWhenMissing() {
        #expect(HeroSwitch.choose(heroes: heroes, name: "New", classID: nil) == .create(name: "New", classID: "warrior"))
        #expect(HeroSwitch.choose(heroes: heroes, name: "New", classID: "rogue") == .create(name: "New", classID: "rogue"))
        #expect(HeroSwitch.choose(heroes: [], name: "New", classID: "") == .create(name: "New", classID: "warrior"))
    }

    /// Another class asked for: the saved hero is left alone and a new one of that class is made.
    @Test func anotherClassMakesANewHero() {
        #expect(HeroSwitch.choose(heroes: heroes, name: "HwWar", classID: "mage") == .create(name: "HwWar", classID: "mage"))
    }
}
