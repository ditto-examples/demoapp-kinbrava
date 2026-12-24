import Testing
import RRFormat

/// The iOS fight screen's pure choices: which sections show (solo has no party row), the art names a card looks up
/// (so the art install only has to drop files in), a card's kind tag, and which room background the monster panel shows.
struct FightScreenTests {
    @Test func soloHidesThePartyRow() {
        #expect(FightSection.shown(FightSection.portrait, others: 0) == [.header, .message, .monsters, .cards, .belt, .you])
        #expect(FightSection.shown(FightSection.wideRight, others: 0) == [.message, .cards, .belt, .you])
    }

    @Test func othersKeepThePartyRow() {
        #expect(FightSection.shown(FightSection.portrait, others: 1) == FightSection.portrait)
        #expect(FightSection.shown(FightSection.wideRight, others: 3) == FightSection.wideRight)
        #expect(FightSection.shown(FightSection.wideLeft, others: 0) == [.monsters])
    }

    @Test func artNames() {
        #expect(CardKind.steel.frameArt == "card_frame_steel")
        #expect(CardKind.support.frameArt == "card_frame_support")
        #expect(CardKind.pictureArt(cardID: "shatter_strike") == "card_shatter_strike")
    }

    @Test func kindTags() {
        #expect(CardKind.tag(element: "physical", target: "monster") == "STRIKE")
        #expect(CardKind.tag(element: nil, target: "monster") == "STRIKE") // Exploit
        #expect(CardKind.tag(element: "fire", target: "monster") == "FIRE")
        #expect(CardKind.tag(element: "holy", target: "monster") == "HOLY")
        #expect(CardKind.tag(element: "nature", target: "monster") == "NATURE")
        #expect(CardKind.tag(element: "shadow", target: "monster") == "SHADOW")
        #expect(CardKind.tag(element: nil, target: "ally", arena: true) == "SELF")
        #expect(CardKind.tag(element: nil, target: "self") == "SELF")
        #expect(CardKind.tag(element: nil, target: "ally") == "ALLY")
        #expect(CardKind.tag(element: "holy", target: "allyOrSelf") == "ALLY · SELF") // Divine Shield
    }

    @Test func backdropKeepsTheLastKnownRoom() {
        #expect(RoomBackdrop.wing(current: "", incoming: "crypt") == "crypt")
        #expect(RoomBackdrop.wing(current: "crypt", incoming: "lava_forge") == "lava_forge")
        // An unknown wing (an older host, or a message without one) never blanks the panel.
        #expect(RoomBackdrop.wing(current: "crypt", incoming: "") == "crypt")
        #expect(RoomBackdrop.wing(current: "crypt", incoming: "crypt") == "crypt")
    }
}

/// Where a dragged card goes when it's let go (today's targeting rules; the You card is one more hero to drop on).
struct FightDropTests {
    @Test func supportCardOnAHeroThatTakesItIsPlayedOnThem() {
        #expect(FightDrop.outcome(isAttack: false, overHero: true, heroAccepts: true, overLivingMonster: false, draggedUp: false) == .onHero)
    }

    @Test func supportCardOnAHeroThatCantTakeItIsRefused() {
        // A self card on a teammate, an ally card on YOU.
        #expect(FightDrop.outcome(isAttack: false, overHero: true, heroAccepts: false, overLivingMonster: false, draggedUp: true) == .refuse)
    }

    @Test func selfCardReleasedOverAMonsterCastsAsBefore() {
        // Dragged up onto the monsters: released, and a self card goes on you (`release`).
        #expect(FightDrop.outcome(isAttack: false, overHero: false, heroAccepts: false, overLivingMonster: true, draggedUp: true) == .release)
        #expect(FightDrop.outcome(isAttack: false, overHero: false, heroAccepts: false, overLivingMonster: false, draggedUp: true) == .release)
    }

    @Test func attacks() {
        #expect(FightDrop.outcome(isAttack: true, overHero: false, heroAccepts: false, overLivingMonster: true, draggedUp: false) == .release)
        // Dropped on YOU (down, not up) or a teammate without going up: nothing.
        #expect(FightDrop.outcome(isAttack: true, overHero: true, heroAccepts: false, overLivingMonster: false, draggedUp: false) == .nothing)
        // Up past the line over a teammate: released at the monsters, as before.
        #expect(FightDrop.outcome(isAttack: true, overHero: true, heroAccepts: false, overLivingMonster: false, draggedUp: true) == .release)
    }

    @Test func notFarEnoughIsNothing() {
        #expect(FightDrop.outcome(isAttack: false, overHero: false, heroAccepts: false, overLivingMonster: false, draggedUp: false) == .nothing)
    }
}

/// Party frames: the larger ones on normal portrait phones, compact only on short windows.
struct PartyFrameTests {
    @Test func normalPhonesGetTheLargerFrames() {
        #expect(!FightSection.compactParty(height: 778, tight: false, lootOnFloor: false)) // iPhone 17/18 (Pro) class
        #expect(!FightSection.compactParty(height: 860, tight: false, lootOnFloor: false)) // Pro Max
    }

    @Test func shortWindowsGetCompactFrames() {
        #expect(FightSection.compactParty(height: 763, tight: false, lootOnFloor: false)) // iPhone 17e class
        #expect(FightSection.compactParty(height: 640, tight: true, lootOnFloor: false))  // Duo cover, closed foldables
    }

    @Test func potionsOnTheFloorKeepThemCompact() {
        #expect(FightSection.compactParty(height: 860, tight: false, lootOnFloor: true))
    }
}

/// The Message card's idle line teaches the layout and fits two lines on the smallest phone.
struct FightHintTests {
    @Test func idleHintNamesBothGestures() {
        #expect(FightHint.idle.contains("YOU"))
        #expect(FightHint.idle.contains("up"))
        #expect(FightHint.idle.count <= 64)
    }
}

/// What a card does when it lands on a monster, a teammate or the You card ("if they drop a healing or helping card on
/// a monster it's a self cast"). `selfLegal`: the shared rules let you be its target (self and allyOrSelf cards; never
/// an ally card in the Raid: `castSupport` drops the caster for ALLY). Kotlin twin: Task 4, same vectors.
struct CardDropTests {
    @Test func attacksOnlyGoOnMonsters() {
        #expect(FightDrop.result(target: "monster", selfLegal: false, zone: .monster) == .attack)
        #expect(FightDrop.result(target: "monster", selfLegal: false, zone: .teammate(accepts: false)) == .refuse)
        #expect(FightDrop.result(target: "monster", selfLegal: false, zone: .you) == .refuse)
    }

    @Test func selfCardsGoOnYouFromAMonsterOrTheYouCard() {
        #expect(FightDrop.result(target: "self", selfLegal: true, zone: .monster) == .castOnYou)
        #expect(FightDrop.result(target: "self", selfLegal: true, zone: .you) == .castOnYou)
        #expect(FightDrop.result(target: "self", selfLegal: true, zone: .teammate(accepts: false)) == .refuse)
    }

    @Test func allyOrSelfGoesOnATeammateOrYou() {
        #expect(FightDrop.result(target: "allyOrSelf", selfLegal: true, zone: .monster) == .castOnYou)
        #expect(FightDrop.result(target: "allyOrSelf", selfLegal: true, zone: .you) == .castOnYou)
        #expect(FightDrop.result(target: "allyOrSelf", selfLegal: true, zone: .teammate(accepts: true)) == .castOnTeammate)
    }

    @Test func allyCardsCantGoOnYouSoAMonsterDropKeepsTodaysTeammateRule() {
        // Guard Ally, Mana Gift, Revive (Heal is allyOrSelf since 2026-11-21): on a monster, today's rule (a lone teammate, else pick one) with a reason.
        #expect(FightDrop.result(target: "ally", selfLegal: false, zone: .monster) == .teammateOnly)
        #expect(FightDrop.result(target: "ally", selfLegal: false, zone: .you) == .refuse)
        #expect(FightDrop.result(target: "ally", selfLegal: false, zone: .teammate(accepts: true)) == .castOnTeammate)
        #expect(FightDrop.result(target: "ally", selfLegal: false, zone: .teammate(accepts: false)) == .refuse)
    }

    @Test func selfIsLegalForSelfAndAllyOrSelfOnly() {
        #expect(FightDrop.selfLegal(target: "self"))
        #expect(FightDrop.selfLegal(target: "allyOrSelf"))
        #expect(!FightDrop.selfLegal(target: "ally"))
        #expect(!FightDrop.selfLegal(target: "monster"))
    }
}
