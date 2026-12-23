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
class ArenaWitness(private val balance: Balance, theirClassId: String, drawKey: String = theirClassId) {
    private val shadow = ArenaHero(balance, theirClassId, 0, drawKey)
    private val engine = NativeWitness(shadow.native)
    val verified: Boolean get() = engine.verified()
    val dispute: String? get() = engine.dispute()

    fun iCast(castId: Int, cardWireId: Int, multiplier: Float, localMs: Long) =
        engine.sent(castId,cardWireId,multiplier,localMs)

    fun iAnswered(theirCastId: Int, damage: Int, weakness: Boolean, reflected: Int, localMs: Long) =
        engine.answered(theirCastId,damage,weakness,reflected,localMs)

    fun theyCast(seq: Int, atMs: Long, castId: Int, cardWireId: Int, localMs: Long) =
        engine.cast(seq,atMs,castId,cardWireId,localMs)

    fun theyTook(seq: Int, atMs: Long, myCastId: Int, claimed: ArenaHitOutcome, localMs: Long): ArenaHitOutcome {
        val r = engine.took(seq,atMs,myCastId,claimed.damage,claimed.weakness,claimed.knockedOut,
            claimed.blocked,claimed.reflected,localMs)
        return ArenaHitOutcome(r[0],r[1] != 0,r[2] != 0,r[3] != 0,r[4])
    }

    fun theyRecorded(seq: Int, atMs: Long, theirCastId: Int, localMs: Long) = engine.record(seq,atMs,theirCastId,localMs)

    fun theirEnd(dead: Boolean, stampMs: Long, stampCounter: Int, hpPerMille: Int, atMs: Long, logSeq: Int,
                 localMs: Long, matchMinusLocalMs: Long, clockKnown: Boolean = true): ArenaEnd {
        val r = engine.end(logSeq,atMs,dead,stampMs,stampCounter,if (dead) 0 else hpPerMille,localMs,matchMinusLocalMs,clockKnown)
        return ArenaEnd(if (r[2] != 0L) Hlc(r[0],r[1].toInt()) else null, r[3].toInt())
    }

    fun replayed(atMs: Long): ArenaHeroView = shadow.view(engine.replayAt(atMs))

    companion object {
        /** Rounding between two millisecond clocks, and their drift over a match. */
        const val CLOCK_SLACK_MS = 25L
        /** A knockout stamp against the replayed time: the phones' clock offset error, and a stamp held up by the clock rule. */
        const val STAMP_SLACK_MS = 500L
    }
}
