package com.ditto.runeraid.tournament

import com.ditto.runeraid.rules.ArenaRoomEnd
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class WatchTest {
    private fun hit(
        weakness: Boolean = false, blocked: Boolean = false, reflected: Boolean = false, knockedOut: Boolean = false,
        poison: Boolean = false, selfCast: Boolean = false,
    ) = WatchHit(0, 1, 2, 12, weakness, blocked, reflected, knockedOut, poison, selfCast)

    private fun line(h: WatchHit) = Watch.hitLine(h, "Vex", "Mara", "Fireball", Watch.text)

    @Test fun hitLineNamesBothHeroes() {
        assertEquals("Vex hits Mara with Fireball: 12", line(hit()))
    }

    @Test fun weakSpotWrapsTheHitLine() {
        assertEquals("Vex hits Mara with Fireball: 12 Weak spot!", line(hit(weakness = true)))
    }

    @Test fun knockoutWinsOverEveryOtherFlag() {
        assertEquals("Mara is knocked out!",
            line(hit(weakness = true, blocked = true, reflected = true, knockedOut = true, poison = true, selfCast = true)))
    }

    @Test fun poisonAndSelfCastLines() {
        assertEquals("Poison hurts Mara: 12", line(hit(poison = true, blocked = true)))
        assertEquals("Vex casts Fireball", line(hit(selfCast = true, poison = true)))
    }

    @Test fun blockedAndReflectedLines() {
        assertEquals("Mara blocks Vex's Fireball", line(hit(blocked = true, reflected = true)))
        assertEquals("Mara reflects Vex's Fireball", line(hit(reflected = true, weakness = true)))
    }

    /** Phase 6, Decision 7: spectators and the booth say "{name} wins by forfeit"; other ends keep the screen's own wins line. */
    @Test fun watchResultLineForAForfeit() {
        assertEquals("{name} wins by forfeit", Watch.text.winsByForfeit)
        val phone = Registration.phoneText.watchWins
        val booth = Registration.hostText.boothWins
        assertEquals("Vex wins by forfeit", Watch.resultLine(ArenaRoomEnd.FORFEIT, "Vex", phone))
        assertEquals("Vex wins by forfeit", Watch.resultLine(ArenaRoomEnd.FORFEIT, "Vex", booth))
        assertEquals("Vex wins!", Watch.resultLine(ArenaRoomEnd.KNOCKOUT, "Vex", phone))
        assertEquals("Mara wins!", Watch.resultLine(ArenaRoomEnd.TIME_HP, "Mara", booth))
        assertNull(Watch.resultLine(ArenaRoomEnd.REPLAY, null, phone))          // a tie: the screen's replay line
        assertNull(Watch.resultLine(ArenaRoomEnd.KNOCKOUT, null, phone))
    }

    /** Final fix wave, M5: the card fallback and the Back label while watching are shared text, the same on both phones. */
    @Test fun watchFallbackAndBackLabelAreSharedText() {
        val x = Registration.phoneText
        assertEquals("a card", x.aCard)
        assertEquals("Stop watching", x.stopWatchingLabel)
    }

    // ---- phase 7: 2v2 ----

    private fun assist(
        healed: Int = 0, power: Int = 0, revived: Boolean = false, shielded: Boolean = false, guarded: Boolean = false,
    ) = WatchAssist(1, 0, 316, healed, power, revived, shielded, guarded)

    private fun assistLine(a: WatchAssist, caster: String = "Mara", target: String = "Vex", card: String = "Heal") =
        Watch.assistLine(a, caster, target, card, Watch.text)

    /** A partner card's line (`TourneyAssist`), names by hero name; a revive says so whatever else it carries. */
    @Test fun watchAssistLines() {
        assertEquals("Mara heals Vex", assistLine(assist(healed = 14)))
        assertEquals("Mara shields Vex", assistLine(assist(shielded = true)))
        assertEquals("Gorin guards Mara", assistLine(assist(guarded = true), caster = "Gorin", target = "Mara"))
        assertEquals("Vex gives Mara power", assistLine(assist(power = 3), caster = "Vex", target = "Mara"))
        assertEquals("Mara revives Vex", assistLine(assist(revived = true, healed = 40)))
        // nothing gained (a heal at full HP, a gift onto a full bar): the plain cast line
        assertEquals("Mara casts Mana Gift", assistLine(assist(), card = "Mana Gift"))
        val x = Watch.text
        assertEquals("{caster} heals {target}", x.heals); assertEquals("{caster} shields {target}", x.shields)
        assertEquals("{caster} guards {target}", x.guards); assertEquals("{caster} gives {target} power", x.givesPower)
        assertEquals("{caster} revives {target}", x.revives)
    }

    /** 2v2 result lines name the team: "Vex & Mara win" (the phone's own team reads "You won!" / "You lost."). */
    @Test fun teamWinLines() {
        assertEquals("{team} win", Watch.text.teamWins)
        assertEquals("{team} win by forfeit", Watch.text.teamWinsByForfeit)
        assertEquals("{team} win", Registration.phoneText.teamWins)
        assertEquals("You won!", Registration.phoneText.youWon); assertEquals("You lost.", Registration.phoneText.youLost)
        val team = TeamName.of(listOf("Vex", "Mara"))
        assertEquals("Vex & Mara win", Watch.teamResultLine(ArenaRoomEnd.KNOCKOUT, team))
        assertEquals("Vex & Mara win", Watch.teamResultLine(ArenaRoomEnd.TIME_HP, team))
        assertEquals("Vex & Mara win by forfeit", Watch.teamResultLine(ArenaRoomEnd.FORFEIT, team))
        assertNull(Watch.teamResultLine(ArenaRoomEnd.REPLAY, team))
        assertNull(Watch.teamResultLine(ArenaRoomEnd.KNOCKOUT, null))
    }

    /**
     * Phase 7 (2v2): a hit a Guard Ally took. [WatchHit.aimed] is the hero the caster aimed at; the target is the guard who
     * lost the HP: "Mara takes Vex's Fireball for Tess: 12". Only with the aimed hero's name; a knockout still wins.
     */
    @Test fun guardedHitLine() {
        assertEquals("{target} takes {caster}'s {card} for {aimed}: {n}", Watch.text.guardedHit)
        val guarded = hit().copy(aimed = 3)
        assertEquals("Mara takes Vex's Fireball for Tess: 12", Watch.hitLine(guarded, "Vex", "Mara", "Fireball", Watch.text, aimedName = "Tess"))
        assertEquals("Mara takes Vex's Fireball for Tess: 12 Weak spot!",
            Watch.hitLine(guarded.copy(weakness = true), "Vex", "Mara", "Fireball", Watch.text, aimedName = "Tess"))
        assertEquals("Mara is knocked out!", Watch.hitLine(guarded.copy(knockedOut = true), "Vex", "Mara", "Fireball", Watch.text, aimedName = "Tess"))
        // No aimed hero (every 1v1 hit, and a 2v2 hit nobody guarded): the plain line.
        assertEquals("Vex hits Mara with Fireball: 12", Watch.hitLine(hit(), "Vex", "Mara", "Fireball", Watch.text, aimedName = "Tess"))
        assertEquals("Vex hits Mara with Fireball: 12", Watch.hitLine(guarded, "Vex", "Mara", "Fireball", Watch.text))
    }
}
