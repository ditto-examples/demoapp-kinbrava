package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Wing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The fight screen's pure choices on top of [FightLayoutTest]: which sections show (solo has no party row), the art names
 * a card looks up, a card's kind tag, which room background the monster panel shows, party frame size, where a dropped
 * card goes, and the idle hint. Swift twins: `FightScreenTests`, `FightDropTests`, `PartyFrameTests`, `FightHintTests`,
 * `CardDropTests` in RRFormat (same vectors).
 */
class FightScreenTest {
    @Test
    fun soloHidesThePartyRow() {
        assertEquals(
            listOf(FightSection.Header, FightSection.Message, FightSection.Monsters, FightSection.Cards, FightSection.Belt, FightSection.You),
            FightSection.shown(FightSection.portrait, others = 0),
        )
        assertEquals(
            listOf(FightSection.Message, FightSection.Cards, FightSection.Belt, FightSection.You),
            FightSection.shown(FightSection.wideRight, others = 0),
        )
    }

    @Test
    fun othersKeepThePartyRow() {
        assertEquals(FightSection.portrait, FightSection.shown(FightSection.portrait, others = 1))
        assertEquals(FightSection.wideRight, FightSection.shown(FightSection.wideRight, others = 3))
        assertEquals(listOf(FightSection.Monsters), FightSection.shown(FightSection.wideLeft, others = 0))
    }

    @Test
    fun artNames() {
        assertEquals("card_frame_steel", CardKind.Steel.frameArt)
        assertEquals("card_frame_support", CardKind.Support.frameArt)
        assertEquals("card_shatter_strike", CardKind.pictureArt("shatter_strike"))
    }

    @Test
    fun kindTags() {
        assertEquals("STRIKE", CardKind.tag("physical", "monster"))
        assertEquals("STRIKE", CardKind.tag(null, "monster")) // Exploit
        assertEquals("FIRE", CardKind.tag("fire", "monster"))
        assertEquals("HOLY", CardKind.tag("holy", "monster"))
        assertEquals("SELF", CardKind.tag(null, "self"))
        assertEquals("ALLY", CardKind.tag(null, "ally"))
        assertEquals("ALLY · SELF", CardKind.tag("holy", "allyOrSelf")) // Divine Shield
    }

    @Test
    fun backdropKeepsTheLastKnownRoom() {
        assertEquals("crypt", RoomBackdrop.wing(current = "", incoming = "crypt"))
        assertEquals("lava_forge", RoomBackdrop.wing(current = "crypt", incoming = "lava_forge"))
        // An unknown wing (an older host, or a message without one) never blanks the panel.
        assertEquals("crypt", RoomBackdrop.wing(current = "crypt", incoming = ""))
        assertEquals("crypt", RoomBackdrop.wing(current = "crypt", incoming = "crypt"))
    }

    @Test
    fun wingIdsMatchTheBackgroundFiles() {
        // RRNet `RaidSnapshot.wingID`: background_<id>.png.
        assertEquals("crypt", RoomBackdrop.wingId(Wing.WING_CRYPT))
        assertEquals("fungal_cavern", RoomBackdrop.wingId(Wing.WING_FUNGAL_CAVERN))
        assertEquals("castle_chapel_crypt", RoomBackdrop.wingId(Wing.WING_CASTLE_CHAPEL_CRYPT))
        assertEquals("jungle_boss_crater", RoomBackdrop.wingId(Wing.WING_JUNGLE_BOSS_CRATER))
        assertEquals("office_cubes", RoomBackdrop.wingId(Wing.WING_OFFICE_CUBES))
        assertEquals("", RoomBackdrop.wingId(Wing.WING_UNSPECIFIED))
    }

    @Test
    fun backgroundAssetPath() {
        assertEquals("backgrounds/background_crypt.png", RoomBackdrop.assetPath("crypt"))
    }
}

/** Where a dragged card goes when it's let go (today's targeting rules; the You card is one more hero to drop on). */
class FightDropTest {
    @Test
    fun supportCardOnAHeroThatTakesItIsPlayedOnThem() {
        assertEquals(FightDrop.OnHero, FightDrop.outcome(isAttack = false, overHero = true, heroAccepts = true, overLivingMonster = false, draggedUp = false))
    }

    @Test
    fun supportCardOnAHeroThatCantTakeItIsRefused() {
        // A self card on a teammate, an ally card on YOU.
        assertEquals(FightDrop.Refuse, FightDrop.outcome(isAttack = false, overHero = true, heroAccepts = false, overLivingMonster = false, draggedUp = true))
    }

    @Test
    fun selfCardReleasedOverAMonsterCastsAsBefore() {
        assertEquals(FightDrop.Release, FightDrop.outcome(isAttack = false, overHero = false, heroAccepts = false, overLivingMonster = true, draggedUp = true))
        assertEquals(FightDrop.Release, FightDrop.outcome(isAttack = false, overHero = false, heroAccepts = false, overLivingMonster = false, draggedUp = true))
    }

    @Test
    fun attacks() {
        assertEquals(FightDrop.Release, FightDrop.outcome(isAttack = true, overHero = false, heroAccepts = false, overLivingMonster = true, draggedUp = false))
        // Dropped on YOU (down, not up) or a teammate without going up: nothing.
        assertEquals(FightDrop.Nothing, FightDrop.outcome(isAttack = true, overHero = true, heroAccepts = false, overLivingMonster = false, draggedUp = false))
        // Up past the line over a teammate: released at the monsters, as before.
        assertEquals(FightDrop.Release, FightDrop.outcome(isAttack = true, overHero = true, heroAccepts = false, overLivingMonster = false, draggedUp = true))
    }

    @Test
    fun notFarEnoughIsNothing() {
        assertEquals(FightDrop.Nothing, FightDrop.outcome(isAttack = false, overHero = false, heroAccepts = false, overLivingMonster = false, draggedUp = false))
    }
}

/** Party frames: the larger ones on normal portrait phones, compact only on short windows. */
class PartyFrameTest {
    @Test
    fun normalPhonesGetTheLargerFrames() {
        assertFalse(FightSection.compactParty(height = 778f, tight = false, lootOnFloor = false)) // iPhone 17/18 (Pro) class
        assertFalse(FightSection.compactParty(height = 860f, tight = false, lootOnFloor = false)) // Pro Max
    }

    @Test
    fun shortWindowsGetCompactFrames() {
        assertTrue(FightSection.compactParty(height = 763f, tight = false, lootOnFloor = false)) // iPhone 17e class
        assertTrue(FightSection.compactParty(height = 640f, tight = true, lootOnFloor = false)) // Duo cover, closed foldables
    }

    @Test
    fun potionsOnTheFloorKeepThemCompact() {
        assertTrue(FightSection.compactParty(height = 860f, tight = false, lootOnFloor = true))
    }
}

/** The Message card's idle line teaches the layout and fits two lines on the smallest phone. */
class FightHintTest {
    @Test
    fun idleHintNamesBothGestures() {
        assertTrue(FightHint.IDLE.contains("YOU"))
        assertTrue(FightHint.IDLE.contains("up"))
        assertTrue(FightHint.IDLE.length <= 64)
        assertEquals("Drag attacks up to a monster · support onto a teammate or YOU", FightHint.IDLE)
    }
}

/**
 * What a card does when it lands on a monster, a teammate or the You card ("if they drop a healing or helping card on a
 * monster it's a self cast"). selfLegal: the shared rules let you be its target (self and allyOrSelf cards).
 */
class CardDropTest {
    @Test
    fun attacksOnlyGoOnMonsters() {
        assertEquals(FightDrop.Result.Attack, FightDrop.result("monster", selfLegal = false, zone = FightDrop.Zone.Monster))
        assertEquals(FightDrop.Result.Refuse, FightDrop.result("monster", selfLegal = false, zone = FightDrop.Zone.Teammate(accepts = false)))
        assertEquals(FightDrop.Result.Refuse, FightDrop.result("monster", selfLegal = false, zone = FightDrop.Zone.You))
    }

    @Test
    fun selfCardsGoOnYouFromAMonsterOrTheYouCard() {
        assertEquals(FightDrop.Result.CastOnYou, FightDrop.result("self", selfLegal = true, zone = FightDrop.Zone.Monster))
        assertEquals(FightDrop.Result.CastOnYou, FightDrop.result("self", selfLegal = true, zone = FightDrop.Zone.You))
        assertEquals(FightDrop.Result.Refuse, FightDrop.result("self", selfLegal = true, zone = FightDrop.Zone.Teammate(accepts = false)))
    }

    @Test
    fun allyOrSelfGoesOnATeammateOrYou() {
        // Divine Shield, and Heal since 2026-11-21: dropped on a monster it heals you.
        assertEquals(FightDrop.Result.CastOnYou, FightDrop.result("allyOrSelf", selfLegal = true, zone = FightDrop.Zone.Monster))
        assertEquals(FightDrop.Result.CastOnYou, FightDrop.result("allyOrSelf", selfLegal = true, zone = FightDrop.Zone.You))
        assertEquals(FightDrop.Result.CastOnTeammate, FightDrop.result("allyOrSelf", selfLegal = true, zone = FightDrop.Zone.Teammate(accepts = true)))
    }

    @Test
    fun allyCardsCantGoOnYouSoAMonsterDropKeepsTodaysTeammateRule() {
        // Guard Ally, Mana Gift, Revive.
        assertEquals(FightDrop.Result.TeammateOnly, FightDrop.result("ally", selfLegal = false, zone = FightDrop.Zone.Monster))
        assertEquals(FightDrop.Result.Refuse, FightDrop.result("ally", selfLegal = false, zone = FightDrop.Zone.You))
        assertEquals(FightDrop.Result.CastOnTeammate, FightDrop.result("ally", selfLegal = false, zone = FightDrop.Zone.Teammate(accepts = true)))
        assertEquals(FightDrop.Result.Refuse, FightDrop.result("ally", selfLegal = false, zone = FightDrop.Zone.Teammate(accepts = false)))
    }

    @Test
    fun selfIsLegalForSelfAndAllyOrSelfOnly() {
        assertTrue(FightDrop.selfLegal("self"))
        assertTrue(FightDrop.selfLegal("allyOrSelf"))
        assertFalse(FightDrop.selfLegal("ally"))
        assertFalse(FightDrop.selfLegal("monster"))
    }
}

/**
 * Which drop targets light up (RRNet PlayerView: the party's and the You card's `armed`): a potion picked or being dragged
 * lights both; a card lights the party when it can go on a teammate, and the You card when it can go on you.
 */
class FightArmTest {
    @Test
    fun aPotionPickedOrDraggedLightsTheParty() {
        assertTrue(FightArm.party(potionHeld = true, cardTarget = null))
        assertTrue(FightArm.party(potionHeld = true, cardTarget = "monster"))
    }

    @Test
    fun aPotionPickedOrDraggedLightsYou() {
        assertTrue(FightArm.you(potionHeld = true, cardTarget = null))
    }

    @Test
    fun cardsLightWhoTheyCanGoOn() {
        assertTrue(FightArm.party(potionHeld = false, cardTarget = "ally"))
        assertTrue(FightArm.party(potionHeld = false, cardTarget = "allyOrSelf"))
        assertFalse(FightArm.party(potionHeld = false, cardTarget = "self"))
        assertFalse(FightArm.party(potionHeld = false, cardTarget = "monster"))
        assertTrue(FightArm.you(potionHeld = false, cardTarget = "self"))
        assertTrue(FightArm.you(potionHeld = false, cardTarget = "allyOrSelf"))
        assertFalse(FightArm.you(potionHeld = false, cardTarget = "ally"))
        assertFalse(FightArm.you(potionHeld = false, cardTarget = "monster"))
    }

    @Test
    fun nothingHeldLightsNothing() {
        assertFalse(FightArm.party(potionHeld = false, cardTarget = null))
        assertFalse(FightArm.you(potionHeld = false, cardTarget = null))
    }
}
