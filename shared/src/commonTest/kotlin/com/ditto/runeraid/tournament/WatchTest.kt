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
}
