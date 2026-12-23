package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

/**
 * The replay check. A "phone" here is a hero on its own clock plus its log; the watcher's clock is `local`, and the
 * watched hero's clock is `local - D` with a link delay of `LAG` each way.
 */
class ArenaWitnessTest {
    private val b = Balance.default
    private fun wire(id: String) = b.card(id).wireId
    private val D = 50_000L   // their hero clock + D = my clock
    private val LAG = 40L

    /** The watched phone: a real hero (mage) and its log sequence. */
    private inner class Watched(classId: String = "mage") {
        val hero = ArenaHero(b, classId, 0)
        var seq = 0
        fun next() = ++seq
    }

    /** I (watcher) cast [card] at my [localMs]; it lands on them [LAG] later; they answer honestly; the answer reaches me [LAG] after that. */
    private fun hit(w: ArenaWitness, them: Watched, castId: Int, card: String, localMs: Long, lie: ((ArenaHitOutcome) -> ArenaHitOutcome)? = null): ArenaHitOutcome {
        w.iCast(castId, wire(card), 1f, localMs)
        val at = localMs + LAG - D
        val real = them.hero.receiveHit(wire(card), 1f, at)
        return w.theyTook(them.next(), at, castId, lie?.invoke(real) ?: real, localMs + 2 * LAG)
    }

    private fun end(w: ArenaWitness, them: Watched, at: Long, dead: Boolean? = null, hp: Int? = null, stampMs: Long? = null): ArenaEnd {
        val v = them.hero.view(at)
        val isDead = dead ?: v.knockedOut
        // match clock = my clock here (matchMinusLocal 0); an honest stamp is the moment it happened.
        return w.theirEnd(isDead, stampMs ?: (at + D), 0, hp ?: v.hpPerMille, at, them.seq, at + D + LAG, 0)
    }

    @Test
    fun anHonestFightReplaysExactly() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        var t = 51_000L
        // They cast on themselves and at me, I hit them, they count my answer: every entry checks out.
        val shield = them.hero.deckCard("mana_shield")
        if (shield != null) { them.hero.prepareCast(shield, t - D); w.theyCast(them.next(), t - D, 0, shield, t + LAG) }
        repeat(6) { i ->
            t += 1_500
            val out = hit(w, them, 10 + i, "cleave", t)
            assertEquals(them.hero.view(t + LAG - D).hp, w.replayed(t + LAG - D).hp)
            assertFalse(out.knockedOut && them.hero.view(t).hp > 0)
        }
        val their = them.hero.view(t - D).hand.first { b.cardByWireId(it)!!.isAttack && b.cardByWireId(it)!!.cost <= them.hero.view(t - D).powerMilli / 1000 }
        assertEquals(CastStatus.OK, them.hero.prepareCast(their, t + 100 - D))
        w.theyCast(them.next(), t + 100 - D, 7, their, t + 100 + LAG)
        w.iAnswered(7, 9, false, 0, t + 100 + LAG)
        them.hero.recordHit(their, 9, false, 0, t + 100 + 2 * LAG - D)
        w.theyRecorded(them.next(), t + 100 + 2 * LAG - D, 7, t + 100 + 3 * LAG)
        val claim = them.hero.view(t + 500 - D)
        val used = end(w, them, t + 500 - D)
        assertNull(w.dispute)
        assertTrue(w.verified)
        assertEquals(ArenaEnd(null, claim.hpPerMille), used)
    }

    private fun ArenaHero.deckCard(id: String): Int? = view(0).hand.firstOrNull { it == b.card(id).wireId }

    @Test
    fun anHonestKnockoutKeepsItsOwnStamp() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        var t = 51_000L; var id = 1
        var out: ArenaHitOutcome
        do { t += 400; out = hit(w, them, id++, "cleave", t) } while (!out.knockedOut)
        val used = end(w, them, t + LAG - D)
        assertNull(w.dispute)
        assertEquals(ArenaEnd(Hlc(t + LAG, 0), 0), used) // exactly what they reported
    }

    @Test
    fun aHitThatClaimsLessDamageIsCaughtAndTheReplayGoesOnWithTheTruth() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        val out = hit(w, them, 1, "cleave", 51_000) { it.copy(damage = 0) }
        assertNotNull(w.dispute)
        assertTrue(out.damage > 0)                       // I count what the rules give
        assertEquals(b.heroClass("mage").arenaHp - out.damage, w.replayed(1_100).hp)
    }

    @Test
    fun aShieldThatWasNeverCastIsCaught() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        hit(w, them, 1, "cleave", 51_000) { it.copy(damage = 0, blocked = true) }
        assertTrue(w.dispute!!.contains("hit 1"))
    }

    @Test
    fun aCardThatIsNotInHandOrNotPaidForIsCaught() {
        val w = ArenaWitness(b, "mage")
        w.theyCast(1, 1_000, 1, wire("cleave"), 51_050) // a Warrior card from a Mage
        assertNotNull(w.dispute)
        val w2 = ArenaWitness(b, "mage"); val hand = ArenaHero(b, "mage", 0).view(0).hand
        var seq = 1
        repeat(12) { w2.theyCast(seq++, 1_000, seq, hand.first { b.cardByWireId(it)!!.cost > 0 }, 51_050) } // no power for all that
        assertNotNull(w2.dispute)
    }

    @Test
    fun aKnockoutThatIsNeverReportedIsCaught() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        var t = 51_000L; var id = 1
        var out: ArenaHitOutcome
        do { t += 400; out = hit(w, them, id++, "cleave", t) } while (!out.knockedOut)
        assertNull(w.dispute)
        val used = end(w, them, t + 5_000 - D, dead = false, hp = 1000) // "I was standing at full HP"
        assertTrue(w.dispute!!.contains("claims to stand"))
        assertNotNull(used.death)
        // The replayed knockout is placed where my own clock boxed it in: between my cast and its answer.
        assertTrue(used.death!!.ms in t..(t + 2 * LAG))
    }

    @Test
    fun aWrongHpShareAtTheTimeOutIsCaught() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        hit(w, them, 1, "cleave", 51_000)
        val real = them.hero.view(40_000).hpPerMille
        val used = end(w, them, 40_000, hp = 1000)
        assertNotNull(w.dispute)
        assertEquals(ArenaEnd(null, real), used)
    }

    @Test
    fun aKnockoutStampedLaterThanItCanHaveHappenedIsCaught() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        var t = 51_000L; var id = 1
        var out: ArenaHitOutcome
        do { t += 400; out = hit(w, them, id++, "cleave", t) } while (!out.knockedOut)
        val used = end(w, them, t + LAG - D, stampMs = t + 5_000) // "…but I went down 5 s later"
        assertNotNull(w.dispute)
        assertTrue(used.death!!.ms in t..(t + 2 * LAG))
    }

    @Test
    fun aHitMovedInTimeBreaksTheClock() {
        // The glow is on for 2 s, then off for 2 s: a phone that says my hit landed 2 s later than it can have.
        val w = ArenaWitness(b, "mage"); val them = Watched()
        hit(w, them, 1, "cleave", 51_000)                      // boxes their clock in to 80 ms
        w.iCast(2, wire("cleave"), 1f, 52_000)
        val at = 52_000 + LAG - D + 2_000
        val real = them.hero.receiveHit(wire("cleave"), 1f, at)
        w.theyTook(them.next(), at, 2, real, 52_000 + 2 * LAG)
        assertTrue(w.dispute!!.contains("don't fit one clock"))
    }

    @Test
    fun anUnansweredHitIsNotHeldAgainstThem() {
        // A stream that dropped and reconnected loses messages: a cast with no answer is not a lie.
        val w = ArenaWitness(b, "mage"); val them = Watched()
        hit(w, them, 1, "cleave", 51_000)
        w.iCast(2, wire("cleave"), 1f, 52_000) // never answered
        end(w, them, 60_000 - D)
        assertNull(w.dispute)
    }

    @Test
    fun aMissedEntryStopsTheReplayWithoutADispute() {
        val w = ArenaWitness(b, "mage"); val them = Watched()
        hit(w, them, 1, "cleave", 51_000)
        them.next() // an entry that never reached me
        val claimed = ArenaHitOutcome(0, weakness = false, knockedOut = false)
        w.iCast(2, wire("cleave"), 1f, 52_000)
        assertEquals(claimed, w.theyTook(them.next(), 2_040, 2, claimed, 52_080)) // taken as it comes
        assertFalse(w.verified)
        assertNull(w.dispute)
        assertEquals(ArenaEnd(null, 1000), w.theirEnd(false, 0, 0, 1000, 9_000, them.seq, 59_040, 0))
    }
}
