package com.ditto.runeraid.rules

/**
 * One phone's check on the other hero in the 1v1 Arena (no host, no referee): it replays the opponent's hero from
 * the opponent's own log and compares every claim with what the rules give.
 *
 * The log is everything that changes a hero, in order, each entry with a sequence number and the time on the hero's
 * own clock (`at_ms`, ms since that hero was made): the cards it cast (ArenaCast, ArenaNote), the hits it took
 * (ArenaHit), and when it counted my answers to its casts (ArenaNote). [ArenaHero] is exact integer rules on those
 * inputs, so a second [ArenaHero] fed the same log is in the same state. The witness then knows:
 * - whether a card was in hand and paid for ([theyCast]);
 * - what each of my hits really did: damage, weakness, shield, knockout ([theyTook] returns the replay's answer);
 * - the hero's real end: whether it is knocked out and its HP share ([theirEnd] returns the end by the rules).
 *
 * An attack of mine that is never answered is not held against the other phone: a stream that drops and reconnects
 * loses messages, and that is not a lie.
 *
 * Times can't be checked exactly, only boxed in: an entry about my cast happened after I sent that cast and before
 * its answer reached me. Every entry narrows the one unknown (their hero clock against my clock); a log whose times
 * fit no single offset is a lie. So a phone can shift a hit by at most its fastest round trip.
 *
 * A problem is kept in [dispute] (the first one), the replay goes on with what really happened, and this phone's
 * result uses the replayed end. If an entry never arrives (a lost message) the replay can't continue: [verified]
 * turns false and the claims are taken as they come. Two honest phones never dispute: the replay equals the claims.
 *
 * All `localMs` are this phone's own clock. Not thread-safe: the owner calls it under its own lock.
 */
class ArenaWitness(private val balance: Balance, theirClassId: String) {
    private val shadow = ArenaHero(balance, theirClassId, 0)
    private var nextSeq = 1
    private var lastAtMs = 0L
    /** Their hero clock + d = my clock, for some d in [dLo, dHi]. */
    private var dLo = Long.MIN_VALUE
    private var dHi = Long.MAX_VALUE
    /** The hero-clock time of the entry after which the replayed hero was first down. */
    private var downAtMs: Long? = null

    private class Sent(val cardWireId: Int, val multiplier: Float, val localMs: Long, var answered: Boolean = false)
    private class Answer(val damage: Int, val weakness: Boolean, val reflected: Int, val localMs: Long)
    private val myCasts = HashMap<Int, Sent>()
    private val myAnswers = HashMap<Int, Answer>()
    private val theirCasts = HashMap<Int, Int>() // their cast id → card

    /** False once a log entry was missed: nothing after it can be replayed. */
    var verified = true
        private set

    /** The first thing in their log the rules don't allow; null while everything checks out. */
    var dispute: String? = null
        private set

    /** I sent an attack ([castId]) at [localMs]. */
    fun iCast(castId: Int, cardWireId: Int, multiplier: Float, localMs: Long) {
        myCasts[castId] = Sent(cardWireId, multiplier, localMs)
    }

    /** I answered their cast [theirCastId] (my ArenaHit) at [localMs]. */
    fun iAnswered(theirCastId: Int, damage: Int, weakness: Boolean, reflected: Int, localMs: Long) {
        myAnswers[theirCastId] = Answer(damage, weakness, reflected, localMs)
    }

    /** Their log: a card cast at [atMs]. [castId]: the ArenaCast's id for an attack, 0 for a card on themselves. */
    fun theyCast(seq: Int, atMs: Long, castId: Int, cardWireId: Int, localMs: Long) {
        if (!step(seq, atMs, localMs, notBeforeLocalMs = null)) return
        if (castId != 0) theirCasts[castId] = cardWireId
        val status = shadow.prepareCast(cardWireId, atMs)
        if (status != CastStatus.OK) problem("cast card $cardWireId at $atMs ms: ${status.name}")
        noteDown(atMs)
    }

    /**
     * Their log: my cast [myCastId] landed at [atMs], with their [claimed] outcome. Returns what really happened
     * (the replay's outcome; the claim itself once the log can't be replayed any more).
     */
    fun theyTook(seq: Int, atMs: Long, myCastId: Int, claimed: ArenaHitOutcome, localMs: Long): ArenaHitOutcome {
        val cast = myCasts[myCastId]
        if (!step(seq, atMs, localMs, notBeforeLocalMs = cast?.localMs)) return claimed
        if (cast == null) { problem("answered a cast I never sent ($myCastId)"); return claimed }
        if (cast.answered) { problem("answered cast $myCastId twice"); return claimed }
        cast.answered = true
        val real = shadow.receiveHit(cast.cardWireId, cast.multiplier, atMs)
        if (real != claimed) problem("hit $myCastId at $atMs ms: claimed $claimed, the rules give $real")
        noteDown(atMs)
        return real
    }

    /** Their log: at [atMs] they counted my answer to their cast [theirCastId] (Siphon heals, a reflected share hurts). */
    fun theyRecorded(seq: Int, atMs: Long, theirCastId: Int, localMs: Long) {
        val answer = myAnswers[theirCastId]
        if (!step(seq, atMs, localMs, notBeforeLocalMs = answer?.localMs)) return
        val card = theirCasts[theirCastId]
        if (answer == null || card == null) { problem("counted an answer I never sent (cast $theirCastId)"); return }
        shadow.recordHit(card, answer.damage, answer.weakness, answer.reflected, atMs)
        noteDown(atMs)
    }

    /**
     * Their end as they claim it ([dead] with the stamp, or standing with [hpPerMille]), fixed at [atMs] after
     * [logSeq] log entries. Returns the end to use: the claim when it matches the replay (always, between honest
     * phones) or can't be checked; else the replayed one. [matchMinusLocalMs]: my match clock minus my own clock,
     * to turn a replayed knockout time into a stamp; [clockKnown] false = this phone has no clock offset yet, so a
     * knockout's stamp isn't checked against the replayed time.
     */
    fun theirEnd(dead: Boolean, stampMs: Long, stampCounter: Int, hpPerMille: Int, atMs: Long, logSeq: Int, localMs: Long, matchMinusLocalMs: Long, clockKnown: Boolean = true): ArenaEnd {
        val claim = ArenaEnd(if (dead) Hlc(stampMs, stampCounter) else null, if (dead) 0 else hpPerMille)
        if (!verified) return claim
        if (logSeq != nextSeq - 1) { verified = false; return claim } // entries of theirs never reached me
        if (atMs < lastAtMs) problem("the end is before the last log entry ($atMs < $lastAtMs ms)")
        bound(atMs, localMs, notBeforeLocalMs = null)
        val view = shadow.view(maxOf(atMs, lastAtMs))
        noteDown(maxOf(atMs, lastAtMs))
        val downAt = downAtMs
        if (!view.knockedOut) {
            // Claiming a knockout the replay doesn't show only costs them the match: take it.
            if (dead) return claim
            if (view.hpPerMille != hpPerMille) problem("ended standing with $hpPerMille per mille, the rules give ${view.hpPerMille}")
            return ArenaEnd(null, view.hpPerMille)
        }
        // The replayed hero is down. When: between downAt + dLo and downAt + dHi on my clock.
        val at = downAt ?: atMs
        val latest = if (dHi == Long.MAX_VALUE) localMs else at + dHi
        val earliest = if (dLo == Long.MIN_VALUE) latest else minOf(at + dLo, latest)
        if (dead) {
            val claimedLocal = stampMs - matchMinusLocalMs
            if (!clockKnown || claimedLocal in (earliest - STAMP_SLACK_MS)..(latest + STAMP_SLACK_MS)) return claim
            problem("knocked out at ${claimedLocal - earliest} ms after the earliest moment it can have been (window ${latest - earliest} ms)")
        } else {
            problem("claims to stand with $hpPerMille per mille, but the rules knocked it out at $at ms")
        }
        return ArenaEnd(Hlc((earliest + latest) / 2 + matchMinusLocalMs, 0), 0)
    }

    /** The replayed hero now (their hero clock [atMs]); for logs and tests. */
    fun replayed(atMs: Long): ArenaHeroView = shadow.view(maxOf(atMs, lastAtMs))

    private fun noteDown(atMs: Long) {
        if (downAtMs == null && shadow.knockedOut) downAtMs = atMs
    }

    /** The log's next entry: in sequence, not back in time, and inside what my own clock allows. */
    private fun step(seq: Int, atMs: Long, localMs: Long, notBeforeLocalMs: Long?): Boolean {
        if (!verified) return false
        if (seq != nextSeq) { verified = false; return false }
        nextSeq++
        if (atMs < lastAtMs) { problem("log time went back ($atMs < $lastAtMs ms)"); bound(lastAtMs, localMs, notBeforeLocalMs); return true }
        lastAtMs = atMs
        bound(atMs, localMs, notBeforeLocalMs)
        return true
    }

    /** It happened at [atMs] on their clock, before [localMs] and after [notBeforeLocalMs] on mine. */
    private fun bound(atMs: Long, localMs: Long, notBeforeLocalMs: Long?) {
        dHi = minOf(dHi, localMs - atMs)
        if (notBeforeLocalMs != null) dLo = maxOf(dLo, notBeforeLocalMs - atMs)
        if (dLo != Long.MIN_VALUE && dHi != Long.MAX_VALUE && dLo > dHi + CLOCK_SLACK_MS) {
            problem("log times don't fit one clock (off by ${dLo - dHi} ms)")
        }
    }

    private fun problem(what: String) {
        if (dispute == null) dispute = what
    }

    companion object {
        /** Rounding between two millisecond clocks, and their drift over a match. */
        const val CLOCK_SLACK_MS = 25L
        /** A knockout stamp against the replayed time: the phones' clock offset error, and a stamp held up by the clock rule. */
        const val STAMP_SLACK_MS = 500L
    }
}
