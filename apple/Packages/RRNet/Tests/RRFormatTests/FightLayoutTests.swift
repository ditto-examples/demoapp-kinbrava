import Testing
import RRFormat

/// Card kind (frame colour) from a card's element, the fight screen's section order, and which cards may be dropped on
/// the "you" strip. Kotlin twin: `FightLayoutTest` in android/net (same vectors).
struct FightLayoutTests {
    @Test func everyBalanceElementMapsToItsKind() {
        #expect(CardKind.of(element: "physical") == .steel)
        #expect(CardKind.of(element: "fire") == .fire)
        #expect(CardKind.of(element: "ice") == .ice)
        #expect(CardKind.of(element: "holy") == .gold)
        #expect(CardKind.of(element: "poison") == .poison)
        #expect(CardKind.of(element: nil) == .support)
    }

    @Test func unknownElementIsSupport() {
        #expect(CardKind.of(element: "shadow") == .support)
        #expect(CardKind.of(element: "") == .support)
    }

    @Test func portraitOrder() {
        #expect(FightSection.portrait == [.header, .message, .monsters, .party, .cards, .belt, .you])
    }

    @Test func wideColumns() {
        #expect(FightSection.wideLeft == [.monsters])
        #expect(FightSection.wideRight == [.message, .party, .cards, .belt, .you])
    }

    @Test func canDropOnYou() {
        #expect(FightSection.canDropOnYou(target: "self"))
        #expect(FightSection.canDropOnYou(target: "allyOrSelf"))
        #expect(!FightSection.canDropOnYou(target: "ally"))
        #expect(!FightSection.canDropOnYou(target: nil))
    }
}
