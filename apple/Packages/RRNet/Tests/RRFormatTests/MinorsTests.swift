import Testing
import RRFormat

/// The deferred fight-screen and Treasure minors (2026-11-22). Kotlin twins: `MinorsTest` in android/net (same vectors).

/// Who a support card can be dropped on: the tap rule, which the shared rules back (`castSupport`: Revive needs a
/// knocked-down teammate; a heal also saves one; everything else needs a standing hero; nothing works on the dead).
struct HeroAcceptsTests {
    @Test func aHealSavesAKnockedDownTeammate() {
        #expect(FightDrop.heroAccepts(target: "allyOrSelf", isMe: false, up: false, unconscious: true, revive: false, healCatch: true))
        #expect(FightDrop.heroAccepts(target: "ally", isMe: false, up: false, unconscious: true, revive: false, healCatch: true))
    }

    @Test func otherSupportCardsNeedAStandingTeammate() {
        #expect(!FightDrop.heroAccepts(target: "allyOrSelf", isMe: false, up: false, unconscious: true, revive: false, healCatch: false)) // Divine Shield
        #expect(!FightDrop.heroAccepts(target: "ally", isMe: false, up: false, unconscious: true, revive: false, healCatch: false)) // Guard Ally
        #expect(FightDrop.heroAccepts(target: "ally", isMe: false, up: true, unconscious: false, revive: false, healCatch: false))
        #expect(FightDrop.heroAccepts(target: "allyOrSelf", isMe: false, up: true, unconscious: false, revive: false, healCatch: true))
    }

    @Test func reviveOnlyOnAKnockedDownTeammate() {
        #expect(FightDrop.heroAccepts(target: "ally", isMe: false, up: false, unconscious: true, revive: true, healCatch: false))
        #expect(!FightDrop.heroAccepts(target: "ally", isMe: false, up: true, unconscious: false, revive: true, healCatch: false))
    }

    @Test func nothingOnTheDead() {
        #expect(!FightDrop.heroAccepts(target: "allyOrSelf", isMe: false, up: false, unconscious: false, revive: false, healCatch: true))
        #expect(!FightDrop.heroAccepts(target: "ally", isMe: false, up: false, unconscious: false, revive: true, healCatch: false))
    }

    @Test func youTakeSelfAndAllyOrSelfCards() {
        #expect(FightDrop.heroAccepts(target: "self", isMe: true, up: true, unconscious: false, revive: false, healCatch: false))
        #expect(FightDrop.heroAccepts(target: "allyOrSelf", isMe: true, up: true, unconscious: false, revive: false, healCatch: true))
        #expect(!FightDrop.heroAccepts(target: "ally", isMe: true, up: true, unconscious: false, revive: false, healCatch: false))
        #expect(!FightDrop.heroAccepts(target: "monster", isMe: true, up: true, unconscious: false, revive: false, healCatch: false))
        #expect(!FightDrop.heroAccepts(target: "self", isMe: false, up: true, unconscious: false, revive: false, healCatch: false))
        #expect(!FightDrop.heroAccepts(target: "monster", isMe: false, up: true, unconscious: false, revive: false, healCatch: false))
    }
}

/// In the Arena (1v1) a card that goes on an ally or yourself can only go on yourself.
struct ArenaTagTests {
    @Test func arenaTagsAllyOrSelfAsSelf() {
        #expect(CardKind.tag(element: nil, target: "allyOrSelf", arena: true) == "SELF") // Heal
        #expect(CardKind.tag(element: "holy", target: "allyOrSelf", arena: true) == "SELF") // Divine Shield
        #expect(CardKind.tag(element: nil, target: "self", arena: true) == "SELF")
        #expect(CardKind.tag(element: "fire", target: "monster", arena: true) == "FIRE")
        #expect(CardKind.tag(element: nil, target: "allyOrSelf", arena: false) == "ALLY · SELF")
    }
}

/// Which drop targets light up while something is picked or dragged (Kotlin `FightArmTest`, same vectors).
struct FightArmTests {
    @Test func aPotionPickedOrDraggedLightsTheParty() {
        #expect(FightArm.party(potionHeld: true, cardTarget: nil))
        #expect(FightArm.party(potionHeld: true, cardTarget: "monster"))
    }

    @Test func aPotionPickedOrDraggedLightsYou() {
        #expect(FightArm.you(potionHeld: true, cardTarget: nil))
    }

    @Test func cardsLightWhoTheyCanGoOn() {
        #expect(FightArm.party(potionHeld: false, cardTarget: "ally"))
        #expect(FightArm.party(potionHeld: false, cardTarget: "allyOrSelf"))
        #expect(!FightArm.party(potionHeld: false, cardTarget: "self"))
        #expect(!FightArm.party(potionHeld: false, cardTarget: "monster"))
        #expect(FightArm.you(potionHeld: false, cardTarget: "self"))
        #expect(FightArm.you(potionHeld: false, cardTarget: "allyOrSelf"))
        #expect(!FightArm.you(potionHeld: false, cardTarget: "ally"))
        #expect(!FightArm.you(potionHeld: false, cardTarget: "monster"))
    }

    @Test func nothingHeldLightsNothing() {
        #expect(!FightArm.party(potionHeld: false, cardTarget: nil))
        #expect(!FightArm.you(potionHeld: false, cardTarget: nil))
    }
}

/// The card frames (195×300 px, 0.4 pt per px on a phone) are drawn at a larger pixel scale on wide cards (an iPad's up
/// to 132 pt), so the 9-slice's middle stretches at most 1.2× across and never squeezes past 0.85× down.
struct CardFrameScaleTests {
    @Test func phonesKeepThePhoneScale() {
        #expect(CardKind.framePixelScale(cardWidth: 78, cardHeight: 120) == 0.4)
        #expect(CardKind.framePixelScale(cardWidth: 90, cardHeight: 140) == 0.4)  // iPhone 14/17: 4 cards in 390 pt
        #expect(CardKind.framePixelScale(cardWidth: 90, cardHeight: 92) == 0.4)
    }

    @Test func wideCardsGetALargerScale() {
        #expect(abs(CardKind.framePixelScale(cardWidth: 117, cardHeight: 140) - 0.5) < 1e-9)
        let s = CardKind.framePixelScale(cardWidth: 132, cardHeight: 140) // iPad
        #expect(abs(s - 140.0 / 255.0) < 1e-9)  // the height bound (300 px × 0.85)
        #expect(132 / (195 * s) <= 1.25)          // was 1.69× at 0.4
        #expect(140 / (300 * s) >= 0.85 - 1e-9)
    }

    @Test func noCardWidthKeepsThePhoneScale() {
        #expect(CardKind.framePixelScale(cardWidth: 0, cardHeight: 0) == 0.4)
    }
}

/// A taken potion is yours by seat, never by the label text (a teammate whose hero is named "You").
struct TreasureMineTests {
    @Test func mineBySlot() {
        #expect(TreasureLabel.mine(claimed: true, takerSlot: 1, mySlot: 1))
        #expect(!TreasureLabel.mine(claimed: true, takerSlot: 2, mySlot: 1))
        #expect(!TreasureLabel.mine(claimed: false, takerSlot: 1, mySlot: 1))
        #expect(!TreasureLabel.mine(claimed: true, takerSlot: nil, mySlot: nil))
        #expect(!TreasureLabel.mine(claimed: true, takerSlot: 0, mySlot: nil))
    }

    @Test func aTeammateNamedYouIsNotYou() {
        // The label reads exactly like your own ("YOU"); the old view rule `label == "YOU"` lit it green.
        let label = TreasureLabel.taker(claimed: true, takerSlot: 2, mySlot: 1, takerName: "YOU", takerClass: "Mage")
        #expect(label == "YOU")
        #expect(!TreasureLabel.mine(claimed: true, takerSlot: 2, mySlot: 1))
    }

    /// A phone that rejoins during the results gets the RoomResults before the first State: no potions are known yet.
    @Test func noStateYetSaysNothingAboutThePotions() {
        #expect(TreasureLabel.emptyLine(stateArrived: false) == "…")
        #expect(TreasureLabel.emptyLine(stateArrived: true) == "ALL POTIONS TAKEN")
    }
}

/// One class-name fallback for every player label: the catalog's class name, else the class id capitalised.
struct ClassTitleTests {
    @Test func catalogNameFirst() {
        #expect(PlayerLabel.classTitle(classID: "mage", catalogName: "Mage") == "Mage")
        #expect(PlayerLabel.classTitle(classID: "rogue", catalogName: "Shadow Rogue") == "Shadow Rogue")
    }

    @Test func elseTheIdCapitalised() {
        #expect(PlayerLabel.classTitle(classID: "mage", catalogName: nil) == "Mage")
        #expect(PlayerLabel.classTitle(classID: "mage", catalogName: " ") == "Mage")
        #expect(PlayerLabel.classTitle(classID: "", catalogName: nil) == "")
    }
}

/// The host keeps the name of everyone who sat at the table, so a potion taker who left still reads as themselves.
struct NameBookTests {
    @Test func remembersAPlayerWhoLeft() {
        var book = NameBook()
        book.remember("p1", "Mira")
        book.remember("p2", "")
        #expect(book.name("p1") == "Mira")
        #expect(book.name("p2") == nil)
        #expect(book.name("p3") == nil)
        book.remember("p1", "Mira B")
        #expect(book.name("p1") == "Mira B")
    }

    @Test func liveNameWinsElseRemembered() {
        var book = NameBook()
        book.remember("p1", "Mira")
        #expect(book.label(id: "p1", live: "Mira B") == "Mira B")
        #expect(book.label(id: "p1", live: nil) == "Mira")
        #expect(book.label(id: "p9", live: nil) == "Hero")
    }
}

/// The Message card is exactly two text lines (the user, 2026-11-22), and its INTERRUPT stays a comfortable tap.
struct MessageCardLayoutTests {
    @Test func twoLinesAboutSixtyPoints() {
        #expect(FightMessage.Layout.cardHeight == 62)
        #expect(FightMessage.Layout.cardHeight < 92) // the old two-line first row + second row
    }

    @Test func interruptIsAtLeast32TallAndFitsTheLineWithItsMargins() {
        #expect(FightMessage.Layout.interruptHeight >= 32)
        #expect(FightMessage.Layout.interruptHeight <= FightMessage.Layout.firstLine + 2 * FightMessage.Layout.inset)
    }
}

/// A monster's target is its whole column of the panel, not just its art.
struct MonsterColumnsTests {
    let two = [MonsterColumns.Column(index: 0, minX: 10, maxX: 180), MonsterColumns.Column(index: 2, minX: 188, maxX: 360)]

    @Test func anywhereInTheColumnHitsIt() {
        #expect(MonsterColumns.hit(x: 50, y: 105, columns: two, top: 100, bottom: 400) == 0)   // the top edge, above the art
        #expect(MonsterColumns.hit(x: 300, y: 399, columns: two, top: 100, bottom: 400) == 2)
    }

    @Test func aSmallGapGoesToTheNearerColumn() {
        #expect(MonsterColumns.hit(x: 183, y: 200, columns: two, top: 100, bottom: 400) == 0)
        #expect(MonsterColumns.hit(x: 186, y: 200, columns: two, top: 100, bottom: 400) == 2)
    }

    @Test func outsideThePanelOrFarFromAnyColumnIsNothing() {
        #expect(MonsterColumns.hit(x: 50, y: 99, columns: two, top: 100, bottom: 400) == nil)
        #expect(MonsterColumns.hit(x: 50, y: 401, columns: two, top: 100, bottom: 400) == nil)
        #expect(MonsterColumns.hit(x: 380, y: 200, columns: two, top: 100, bottom: 400) == nil)
        #expect(MonsterColumns.hit(x: 50, y: 200, columns: [], top: 100, bottom: 400) == nil)
    }
}
