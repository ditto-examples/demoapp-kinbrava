package com.ditto.runeraid.rules

/**
 * A hybrid logical clock stamp (Kulkarni et al., "Logical Physical Clocks"): [ms] follows the match clock, [counter]
 * orders events inside one millisecond and whenever a clock had to wait for a later stamp it heard. The Arena stamps
 * every attack with one and every knockout with one, so both phones agree which hero went down first ([ArenaEndRules]).
 *
 * Two guarantees: a stamp made after hearing another is always later than it (cause before effect, whatever the
 * clocks say), and any two stamps compare the same way on both phones. For two blows that crossed in flight the order
 * is the match clock's, which is as exact as the phones' clock offset ([ClockOffset], a few ms on a good link).
 * Swift twin: `Hlc` (RRFormat), same vectors in `HlcTests`.
 */
data class Hlc(val ms: Long, val counter: Int) : Comparable<Hlc> {
    override fun compareTo(other: Hlc): Int = if (ms != other.ms) ms.compareTo(other.ms) else counter.compareTo(other.counter)

    /**
     * A cast's stamp as its target takes it: no more than [windowMs] before or after the target's match clock. A clock
     * that is far off (or a phone that lies about when it cast) would otherwise win every tie, or drag both clocks
     * into the future. Honest stamps are a link delay old, far inside the window.
     */
    fun within(nowMs: Long, windowMs: Long): Hlc = when {
        ms < nowMs - windowMs -> Hlc(nowMs - windowMs, 0)
        ms > nowMs + windowMs -> Hlc(nowMs + windowMs, 0)
        else -> this
    }

    /**
     * A reported knockout as the other phone takes it: a hero can't have been knocked out later than now on the
     * receiver's match clock (plus [windowMs] for clock error), so claiming a late knockout to win a double one is capped.
     */
    fun noLaterThan(nowMs: Long, windowMs: Long): Hlc = if (ms > nowMs + windowMs) Hlc(nowMs + windowMs, 0) else this

    companion object {
        val ZERO = Hlc(0, 0)
        const val MAX_COUNTER = 1_000_000

        /**
         * A stamp off the wire (uint64 ms, uint32 counter, as the signed values Wire hands over): never negative, and
         * a counter no clock could have reached honestly is capped, so nothing a peer sends can overflow the maths.
         */
        fun fromWire(ms: Long, counter: Int): Hlc =
            Hlc(if (ms < 0) Long.MAX_VALUE else ms, if (counter < 0 || counter > MAX_COUNTER) MAX_COUNTER else counter)
    }
}

/** One phone's clock. Not thread-safe: the owner calls it under its own lock. */
class HlcClock {
    var last: Hlc = Hlc.ZERO
        private set

    /** A local event or a send at match time [nowMs]: a stamp later than every stamp made or heard so far. */
    fun tick(nowMs: Long): Hlc {
        last = if (nowMs > last.ms) Hlc(nowMs, 0) else Hlc(last.ms, last.counter + 1)
        return last
    }

    /** A message stamped [remote] arrived at match time [nowMs]: a stamp later than it and than all of mine. */
    fun merge(remote: Hlc, nowMs: Long): Hlc {
        val ms = maxOf(nowMs, last.ms, remote.ms)
        val counter = when {
            ms == last.ms && ms == remote.ms -> maxOf(last.counter, remote.counter) + 1
            ms == last.ms -> last.counter + 1
            ms == remote.ms -> remote.counter + 1
            else -> 0
        }
        last = Hlc(ms, counter)
        return last
    }
}

/**
 * The other phone's monotonic clock minus mine, from Ping/Pong: a Pong carries the responder's clock, and the best
 * guess is that it answered halfway through the round trip. The sample with the shortest round trip (of the last
 * [KEEP]) wins, as in NTP: its error is at most half that round trip. Swift twin: `ClockOffset` (RRFormat).
 */
class ClockOffset {
    private val samples = ArrayDeque<Pair<Int, Long>>() // (rtt, offset)

    /** A Pong arrived at [nowMs] (my clock), [rttMs] after its Ping left, saying the responder's clock read [responderMs]. */
    fun add(nowMs: Long, rttMs: Int, responderMs: Long) {
        // A clock outside 0…MAX_CLOCK_MS is not a monotonic clock in ms: ignore it (and the sums can't overflow).
        if (rttMs < 0 || nowMs !in 0..MAX_CLOCK_MS || responderMs !in 0..MAX_CLOCK_MS) return
        samples.addLast(rttMs to responderMs - (nowMs - rttMs / 2))
        if (samples.size > KEEP) samples.removeFirst()
    }

    /** Their clock − mine in ms; null before the first Pong. */
    val offsetMs: Long? get() = samples.minByOrNull { it.first }?.second

    companion object {
        const val KEEP = 16
        /** 100 years in ms. */
        const val MAX_CLOCK_MS = 3_155_760_000_000L
    }
}

/**
 * How the match ended for one hero, fixed once by that hero's own phone and sent to the other (ArenaKo on the stream,
 * `ends.<playerId>` in the `arenaMatches` document). [death]: the stamp of the moment the hero was knocked out, on the
 * phone's own clock as the blow **landed** (an attack, a poison tick and a reflected hit are all stamped the same
 * way); null = the hero was standing, with [hpPerMille] of its HP, when the match ended for it (the time-out, or the
 * other hero's end arrived). Swift twin: `ArenaEnd` (RRFormat).
 */
data class ArenaEnd(val death: Hlc?, val hpPerMille: Int) {
    val knockedOut: Boolean get() = death != null
}

sealed interface EndVerdict {
    /** The other hero's end isn't here yet: keep sending mine. */
    data object Waiting : EndVerdict
    /** Both ends are known: the result is the same pure function of the same two facts on both phones. */
    data class Decided(val result: ArenaResult) : EndVerdict
    /** Nothing came for [ArenaEndRules.GIVE_UP_MS]: no result on this phone (until the other end does arrive). */
    data object NoAnswer : EndVerdict
}

/**
 * The Arena's result. **A phone never decides alone**: the result is [result] of both heroes' ends, so two phones
 * that have a result always have the same one. Swift twin: `ArenaEndRules` (RRFormat).
 */
object ArenaEndRules {
    /** A phone whose hero's end is fixed sends it again this often until it has the other's (one may be lost). */
    const val RESEND_MS = 300L

    /**
     * Without the other end for this long (stream and document both silent), the phone shows "no result" instead
     * of waiting on; the real result replaces it if the other end arrives later.
     */
    const val GIVE_UP_MS = 10_000L

    /** See [Hlc.within] and [Hlc.noLaterThan]. */
    const val STAMP_WINDOW_MS = 2_000L

    /**
     * From my side: both knocked out → the hero knocked out **first** (the earlier stamp) loses, an exact tie goes
     * to the smaller peer key; one knocked out → it loses; both standing (time-out) → the higher HP share wins, the
     * same share is a draw.
     */
    fun result(mine: ArenaEnd, theirs: ArenaEnd, mySmallerKey: Boolean): ArenaResult {
        val myDeath = mine.death
        val theirDeath = theirs.death
        return when {
            myDeath != null && theirDeath != null -> when {
                myDeath < theirDeath -> ArenaResult.LOSE
                myDeath > theirDeath -> ArenaResult.WIN
                else -> if (mySmallerKey) ArenaResult.WIN else ArenaResult.LOSE
            }
            myDeath != null -> ArenaResult.LOSE
            theirDeath != null -> ArenaResult.WIN
            mine.hpPerMille > theirs.hpPerMille -> ArenaResult.WIN
            mine.hpPerMille < theirs.hpPerMille -> ArenaResult.LOSE
            else -> ArenaResult.DRAW
        }
    }
}

/**
 * One phone's two ends for a match, fed by its ArenaClient and asked for the [verdict]. The first end of each side
 * counts; repeats are ignored. Not thread-safe: the owner calls it under its own lock. Swift twin: `EndTracker`
 * (RRFormat); `HlcTest` plays two of them against each other.
 */
class EndTracker(private val mySmallerKey: Boolean) {
    var mine: ArenaEnd? = null
        private set
    var theirs: ArenaEnd? = null
        private set
    private var sinceMs = 0L

    /** My hero's match is over as [end]. False if it already was. */
    fun iEnded(end: ArenaEnd, nowMs: Long): Boolean {
        if (mine != null) return false
        mine = end; sinceMs = nowMs
        return true
    }

    /** The other phone's end arrived (stream or document). False for a repeat. */
    fun theyEnded(end: ArenaEnd): Boolean {
        if (theirs != null) return false
        theirs = end
        return true
    }

    fun verdict(nowMs: Long): EndVerdict {
        val m = mine ?: return EndVerdict.Waiting
        val t = theirs ?: return if (nowMs - sinceMs >= ArenaEndRules.GIVE_UP_MS) EndVerdict.NoAnswer else EndVerdict.Waiting
        return EndVerdict.Decided(ArenaEndRules.result(m, t, mySmallerKey))
    }

    /** Both heroes were knocked out; [verdict] says whose knockout stands. */
    val doubleKnockout: Boolean get() = mine?.death != null && theirs?.death != null
}
