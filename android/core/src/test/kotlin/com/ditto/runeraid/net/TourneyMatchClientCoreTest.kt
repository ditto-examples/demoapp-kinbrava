package com.ditto.runeraid.net

import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.PhaseChange
import com.ditto.runeraid.proto.TourneyAimLine
import com.ditto.runeraid.proto.TourneyAssist
import com.ditto.runeraid.proto.TourneyCast
import com.ditto.runeraid.proto.TourneyCastResult
import com.ditto.runeraid.proto.TourneyCastStatus
import com.ditto.runeraid.proto.TourneyEnd
import com.ditto.runeraid.proto.TourneyHeroState
import com.ditto.runeraid.proto.TourneyHello
import com.ditto.runeraid.proto.TourneyHit
import com.ditto.runeraid.proto.TourneyMatch
import com.ditto.runeraid.proto.TourneyOutcome
import com.ditto.runeraid.proto.TourneyPhase
import com.ditto.runeraid.proto.TourneyRole
import com.ditto.runeraid.proto.TourneySeat
import com.ditto.runeraid.proto.TourneyState
import com.ditto.runeraid.proto.TourneyWelcome
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.tournament.TourneyStatus
import com.ditto.runeraid.tournament.WatchAssist
import com.ditto.runeraid.tournament.WatchHit
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The phone's side of a host-run tournament match ([TourneyMatchClientCore], driven by [TourneyMatchClient]) against a
 * fake hub: what it says when, which step the screen shows, and that it never casts outside live play (plan Decisions 3,
 * 5, 7; Review Focus 2). Swift twin: RRFormatTests `TourneyMatchClientCoreTests`, same names and vectors.
 */
class TourneyMatchClientCoreTest {
    private val me: ByteString = byteArrayOf(0x0a, 0x0a).toByteString()
    private val them: ByteString = byteArrayOf(0x0b, 0x0b).toByteString()
    private val hash12: ByteString = byteArrayOf(1, 2).toByteString()

    private class Wire {
        val sent = mutableListOf<Pair<Envelope, Boolean>>()
        var nowMs = 10_000L
        /** Phase 6: what the core logged (a corrected result is logged). */
        val logs = mutableListOf<String>()
        val hellos get() = sent.filter { it.first.tourney_hello != null }
        val readies get() = sent.mapNotNull { it.first.tourney_ready }
        val casts: List<TourneyCast> get() = sent.mapNotNull { it.first.tourney_cast }
    }

    private fun makeCore(wire: Wire) =
        TourneyMatchClientCore(send = { e, live -> wire.sent += e to live }, now = { wire.nowMs }, log = { wire.logs += it }, protocolVersion = 10)

    private fun welcome(role: TourneyRole, slot: Int = 0, match: String = "r1m0") = Envelope(
        tourney_welcome = TourneyWelcome(role = role, slot = slot, match_id = if (role == TourneyRole.TOURNEY_ROLE_FIGHTER) match else ""),
    )

    /** Slot 0 = [me] unless [meSecond]. */
    private fun match(phase: TourneyPhase, msLeft: Int = 0, winner: Int? = null, id: String = "r1m0", meSecond: Boolean = false,
                      forfeit: Boolean = false) = Envelope(
        tourney_match = TourneyMatch(
            match_id = id, phase = phase, stage_id = "lava_bridge", ms_left = msLeft,
            seats = listOf(if (meSecond) them else me, if (meSecond) me else them).mapIndexed { i, p ->
                TourneySeat(slot = i, player_id = p, hero_class = "mage", ready = true)
            },
            outcome = winner?.let {
                TourneyOutcome(winner_slot = it, end = if (it < 0) TourneyEnd.TOURNEY_END_REPLAY
                    else if (forfeit) TourneyEnd.TOURNEY_END_FORFEIT else TourneyEnd.TOURNEY_END_KNOCKOUT)
            },
        ),
    )

    private fun started(wire: Wire, slot: Int = 0): TourneyMatchClientCore {
        val core = makeCore(wire)
        core.start("t1", "r1m0", me, "hero-1", hash12, botMode = false)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER, slot = slot), live = false)
        return core
    }

    @Test fun helloOnConnectThenReadyAfterFighterWelcome() {
        val wire = Wire()
        val core = makeCore(wire)
        core.start("t1", "r1m0", me, "hero-1", hash12, botMode = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        // A new stream gets the hello (the hub's helloProvider), and start says it on both topics.
        val h = core.helloEnvelope.tourney_hello!!
        assertTrue(h.player_id == me && h.tournament_id == "t1" && h.protocol_version == 10 && h.hero_id == "hero-1" && h.code_hash == hash12)
        assertEquals(2, wire.hellos.size)
        assertEquals(setOf(false, true), wire.hellos.map { it.second }.toSet())
        assertTrue(wire.readies.isEmpty())
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER, slot = 1), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertEquals(1, core.mySlot)
        assertEquals(1, wire.readies.size)
        assertEquals("r1m0", wire.readies.first().match_id)
        assertEquals(false, wire.sent.last().second)
    }

    @Test fun noneWelcomeSendsNoReady() {
        val wire = Wire()
        val core = makeCore(wire)
        core.start("t1", "r1m0", me, "h", ByteString.EMPTY, botMode = false)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_NONE), live = false)
        assertTrue(wire.readies.isEmpty())
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.mySlot)
        // Said too early (the host's document not called yet): hello again after 2 s, so a fresh hello promotes it.
        val before = wire.hellos.size
        wire.nowMs += 1_000; core.tick()
        assertEquals(before, wire.hellos.size)
        wire.nowMs += 1_100; core.tick()
        assertEquals(before + 2, wire.hellos.size)
    }

    @Test fun castOnlyWhileLive() {
        val wire = Wire()
        val core = started(wire)
        assertFalse(core.cast(101))
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertEquals(TourneyMatchStep.Countdown(3), core.step)
        assertFalse(core.cast(101))
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        assertEquals(TourneyMatchStep.Live, core.step)
        assertTrue(core.cast(101))
        assertTrue(core.cast(102))
        assertEquals(listOf(101, 102), wire.casts.map { it.card_id })
        assertEquals(listOf(1, 1), wire.casts.map { it.target_slot })
        assertEquals(2, wire.casts.map { it.cast_id }.toSet().size)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        assertFalse(core.cast(101))
        assertEquals(2, wire.casts.size)
    }

    @Test fun stateUpdatesMeAndOpponent() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        val heroes = listOf(Triple(0, 80, 100), Triple(1, 30, 120)).map { (slot, hp, max) ->
            TourneyHeroState(slot = slot, hp = hp, max_hp = max, weakness = "fire", glowing = slot == 1)
        }
        val e = Envelope(tourney_state = TourneyState(match_id = "r1m0", ms_left = 120_000, heroes = heroes, hand = listOf(101, 102, 103), power_milli = 3_000))
        core.receive(e, live = true)
        assertEquals(listOf(101, 102, 103), core.me?.hand)
        assertEquals(3_000, core.me?.powerMilli)
        assertEquals(80, core.me?.hp)
        assertTrue(core.opponent?.hp == 30 && core.opponent?.maxHp == 120 && core.opponent?.glowing == true)
        assertEquals(120, core.secondsLeft)
        // Another match's state changes nothing.
        core.receive(Envelope(tourney_state = e.tourney_state!!.copy(match_id = "r9m9", hand = emptyList())), live = true)
        assertEquals(listOf(101, 102, 103), core.me?.hand)
    }

    @Test fun finishedShowsWonForMySlot() {
        val wire = Wire()
        val core = started(wire, slot = 1)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, meSecond = true), live = false)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1, meSecond = true), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        assertTrue(core.showingResult)
        val lost = started(Wire(), slot = 0)
        lost.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        assertEquals(TourneyMatchStep.Finished(won = false), lost.step)
        // The result shows for 4 s, then the ladder.
        wire.nowMs += 3_900; core.tick()
        assertFalse(core.resultDone)
        wire.nowMs += 200; core.tick()
        assertTrue(core.resultDone)
    }

    @Test fun replayGoesBackToReady() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        // A REPLAY outcome may carry no hp lists at all.
        core.receive(match(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        assertEquals(TourneyMatchStep.Replay, core.step)
        assertTrue(core.showingResult)
        wire.nowMs += 4_100; core.tick()
        // Called again, still ready (the host never re-sends CALLED after a REPLAY).
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertFalse(core.resultDone)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 2_500), live = false)
        assertEquals(TourneyMatchStep.Countdown(3), core.step)
        // The countdown counts down on the phone's clock between the host's seconds.
        wire.nowMs += 1_000; core.tick()
        assertEquals(TourneyMatchStep.Countdown(2), core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        assertTrue(core.cast(101))
    }

    @Test fun aNewMatchIdSendsANewHello() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        val before = wire.hellos.size
        // The same match again: nothing new.
        core.start("t1", "r1m0", me, "hero-1", ByteString.EMPTY, botMode = false)
        assertEquals(before, wire.hellos.size)
        core.start("t1", "r2m0", me, "hero-1", ByteString.EMPTY, botMode = false)
        assertEquals(before + 2, wire.hellos.size)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertEquals("r2m0", core.matchId)
        assertNull(core.me)
        // The old match's messages no longer count.
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 1_000, id = "r1m0"), live = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER, slot = 0, match = "r2m0"), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
    }

    @Test fun autoPlayCastsAtMostEveryBotInterval() {
        val wire = Wire()
        val core = started(wire)
        core.autoPick = { mine, _ -> mine.hand.firstOrNull() }
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(Envelope(tourney_state = TourneyState(match_id = "r1m0", heroes = listOf(TourneyHeroState(), TourneyHeroState(slot = 1)), hand = listOf(101))), live = true)
        core.tick()
        assertEquals(1, wire.casts.size)
        wire.nowMs += 1_000; core.tick()
        assertEquals(1, wire.casts.size)
        wire.nowMs += 600; core.tick()
        assertEquals(2, wire.casts.size)
    }

    @Test fun autoPlaySkipsBlockedHealingUntilTheHostClearsIt() {
        val wire = Wire()
        val core = started(wire)
        core.autoPick = { mine, _ -> mine.hand.firstOrNull() }
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        val state = TourneyState(match_id = "r1m0", heroes = listOf(TourneyHeroState(), TourneyHeroState(slot = 1)),
            hand = listOf(1012, 1001), blocked_cards = listOf(1012))
        core.receive(Envelope(tourney_state = state), live = true)
        core.tick()
        assertEquals(listOf(1001), wire.casts.map { it.card_id })
        assertEquals(listOf(1012, 1001), core.me?.hand)
        wire.nowMs += TourneyMatchClientCore.AUTO_CAST_MS
        core.receive(Envelope(tourney_state = state.copy(blocked_cards = emptyList())), live = true)
        core.tick()
        assertEquals(listOf(1001, 1012), wire.casts.map { it.card_id })
    }

    @Test fun hitsBecomeFeedback() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        val hit = TourneyHit(caster_slot = 1, target_slot = 0, card_id = 7, damage = 12)
        core.receive(Envelope(tourney_hit = hit), live = false)
        assertTrue(core.lastHitTaken?.kind == TourneyClientFeedback.Kind.HitTaken && core.lastHitTaken?.damage == 12)
        core.receive(Envelope(tourney_hit = hit.copy(caster_slot = 0, target_slot = 1, weakness = true)), live = false)
        assertTrue(core.lastResult?.kind == TourneyClientFeedback.Kind.MyHit && core.lastResult?.weakness == true)
        assertTrue((core.lastResult?.seq ?: 0) > (core.lastHitTaken?.seq ?: 0))
        assertTrue(core.cast(5))
        core.receive(Envelope(tourney_cast_result = TourneyCastResult(cast_id = wire.casts.last().cast_id, status = TourneyCastStatus.TOURNEY_CAST_NO_POWER)), live = false)
        assertTrue(core.lastResult?.kind == TourneyClientFeedback.Kind.Refused(CastStatus.NO_POWER) && core.lastResult?.card == 5)
    }

    /**
     * Task 7 fix round 1 (M3): a FINISHED without an outcome is "no result": neither won nor lost is claimed, no result
     * is shown, and the ladder comes back at once (the shell stops on `resultDone`). Swift twin, same vectors.
     */
    @Test fun aFinishedWithNoOutcomeClaimsNoResult() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED), live = false)
        assertFalse(core.step is TourneyMatchStep.Finished)
        assertFalse(core.showingResult)
        assertTrue(core.resultDone)
        assertNull(core.outcome)
        assertFalse(core.cast(101))
        // With an outcome it is still won or lost by my slot.
        val other = started(Wire(), slot = 0)
        other.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), other.step)
    }

    // ---- Task 7 fix round 2: host silence (Swift twin, same vectors) ----

    private fun stateOf(ms: Int = 120_000) = Envelope(tourney_state = TourneyState(match_id = "r1m0", ms_left = ms,
        heroes = listOf(TourneyHeroState(slot = 0, hp = 80, max_hp = 100), TourneyHeroState(slot = 1, hp = 30, max_hp = 120))))

    /** The host vanished mid-duel: no message for 10 s → Connecting (back works again, the hub keeps retrying). */
    @Test fun hostSilenceDuringLiveFallsBackToConnecting() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += 9_900; core.tick()
        assertEquals(TourneyMatchStep.Live, core.step)
        wire.nowMs += 100; core.tick()
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertFalse(core.cast(101))
        // The host comes back: its messages restore the step as usual.
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 100_000), live = false)
        assertEquals(TourneyMatchStep.Live, core.step)
        // The countdown falls back the same way.
        val other = started(Wire().also { it.nowMs = 50_000 })
        other.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertTrue(other.step is TourneyMatchStep.Countdown)
    }

    /** Every message from the host restarts the silence clock (a live duel gets TourneyState at 10 Hz). */
    @Test fun aStateArrivingResetsTheSilenceClock() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += 9_000; core.tick()
        core.receive(stateOf(), live = true)
        wire.nowMs += 9_000; core.tick()
        assertEquals(TourneyMatchStep.Live, core.step)
        wire.nowMs += 1_000; core.tick()
        assertEquals(TourneyMatchStep.Connecting, core.step)
        // Countdown: silence counts from the last TourneyMatch.
        val w2 = Wire()
        val cd = started(w2)
        cd.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 30_000), live = false)
        w2.nowMs += 9_999; cd.tick()
        assertTrue(cd.step is TourneyMatchStep.Countdown)
        w2.nowMs += 1; cd.tick()
        assertEquals(TourneyMatchStep.Connecting, cd.step)
    }

    /**
     * Fix round 3: a stall on a stream that stays open. After the silence fallback the host's TourneyState resumes (it
     * sends TourneyMatch LIVE only at the start or on a re-hello): the state for my match restores Live and a cast goes
     * out. A countdown is restored by its next TourneyMatch. Swift twin, same vectors.
     */
    @Test fun aStateAfterTheSilenceFallbackRestoresLive() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += TourneyMatchClientCore.HOST_SILENCE_MS; core.tick()
        assertEquals(TourneyMatchStep.Connecting, core.step)
        // Another match's state changes nothing.
        core.receive(Envelope(tourney_state = stateOf().tourney_state!!.copy(match_id = "r9m9")), live = true)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        core.receive(stateOf(), live = true)
        assertEquals(TourneyMatchStep.Live, core.step)
        assertTrue(core.cast(101))
        assertEquals(listOf(101), wire.casts.map { it.card_id })
        // The silence clock restarted with that state.
        wire.nowMs += 9_900; core.tick()
        assertEquals(TourneyMatchStep.Live, core.step)
        // Countdown: its next TourneyMatch restores it.
        val w2 = Wire()
        val cd = started(w2)
        cd.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 30_000), live = false)
        w2.nowMs += TourneyMatchClientCore.HOST_SILENCE_MS; cd.tick()
        assertEquals(TourneyMatchStep.Connecting, cd.step)
        cd.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 2_000), live = false)
        assertEquals(TourneyMatchStep.Countdown(2), cd.step)
    }

    /** The back gate follows: blocked during the duel, open again once the host's silence dropped it to Connecting. */
    @Test fun canGoBackAgainAfterHostSilence() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        fun back() = MainMenu.canGoBack(MainMenu.Screen.TOURNAMENT, seated = false, inMatch = false,
            inTourneyDuel = TourneyMatchView(running = true, step = core.step).onDuelScreen)
        assertFalse(back())
        wire.nowMs += TourneyMatchClientCore.HOST_SILENCE_MS; core.tick()
        assertTrue(back())
    }

    // ---- Fix round 1 (Swift twin) ----

    /**
     * I1: the hub's peer list is a 250 ms snapshot. A "not open" read right after the welcome (the link was never seen
     * open) keeps Ready; only an open link that then closes says connecting, and the next welcome brings Ready back.
     */
    @Test fun aStaleLinkReadRightAfterTheWelcomeKeepsReady() {
        val wire = Wire()
        val core = started(wire)
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.link(ctrlOpen = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.link(ctrlOpen = true)
        core.link(ctrlOpen = true)
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.link(ctrlOpen = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        // Still closed: nothing more; the reconnect's welcome brings Ready back.
        core.link(ctrlOpen = false)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        // A stale read after that second welcome keeps Ready again.
        core.link(ctrlOpen = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
    }

    /** A live duel keeps its screen when the link drops (the hero stands idle; same slot on reconnect). */
    @Test fun aDropMidDuelKeepsTheDuel() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.link(ctrlOpen = true)
        core.link(ctrlOpen = false)
        assertEquals(TourneyMatchStep.Live, core.step)
    }

    // ---- Final fix wave (Swift twin, same names and vectors) ----

    /**
     * Review #1: the host relaunched mid-duel and reset the match to `called`. The phone's hub reconnects, the host
     * welcomes it (FIGHTER, a Ready goes out) and sends CALLED: back to Ready (YOU'RE UP), the dead duel's clock and
     * heroes gone, no cast. START MATCH then plays it again.
     */
    @Test fun calledDuringLiveGoesBackToReady() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(stateOf(), live = true)
        assertEquals(TourneyMatchStep.Live, core.step)
        val readies = wire.readies.size
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER), live = false)
        assertEquals(readies + 1, wire.readies.size)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertTrue(core.me == null && core.opponent == null)
        assertEquals(0, core.secondsLeft)
        assertFalse(core.cast(101))
        assertTrue(wire.casts.isEmpty())
        // Ready is not a duel: the silence clock doesn't drop it.
        wire.nowMs += TourneyMatchClientCore.HOST_SILENCE_MS; core.tick()
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertEquals(TourneyMatchStep.Countdown(3), core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        assertTrue(core.cast(101))
    }

    @Test fun calledDuringCountdownGoesBackToReady() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertEquals(TourneyMatchStep.Countdown(3), core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertNull(core.countdownEndsAtMs)
        // The countdown's clock no longer moves the step.
        wire.nowMs += 1_000; core.tick()
        assertEquals(TourneyMatchStep.Ready, core.step)
        // A FINISHED result on screen is left alone (the gate decides).
        val done = started(Wire())
        done.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        done.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), done.step)
    }

    /**
     * Review #1, the phone first: its hello reaches the relaunched host before it adopted the tournament, so it gets
     * NONE: Connecting at once (not after 10 s of a frozen duel), hello again every 2 s, then Ready on the FIGHTER welcome.
     */
    @Test fun noneWelcomeDuringLiveGoesToConnecting() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(stateOf(), live = true)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_NONE), live = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.me)
        assertFalse(core.cast(101))
        // A state still in flight doesn't bring the duel back (no seat now).
        core.receive(stateOf(), live = true)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        val before = wire.hellos.size
        wire.nowMs += TourneyMatchClientCore.HELLO_RETRY_MS; core.tick()
        assertEquals(before + 2, wire.hellos.size)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
    }

    /**
     * Review #4: the Raid's `rr_ctrl` broadcasts reach every peer of the table's hub; they (and another match's
     * messages) don't restart the silence clock, so a host that stopped serving the match still drops the duel.
     */
    @Test fun aRaidMessageDoesNotResetTheSilenceClock() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += 9_000; core.tick()
        core.receive(Envelope(phase = PhaseChange()), live = false)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 1_000, id = "r9m9"), live = false)
        core.receive(Envelope(tourney_state = stateOf().tourney_state!!.copy(match_id = "r9m9")), live = true)
        assertEquals(TourneyMatchStep.Live, core.step)
        wire.nowMs += 1_000; core.tick()
        assertEquals(TourneyMatchStep.Connecting, core.step)
    }

    private val m1 = TourneyMatchGate.Match("t", "r1m0")
    private val m2 = TourneyMatchGate.Match("t", "r2m0")
    private val gate = TourneyMatchGate

    /** M1: "You won!" keeps its ~4 s when my next match is called meanwhile; then the next match starts. */
    @Test fun theResultKeepsItsTimeWhenTheNextMatchIsCalled() {
        assertEquals(TourneyMatchGate.Action.KEEP, gate.decide(true, target = m2, running = m1, showingResult = true, shown = null))
        assertEquals(TourneyMatchGate.Action.START, gate.decide(true, target = m2, running = null, showingResult = false, shown = m1))
        assertEquals(TourneyMatchGate.Action.START, gate.decide(true, target = m2, running = m1, showingResult = false, shown = null))
    }

    /** M2: a result already shown is not shown again while the document still names that match (a slow `played` write). */
    @Test fun aShownResultIsNotRepeatedWhileTheDocumentLags() {
        assertEquals(TourneyMatchGate.Action.NONE, gate.decide(true, target = m1, running = null, showingResult = false, shown = m1))
        assertEquals(TourneyMatchGate.Action.START, gate.decide(true, target = m1, running = null, showingResult = false, shown = null))
        assertEquals(TourneyMatchGate.Action.START, gate.decide(true, target = m1, running = m1, showingResult = false, shown = null))
    }

    /** Up gone: stop, unless the result is on screen; leaving the screen always stops. */
    @Test fun stopRules() {
        assertEquals(TourneyMatchGate.Action.STOP, gate.decide(true, target = null, running = m1, showingResult = false, shown = null))
        assertEquals(TourneyMatchGate.Action.KEEP, gate.decide(true, target = null, running = m1, showingResult = true, shown = null))
        assertEquals(TourneyMatchGate.Action.STOP, gate.decide(false, target = m1, running = m1, showingResult = true, shown = null))
        assertEquals(TourneyMatchGate.Action.NONE, gate.decide(true, target = null, running = null, showingResult = false, shown = null))
        assertEquals(TourneyMatchGate.Action.NONE, gate.decide(false, target = null, running = null, showingResult = false, shown = null))
    }

    /**
     * Task 7 (Android first, then Swift): a shown match is forgotten once the document names it `called` after having
     * named it `live` since it was shown (a host relaunched after a failed `played` write calls it again), so it starts
     * again; a document that still says `live` (a slow write), or another match, keeps the memory. Swift twin, same vectors.
     */
    @Test fun aShownMatchCalledAgainAfterItWasLiveStartsAgain() {
        var shown: TourneyMatchGate.Shown? = TourneyMatchGate.Shown(m1)
        // The document lags: still live. Shown stays, nothing starts.
        shown = gate.shownAfter(shown, target = m1, targetLive = true)
        assertEquals(TourneyMatchGate.Action.NONE, gate.decide(true, target = m1, running = null, showingResult = false, shown = shown?.match))
        shown = gate.shownAfter(shown, target = m1, targetLive = true)
        assertEquals(m1, shown?.match)
        // Another match or none: the memory stays.
        assertEquals(shown, gate.shownAfter(shown, target = m2, targetLive = false))
        assertEquals(shown, gate.shownAfter(shown, target = null, targetLive = false))
        // Called again after live: forgotten, and it starts.
        shown = gate.shownAfter(shown, target = m1, targetLive = false)
        assertNull(shown)
        assertEquals(TourneyMatchGate.Action.START, gate.decide(true, target = m1, running = null, showingResult = false, shown = shown?.match))
        // Shown while the document still said called (its live write slow): a called read alone doesn't forget it.
        val early = TourneyMatchGate.Shown(m1)
        assertEquals(early, gate.shownAfter(early, target = m1, targetLive = false))
        assertNull(gate.shownAfter(gate.shownAfter(early, target = m1, targetLive = true), target = m1, targetLive = false))
    }

    // ---- Phase 5: watching (Task 6; Swift twin Task 5, the same names and vectors) ----

    /** Two other players: the match a spectator watches (side A slot 0, side B slot 1). */
    private val sideA: ByteString = byteArrayOf(0x0c, 0x0c).toByteString()
    private val sideB: ByteString = byteArrayOf(0x0d, 0x0d).toByteString()

    /** Everything but hellos (a spectator sends nothing else). */
    private val Wire.nonHellos get() = sent.filter { it.first.tourney_hello == null }
    private fun Wire.helloBodies(): List<TourneyHello> = sent.mapNotNull { it.first.tourney_hello }

    private fun spectatorWelcome(match: String = "r1m0") =
        Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_SPECTATOR, match_id = match))

    private fun noneWelcome(full: Boolean) = Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_NONE, full = full))

    /** A match between [sideA] and [sideB] (or [seats] in slot order). */
    private fun watched(phase: TourneyPhase, msLeft: Int = 0, winner: Int? = null, id: String = "r1m0",
                        seats: List<ByteString> = listOf(sideA, sideB), forfeit: Boolean = false) = Envelope(
        tourney_match = TourneyMatch(
            match_id = id, phase = phase, stage_id = "lava_bridge", ms_left = msLeft,
            seats = seats.mapIndexed { i, p -> TourneySeat(slot = i, player_id = p, hero_class = if (i == 0) "warrior" else "mage", ready = true) },
            outcome = winner?.let {
                TourneyOutcome(winner_slot = it, end = if (it < 0) TourneyEnd.TOURNEY_END_REPLAY
                    else if (forfeit) TourneyEnd.TOURNEY_END_FORFEIT else TourneyEnd.TOURNEY_END_KNOCKOUT)
            },
        ),
    )

    /** A spectator's State: no hand, no power. Side A 80/100 (weakness fire), side B 30/120 (glowing). */
    private fun watchedState(id: String = "r1m0", msLeft: Int = 120_000) = Envelope(
        tourney_state = TourneyState(
            match_id = id, ms_left = msLeft,
            heroes = listOf(Triple(0, 80, 100), Triple(1, 30, 120)).map { (slot, hp, max) ->
                TourneyHeroState(slot = slot, hp = hp, max_hp = max, weakness = "fire", glowing = slot == 1)
            },
        ),
    )

    private fun hitOf(caster: Int, target: Int, card: Int, damage: Int = 0, weakness: Boolean = false, poison: Boolean = false) = Envelope(
        tourney_hit = TourneyHit(caster_slot = caster, target_slot = target, card_id = card, damage = damage, weakness = weakness, poison = poison),
    )

    private fun watching(wire: Wire, match: String = "r1m0"): TourneyMatchClientCore {
        val core = makeCore(wire)
        core.watch("t1", me, "hero-1", hash12)
        core.receive(spectatorWelcome(match), live = false)
        return core
    }

    private fun watchHit(seq: Int, caster: Int, target: Int, card: Int, damage: Int = 0, weakness: Boolean = false, poison: Boolean = false,
                         selfCast: Boolean = false) =
        TourneyWatchHit(seq, WatchHit(caster, target, card, damage, weakness, blocked = false, reflected = false, knockedOut = false,
            poison = poison, selfCast = selfCast))

    /**
     * WATCH says `TourneyHello { watch: true }` on both topics (and as every new stream's hello); WATCH again for the
     * same tournament says nothing more.
     */
    @Test fun watchSaysHelloWithWatch() {
        val wire = Wire()
        val core = makeCore(wire)
        core.watch("t1", me, "hero-1", hash12)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.feed)
        val hellos = wire.helloBodies()
        assertEquals(2, hellos.size)
        assertEquals(setOf(false, true), wire.hellos.map { it.second }.toSet())
        assertTrue(hellos.all { it.watch && it.player_id == me && it.tournament_id == "t1" && it.hero_id == "hero-1" && it.protocol_version == 10 })
        assertTrue(core.helloEnvelope.tourney_hello!!.watch)
        core.watch("t1", me, "hero-1", hash12)
        assertEquals(2, wire.hellos.size)
        assertTrue(wire.readies.isEmpty())
    }

    /**
     * SPECTATOR → watching (no Ready); the match it names arrives as `TourneyMatch` and becomes the feed. A SPECTATOR
     * welcome with no match ("") → watching, the feed waiting.
     */
    @Test fun spectatorWelcomeStartsWatching() {
        val wire = Wire()
        val core = watching(wire)
        assertEquals(TourneyMatchStep.Watching, core.step)
        assertTrue(wire.readies.isEmpty())
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals("r1m0", core.feed?.matchId)
        assertEquals(TourneyWatchPhase.Called, core.feed?.phase)
        assertNull(core.mySlot)
        val idle = watching(Wire(), match = "")
        assertEquals(TourneyMatchStep.Watching, idle.step)
        assertEquals(TourneyWatchFeed("", TourneyWatchPhase.Waiting, 0, emptyMap(), emptyList()), idle.feed)
    }

    /**
     * Review Focus 2: NONE + full → watchFull, hello again every 15 s (not 2 s); a SPECTATOR welcome then → watching,
     * and the retries stop.
     */
    @Test fun fullRetriesAfterWatchRetryMs() {
        val wire = Wire()
        val core = makeCore(wire)
        core.watch("t1", me, "hero-1", ByteString.EMPTY)
        core.receive(noneWelcome(full = true), live = false)
        assertEquals(TourneyMatchStep.WatchFull, core.step)
        assertNull(core.feed)
        assertEquals(15_000L, TourneyMatchClientCore.WATCH_RETRY_MS)
        wire.nowMs += 14_900; core.tick()
        assertEquals(2, wire.hellos.size)
        wire.nowMs += 100; core.tick()
        assertEquals(4, wire.hellos.size)
        assertTrue(wire.helloBodies().all { it.watch })
        core.receive(spectatorWelcome(), live = false)
        assertEquals(TourneyMatchStep.Watching, core.step)
        // The full retries stop (the host speaks at +5 s, so the idle hello of WATCH_IDLE_HELLO_MS isn't due either).
        wire.nowMs += 5_000
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        wire.nowMs += 10_000; core.tick()
        assertEquals(4, wire.hellos.size)
    }

    /**
     * Review Focus 4: NONE (not full) while watching → connecting, the feed gone, hello again every 2 s; a State still
     * in flight doesn't bring the watch back; the next SPECTATOR welcome does.
     */
    @Test fun noneWelcomeWhileWatchingGoesToConnecting() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watchedState(), live = true)
        core.receive(noneWelcome(full = false), live = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.feed)
        core.receive(watchedState(), live = true)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.feed)
        wire.nowMs += 1_900; core.tick()
        assertEquals(2, wire.hellos.size)
        wire.nowMs += 100; core.tick()
        assertEquals(4, wire.hellos.size)
        assertTrue(wire.helloBodies().all { it.watch })
        core.receive(spectatorWelcome(), live = false)
        assertEquals(TourneyMatchStep.Watching, core.step)
    }

    /**
     * Review Focus 4: a countdown or live match with no message from the host for 10 s → connecting and hello again at
     * once, then every 2 s; the SPECTATOR welcome brings it back with no tap. Between matches the host sends nothing,
     * so the waiting feed is never dropped for silence.
     */
    @Test fun silenceWhileWatchingGoesToConnecting() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += 9_900; core.tick()
        assertEquals(TourneyMatchStep.Watching, core.step)
        wire.nowMs += 100; core.tick()
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertEquals(4, wire.hellos.size)
        wire.nowMs += 2_000; core.tick()
        assertEquals(6, wire.hellos.size)
        core.receive(spectatorWelcome(), live = false)
        assertEquals(TourneyMatchStep.Watching, core.step)
        val w2 = Wire()
        val idle = watching(w2, match = "")
        w2.nowMs += 14_900; idle.tick()
        assertEquals(2, w2.hellos.size)
        w2.nowMs += 100; idle.tick()
        assertEquals(TourneyMatchStep.Watching, idle.step)
        assertEquals(TourneyWatchPhase.Waiting, idle.feed?.phase)
        assertEquals(4, w2.hellos.size)
    }

    /**
     * Review Focus 5: FINISHED shows the winner for `RESULT_MS`, then the waiting feed; the next match's CALLED,
     * countdown and LIVE follow on the same streams (no hello), with the last match's hits and heroes gone.
     */
    @Test fun watchingFollowsTheNextMatch() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watchedState(), live = true)
        core.receive(hitOf(caster = 0, target = 1, card = 7, damage = 12), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        assertEquals(TourneyMatchStep.Watching, core.step)
        wire.nowMs += 3_900; core.tick()
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        wire.nowMs += 200; core.tick()
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        assertEquals(TourneyMatchStep.Watching, core.step)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        assertEquals("r1m1", core.feed?.matchId)
        assertEquals(TourneyWatchPhase.Called, core.feed?.phase)
        assertEquals(emptyList(), core.feed?.hits)
        assertEquals(emptyMap(), core.feed?.heroes)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000, id = "r1m1"), live = false)
        assertEquals(TourneyWatchPhase.Countdown, core.feed?.phase)
        assertEquals(3_000L, core.feed?.msLeft)
        assertEquals(wire.nowMs + 3_000, core.countdownEndsAtMs)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1"), live = false)
        assertEquals(TourneyWatchPhase.Live, core.feed?.phase)
        assertEquals(180, core.secondsLeft)
        assertEquals(TourneyMatchStep.Watching, core.step)
        assertEquals(2, wire.hellos.size)
    }

    /**
     * Review Focus 1: my own match is called while watching (CALLED reaches the spectator; the document says up):
     * `start` keeps the hub and says hello with `watch: false` on both topics; the FIGHTER welcome makes it ready.
     */
    @Test fun upWhileWatchingSwitchesToFighter() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1", seats = listOf(them, me)), live = false)
        assertEquals("r1m1", core.feed?.matchId)
        core.start("t1", "r1m1", me, "hero-1", ByteString.EMPTY, botMode = false)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertNull(core.feed)
        val hellos = wire.helloBodies()
        assertEquals(4, hellos.size)
        assertTrue(hellos.takeLast(2).all { !it.watch && it.tournament_id == "t1" })
        assertFalse(core.helloEnvelope.tourney_hello!!.watch)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER, slot = 1, match = "r1m1"), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertEquals(1, core.mySlot)
        assertEquals(1, wire.readies.size)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1", seats = listOf(them, me)), live = false)
        assertTrue(core.cast(101))
        assertEquals(listOf(0), wire.casts.map { it.target_slot })
    }

    /** A spectator never casts or aims, not even with auto-play set (a changed app would be ignored by the host anyway). */
    @Test fun spectatorSendsNoCastOrAim() {
        val wire = Wire()
        val core = watching(wire)
        core.autoPick = { _, _ -> 101 }
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watchedState(), live = true)
        assertFalse(core.cast(101))
        core.aim(101, 0.5f)
        core.endAim()
        wire.nowMs += 2_000; core.tick()
        wire.nowMs += 2_000; core.tick()
        assertTrue(wire.nonHellos.isEmpty())
    }

    /**
     * The spectator's State fills the feed's heroes (no hand, no power) and time; every TourneyHit becomes a numbered
     * feed hit, newest first (self-cast: caster = target, not poison). Another match's State changes nothing.
     */
    @Test fun spectatorStateFillsTheFeed() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watchedState(), live = true)
        val feed = core.feed
        assertEquals(120_000L, feed?.msLeft)
        assertEquals(TourneyHeroSnapshot(80, 100, 0, emptyList(), "fire", glowing = false, knockedOut = false), feed?.heroes?.get(0))
        assertEquals(TourneyHeroSnapshot(30, 120, 0, emptyList(), "fire", glowing = true, knockedOut = false), feed?.heroes?.get(1))
        assertEquals(120, core.secondsLeft)
        assertTrue(core.me == null && core.opponent == null)
        core.receive(hitOf(caster = 0, target = 1, card = 7, damage = 12, weakness = true), live = false)
        core.receive(hitOf(caster = 1, target = 1, card = 9), live = false)
        core.receive(hitOf(caster = 1, target = 0, card = 0, damage = 3, poison = true), live = false)
        assertEquals(listOf(
            watchHit(3, caster = 1, target = 0, card = 0, damage = 3, poison = true),
            watchHit(2, caster = 1, target = 1, card = 9, selfCast = true),
            watchHit(1, caster = 0, target = 1, card = 7, damage = 12, weakness = true),
        ), core.feed?.hits)
        val base = watchedState(id = "r9m9", msLeft = 5_000).tourney_state!!
        val other = Envelope(tourney_state = base.copy(heroes = listOf(base.heroes[0].copy(hp = 1)) + base.heroes.drop(1)))
        core.receive(other, live = true)
        assertEquals(80, core.feed?.heroes?.get(0)?.hp)
        assertEquals(120_000L, core.feed?.msLeft)
    }

    // ---- Fix round 1 (Swift twin, the same names and vectors) ----

    /**
     * A result already shown is not shown again for the same match id (a re-welcome before NEXT MATCH repeats FINISHED);
     * another match's result is. A REPLAY shown is not repeated either, until that match counts down again.
     */
    @Test fun aRepeatedFinishedDoesNotShowTheResultAgain() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        wire.nowMs += 4_100; core.tick()
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        wire.nowMs += 4_100; core.tick()
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        // The next match's result shows.
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1"), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0, id = "r1m1"), live = false)
        assertEquals(TourneyWatchPhase.Finished(0), core.feed?.phase)
        // REPLAY: shown once, then called; a repeat stays called; after a new countdown it shows again.
        val w2 = Wire()
        val rp = watching(w2)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        assertEquals(TourneyWatchPhase.Replay, rp.feed?.phase)
        w2.nowMs += 4_100; rp.tick()
        assertEquals(TourneyWatchPhase.Called, rp.feed?.phase)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        assertEquals(TourneyWatchPhase.Called, rp.feed?.phase)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        assertEquals(TourneyWatchPhase.Replay, rp.feed?.phase)
    }

    /**
     * The final: the `done` document can sync before the stream's FINISHED. Watching is kept while the tournament runs,
     * while a result shows, and while the feed counts down or is live until the host has been quiet `HOST_SILENCE_MS`;
     * otherwise it ends ([TourneyWatchGate.keep]).
     */
    @Test fun theFinalsResultShowsEvenIfTheDocumentEndsFirst() {
        val g = TourneyWatchGate
        assertTrue(g.keep(running = true, cancelled = false, phase = null, hostQuietMs = 0))
        assertTrue(g.keep(running = true, cancelled = false, phase = TourneyWatchPhase.Waiting, hostQuietMs = 60_000))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Live, hostQuietMs = 0))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Live, hostQuietMs = 9_999))
        assertFalse(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Live, hostQuietMs = 10_000))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Countdown, hostQuietMs = 5_000))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Finished(1), hostQuietMs = 60_000))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Replay, hostQuietMs = 60_000))
        assertFalse(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Waiting, hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Called, hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = false, phase = null, hostQuietMs = 0))
        // With the core: the document ends mid-final, then FINISHED arrives; the winner shows for RESULT_MS, then it ends.
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        wire.nowMs += 3_000
        assertEquals(3_000L, core.hostQuietMs)
        assertTrue(g.keep(running = false, cancelled = false, phase = core.feed?.phase, hostQuietMs = core.hostQuietMs))
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        assertEquals(0L, core.hostQuietMs)
        assertTrue(g.keep(running = false, cancelled = false, phase = core.feed?.phase, hostQuietMs = core.hostQuietMs))
        wire.nowMs += 4_100; core.tick()
        assertFalse(g.keep(running = false, cancelled = false, phase = core.feed?.phase, hostQuietMs = core.hostQuietMs))
    }

    /**
     * Task 6 ruling (both twins): the "result shown" mark for a match is cleared by its CALLED and LIVE too, not only by
     * its COUNTDOWN, so a restarted match (a relaunched host calls it again, or resumes it live) shows its result again.
     */
    @Test fun aRestartedMatchShowsItsResultAgain() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        wire.nowMs += 4_100; core.tick()
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        // Called again (a relaunched host): its next result shows.
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyWatchPhase.Called, core.feed?.phase)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        assertEquals(TourneyWatchPhase.Finished(0), core.feed?.phase)
        // LIVE alone (the host resumes the match): the same winner shows again.
        val w2 = Wire()
        val lv = watching(w2)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        w2.nowMs += 4_100; lv.tick()
        assertEquals(TourneyWatchPhase.Waiting, lv.feed?.phase)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 60_000), live = false)
        assertEquals(TourneyWatchPhase.Live, lv.feed?.phase)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        assertEquals(TourneyWatchPhase.Finished(1), lv.feed?.phase)
        // A REPLAY shown, then the match called again: its next REPLAY shows.
        val w3 = Wire()
        val rp = watching(w3)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        w3.nowMs += 4_100; rp.tick()
        assertEquals(TourneyWatchPhase.Called, rp.feed?.phase)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        rp.receive(watched(TourneyPhase.TOURNEY_PHASE_REPLAY, winner = -1), live = false)
        assertEquals(TourneyWatchPhase.Replay, rp.feed?.phase)
    }

    // ---- Task 8 fix round 1 (Swift twin, the same names and vectors) ----

    /**
     * Bug 1, the phone's half: welcomed watching while the match was only called, then dropped by the host. With nothing
     * from the host for [TourneyMatchClientCore.WATCH_IDLE_HELLO_MS] while no duel is on, the phone says hello again
     * (watch: true), keeping its screen; the host's welcome and the match's phase put it back on the feed.
     */
    @Test fun aCalledWatchWithNoMessageSaysHelloAgain() {
        assertEquals(15_000L, TourneyMatchClientCore.WATCH_IDLE_HELLO_MS)
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        wire.nowMs += 14_900; core.tick()
        assertEquals(2, wire.hellos.size)
        wire.nowMs += 100; core.tick()
        assertEquals(4, wire.hellos.size)
        assertTrue(wire.helloBodies().all { it.watch })
        assertEquals(TourneyMatchStep.Watching, core.step)
        assertEquals(TourneyWatchPhase.Called, core.feed?.phase)
        // Not again until another quiet spell.
        wire.nowMs += 1_000; core.tick()
        assertEquals(4, wire.hellos.size)
        // The host's answer: the welcome and the match's countdown; the feed follows.
        core.receive(spectatorWelcome(), live = false)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertEquals(TourneyWatchPhase.Countdown, core.feed?.phase)
        assertEquals(TourneyMatchStep.Watching, core.step)
        // A welcome with no TourneyMatch yet (the feed null) is covered too.
        val w2 = Wire()
        val bare = watching(w2)
        assertNull(bare.feed)
        w2.nowMs += 15_000; bare.tick()
        assertEquals(4, w2.hellos.size)
        assertEquals(TourneyMatchStep.Watching, bare.step)
    }

    /**
     * Bug 3: the `played` document reached the winner before the stream's FINISHED (or FINISHED never came), the gate saw
     * no match up and stopped the client, and "You won!" never showed. The document's result now finishes the duel
     * ([TourneyMatchClientCore.documentResult]), so the gate keeps it for RESULT_MS, then the ladder.
     */
    @Test fun theDocumentsResultFinishesTheDuelWhenFinishedNeverCame() {
        val wire = Wire()
        val core = started(wire, slot = 1)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, meSecond = true), live = false)
        val running = TourneyMatchGate.Match("t1", "r1m0")
        // Before: no match up any more, no result on screen → the gate stops it (the hardware bug).
        assertEquals(TourneyMatchGate.Action.STOP, TourneyMatchGate.decide(true, null, running, core.showingResult, null))
        core.documentResult("r1m0", 1)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        assertTrue(core.showingResult)
        assertEquals(TourneyMatchGate.Action.KEEP, TourneyMatchGate.decide(true, null, running, core.showingResult, null))
        // My next match called meanwhile: still kept while the result shows.
        val next = TourneyMatchGate.Match("t1", "r2m0")
        assertEquals(TourneyMatchGate.Action.KEEP, TourneyMatchGate.decide(true, next, running, core.showingResult, null))
        // FINISHED arriving late changes nothing on screen.
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1, meSecond = true), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        assertFalse(core.showingResult)
        // The loser, after the host-silence fallback (its streams were down): lost, shown.
        val w2 = Wire()
        val lost = started(w2, slot = 0)
        lost.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        w2.nowMs += 10_000; lost.tick()
        assertEquals(TourneyMatchStep.Connecting, lost.step)
        lost.documentResult("r1m0", 1)
        assertEquals(TourneyMatchStep.Finished(won = false), lost.step)
        assertTrue(lost.showingResult)
    }

    /**
     * Final review: the document's result shows first and the matching FINISHED arrives 2 s later. The result keeps its
     * first clock (it leaves the screen at the original 4 s, not 4 s after FINISHED), and the late FINISHED is logged
     * once. Swift twin: `aLateFinishedKeepsTheDocumentsResultClock`, the same steps.
     */
    @Test fun aLateFinishedKeepsTheDocumentsResultClock() {
        val wire = Wire()
        val core = started(wire, slot = 1)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, meSecond = true), live = false)
        core.documentResult("r1m0", 1)
        assertTrue(wire.logs.any { "from the document (before FINISHED)" in it })
        wire.nowMs += 2_000; core.tick()
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1, meSecond = true), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        assertEquals(1, wire.logs.count { "FINISHED arrived after the document" in it })
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1, meSecond = true), live = false)
        assertEquals(1, wire.logs.count { "FINISHED arrived after the document" in it })
        wire.nowMs += 2_100; core.tick()
        assertTrue(core.resultDone)
        assertFalse(core.showingResult)
    }

    /**
     * [TourneyMatchClientCore.documentResult] changes nothing when the same result was already shown (phase 6: a different
     * one corrects it, [aCorrectedResultShowsTheChangedLine]), for another match, before any seat, or while watching.
     */
    @Test fun theDocumentsResultIsIgnoredWhenItDoesNotApply() {
        val wire = Wire()
        val core = started(wire, slot = 0)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        core.documentResult("r1m0", 0)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        core.documentResult("r1m0", 0)
        assertTrue(core.resultDone)
        assertFalse(core.showingResult)
        val other = started(Wire(), slot = 0)
        other.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        other.documentResult("r1m9", 0)
        assertEquals(TourneyMatchStep.Live, other.step)
        val unseated = makeCore(Wire())
        unseated.start("t1", "r1m0", me, "h", ByteString.EMPTY, botMode = false)
        unseated.documentResult("r1m0", 0)
        assertEquals(TourneyMatchStep.Connecting, unseated.step)
        val w = watching(Wire())
        w.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        w.documentResult("r1m0", 0)
        assertEquals(TourneyMatchStep.Watching, w.step)
        assertEquals(TourneyWatchPhase.Live, w.feed?.phase)
    }

    // ---- Final fix wave (Swift twin, the same names and vectors) ----

    /**
     * I2: NEXT MATCH pressed while a spectator still shows the last result: the next match's CALLED (and a re-welcome
     * naming it) waits until the winner has been on screen for `RESULT_MS`, then applies. A COUNTDOWN or LIVE of the new
     * match doesn't wait (play has started), and the held CALLED is dropped.
     */
    @Test fun aCalledNextMatchWaitsForTheResult() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(watchedState(), live = true)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        wire.nowMs += 1_500; core.tick()
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1", seats = listOf(them, me)), live = false)
        core.receive(spectatorWelcome("r1m1"), live = false)
        assertEquals("r1m0", core.feed?.matchId)
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        assertEquals(listOf(sideA, sideB), core.seats.map { it.player_id })
        wire.nowMs += 2_400; core.tick()
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        wire.nowMs += 200; core.tick()
        assertEquals("r1m1", core.feed?.matchId)
        assertEquals(TourneyWatchPhase.Called, core.feed?.phase)
        assertEquals(emptyMap(), core.feed?.heroes)
        assertEquals(emptyList(), core.feed?.hits)
        assertEquals(listOf(them, me), core.seats.map { it.player_id })
        assertEquals(TourneyMatchStep.Watching, core.step)
        // A COUNTDOWN of the new match preempts the result; the held CALLED never comes back.
        val w2 = Wire()
        val cd = watching(w2)
        cd.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        cd.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        w2.nowMs += 1_000; cd.tick()
        cd.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        assertEquals(TourneyWatchPhase.Finished(0), cd.feed?.phase)
        cd.receive(watched(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000, id = "r1m1"), live = false)
        assertEquals("r1m1", cd.feed?.matchId)
        assertEquals(TourneyWatchPhase.Countdown, cd.feed?.phase)
        cd.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1"), live = false)
        w2.nowMs += 3_100; cd.tick()
        assertEquals(TourneyWatchPhase.Live, cd.feed?.phase)
        // LIVE alone preempts too.
        val w3 = Wire()
        val lv = watching(w3)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        lv.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1"), live = false)
        assertEquals("r1m1", lv.feed?.matchId)
        assertEquals(TourneyWatchPhase.Live, lv.feed?.phase)
        w3.nowMs += 4_100; lv.tick()
        assertEquals(TourneyWatchPhase.Live, lv.feed?.phase)
        // Phase 6: a duplicate CALLED inside the hold, and one more after the hold ended but before the next tick
        // (applied at once). The held call is dropped once applied, so no stale CALLED comes back after the next
        // match's result.
        val w4 = Wire()
        val dup = watching(w4)
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1), live = false)
        w4.nowMs += 1_000; dup.tick()
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        w4.nowMs += 1_000; dup.tick()
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        assertEquals("r1m0", dup.feed?.matchId)
        assertEquals(TourneyWatchPhase.Finished(1), dup.feed?.phase)
        w4.nowMs += 2_050 // 4.05 s: the result's time is over, the next tick hasn't run
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        assertEquals("r1m1", dup.feed?.matchId)
        assertEquals(TourneyWatchPhase.Called, dup.feed?.phase)
        w4.nowMs += 50; dup.tick()
        assertEquals(TourneyWatchPhase.Called, dup.feed?.phase)
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000, id = "r1m1"), live = false)
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, id = "r1m1"), live = false)
        dup.receive(watched(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0, id = "r1m1"), live = false)
        assertEquals(TourneyWatchPhase.Finished(0), dup.feed?.phase)
        w4.nowMs += 4_100; dup.tick()
        assertEquals("r1m1", dup.feed?.matchId)
        assertEquals(TourneyWatchPhase.Waiting, dup.feed?.phase)
        w4.nowMs += 1_000; dup.tick()
        assertEquals(TourneyWatchPhase.Waiting, dup.feed?.phase)
    }

    /**
     * M2: CANCEL during a watched live match ends watching at once; only `done` keeps a countdown, a live feed or a
     * result on screen (the final's FINISHED can come after the `done` document).
     */
    @Test fun aCancelledTournamentEndsWatchingAtOnce() {
        val g = TourneyWatchGate
        assertFalse(g.keep(running = false, cancelled = true, phase = TourneyWatchPhase.Live, hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = true, phase = TourneyWatchPhase.Countdown, hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = true, phase = TourneyWatchPhase.Finished(0), hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = true, phase = TourneyWatchPhase.Replay, hostQuietMs = 0))
        assertFalse(g.keep(running = false, cancelled = true, phase = null, hostQuietMs = 0))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Live, hostQuietMs = 0))
        assertTrue(g.keep(running = false, cancelled = false, phase = TourneyWatchPhase.Finished(0), hostQuietMs = 0))
    }

    /**
     * M5: a phone under auto-play (a bot) sends no claim-code hash in its hello, fighting or watching; a person's phone
     * sends its hash (none while it isn't worked out yet, or if it isn't hex).
     */
    @Test fun autoPlaySendsNoClaimCodeHash() {
        assertEquals(ByteString.EMPTY, TourneyMatchClientCore.helloCodeHash(autoPlay = true, hex = "0a1b"))
        assertEquals(byteArrayOf(0x0a, 0x1b).toByteString(), TourneyMatchClientCore.helloCodeHash(autoPlay = false, hex = "0a1b"))
        assertEquals(ByteString.EMPTY, TourneyMatchClientCore.helloCodeHash(autoPlay = false, hex = ""))
        assertEquals(ByteString.EMPTY, TourneyMatchClientCore.helloCodeHash(autoPlay = false, hex = "0g"))
    }

    // ---- Phase 6 (Task 5): forfeit, corrected results, RESTART (Swift twin: the same names and vectors) ----

    private val live = TourneyPhase.TOURNEY_PHASE_LIVE
    private val finished = TourneyPhase.TOURNEY_PHASE_FINISHED
    private fun fin(won: Boolean, forfeit: Boolean) = TourneyMatchStep.Finished(won, forfeit)

    /**
     * Decision 7: a staff FORFEIT's FINISHED (`end: FORFEIT`) shows the forfeit line on both phones: the winner "You win:
     * {name} forfeited.", the forfeiter "This match went to {name} by forfeit." (the shell fills the name). Review Focus 1:
     * a phone that just arrived (ready, the match only called) shows it too.
     */
    @Test fun aForfeitFinishedShowsTheForfeitLine() {
        val wire = Wire()
        val winner = started(wire, slot = 0)
        assertEquals(TourneyMatchStep.Ready, winner.step)
        winner.receive(match(finished, winner = 0, forfeit = true), live = false)
        assertEquals(fin(won = true, forfeit = true), winner.step)
        assertTrue(winner.showingResult)
        assertEquals(TourneyResult(0, forfeit = true), winner.results.shown)
        val loser = started(Wire(), slot = 1)
        loser.receive(match(live, msLeft = 180_000, meSecond = true), live = false)
        loser.receive(match(finished, winner = 0, meSecond = true, forfeit = true), live = false)
        assertEquals(fin(won = false, forfeit = true), loser.step)
        // A played end is not a forfeit.
        val played = started(Wire(), slot = 0)
        played.receive(match(finished, winner = 0), live = false)
        assertEquals(fin(won = true, forfeit = false), played.step)
        // The forfeit shows for RESULT_MS, then the ladder.
        wire.nowMs += 4_100; winner.tick()
        assertTrue(winner.resultDone)
    }

    /** Decision 7: the document's result (`how: "forfeit"`) shows the forfeit line when FINISHED hasn't come; the FINISHED that follows changes nothing. */
    @Test fun aForfeitReadFromTheDocumentShowsTheForfeitLine() {
        val wire = Wire()
        val core = started(wire, slot = 0)
        core.receive(match(live, msLeft = 180_000), live = false)
        core.documentResult("r1m0", 1, forfeit = true)
        assertEquals(fin(won = false, forfeit = true), core.step)
        assertTrue(core.showingResult)
        core.receive(match(finished, winner = 1, forfeit = true), live = false)
        assertEquals(fin(won = false, forfeit = true), core.step)
        assertFalse(wire.logs.any { "corrected" in it })
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
    }

    /**
     * Decision 7: a spectator's feed carries the forfeit ("{name} wins by forfeit"); the next match's feed doesn't. A
     * forfeit that replaces a result already shown (staff over a natural end) is shown again.
     */
    @Test fun aSpectatorSeesWinsByForfeit() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(live, msLeft = 180_000), live = false)
        core.receive(watched(finished, winner = 1, forfeit = true), live = false)
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        assertEquals(true, core.feed?.forfeit)
        wire.nowMs += 4_100; core.tick()
        assertEquals(TourneyWatchPhase.Waiting, core.feed?.phase)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED, id = "r1m1"), live = false)
        assertEquals(false, core.feed?.forfeit)
        // A natural end, shown to its end, then the staff forfeit's FINISHED: shown again, as a forfeit.
        val w2 = Wire()
        val late = watching(w2)
        late.receive(watched(live, msLeft = 180_000), live = false)
        late.receive(watched(finished, winner = 0), live = false)
        assertEquals(false, late.feed?.forfeit)
        w2.nowMs += 4_100; late.tick()
        assertEquals(TourneyWatchPhase.Waiting, late.feed?.phase)
        late.receive(watched(finished, winner = 1, forfeit = true), live = false)
        assertEquals(TourneyWatchPhase.Finished(1), late.feed?.phase)
        assertEquals(true, late.feed?.forfeit)
        // The same result again (a re-welcome) is not shown twice.
        w2.nowMs += 4_100; late.tick()
        late.receive(watched(finished, winner = 1, forfeit = true), live = false)
        assertEquals(TourneyWatchPhase.Waiting, late.feed?.phase)
    }

    /**
     * Decision 7 / Review Focus 4: the booth changed my last result. While the client still has the match (the result on
     * screen or just done), the document's new winner shows again and is logged. After the client stopped, the gate sees
     * the change ([TourneyMatchGate.correction]) and the shell shows it from the document
     * ([TourneyMatchClientCore.showCorrected]). PLAY AGAIN: the match is forgotten once the document said it was done, so
     * it starts again when called. The ladder's line ("The booth changed your last result: …" / "The booth will replay
     * your last match.", shared [com.ditto.runeraid.tournament.PhoneLadder.correctionLine]) is kept once said, through
     * later document changes, until my next match is up or another tournament is shown.
     */
    @Test fun aCorrectedResultShowsTheChangedLine() {
        val g = TourneyMatchGate
        val wire = Wire()
        val core = started(wire, slot = 0)
        core.receive(match(live, msLeft = 180_000), live = false)
        core.receive(match(finished, winner = 0), live = false)
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        core.documentResult("r1m0", 1)
        assertEquals(fin(won = false, forfeit = false), core.step)
        assertFalse(core.resultDone)
        assertTrue(core.showingResult)
        assertTrue(wire.logs.any { "corrected" in it && "lost" in it })
        // The same document again: nothing more.
        val logged = wire.logs.size
        core.documentResult("r1m0", 1)
        assertEquals(logged, wire.logs.size)
        // After the client stopped: the gate sees the change, once.
        val m1 = TourneyMatchGate.Match("t1", "r1m0")
        val shown = TourneyMatchGate.Shown(m1, mySlot = 0, results = TourneyResultMemory(shown = TourneyResult(0, false)))
        assertEquals(TourneyResult(1, false), g.correction(shown, document = TourneyResult(1, false)))
        assertNull(g.correction(shown, document = TourneyResult(0, false)))
        assertNull(g.correction(shown, document = null))
        assertNull(g.correction(TourneyMatchGate.Shown(m1), document = TourneyResult(1, false)))
        val w2 = Wire()
        val again = makeCore(w2)
        again.showCorrected("t1", "r1m0", mySlot = 0, results = shown.results, result = TourneyResult(1, false))
        assertEquals(fin(won = false, forfeit = false), again.step)
        assertTrue(again.showingResult)
        assertTrue(w2.sent.isEmpty())
        assertTrue(w2.logs.any { "corrected" in it })
        w2.nowMs += 4_100; again.tick()
        assertTrue(again.resultDone)
        // PLAY AGAIN: the document said done, then the match is called again: forgotten, so it starts.
        var s: TourneyMatchGate.Shown? = TourneyMatchGate.Shown(m1)
        s = g.shownAfter(s, target = null, targetLive = false, shownDone = true)
        assertEquals(true, s?.sawDone)
        s = g.shownAfter(s, target = m1, targetLive = false)
        assertNull(s)
        assertEquals(TourneyMatchGate.Action.START, g.decide(true, target = m1, running = null, showingResult = false, shown = s?.match))
        // Called again before the result left the screen: the client remembers the done document (`sawDone`).
        assertNull(g.shownAfter(TourneyMatchGate.Shown(m1, sawDone = true), target = m1, targetLive = false))
        assertNull(g.shownAfter(TourneyMatchGate.Shown(m1, sawDone = true), target = m1, targetLive = true))
        // The ladder's line: said once, kept through later looks with no change, gone when my next match is up or another
        // tournament shows.
        val n = TourneyCorrectionNotice
        val changed = "The booth changed your last result: Mara beat Vex."
        val replay = "The booth will replay your last match."
        var notice = n.next(null, line = changed, tournamentId = "t1", up = false)
        assertEquals(TourneyCorrectionNotice("t1", changed), notice)
        notice = n.next(notice, line = null, tournamentId = "t1", up = false)
        assertEquals(changed, notice?.line)
        assertNull(n.next(notice, line = null, tournamentId = "t1", up = true))
        assertNull(n.next(notice, line = null, tournamentId = "t2", up = false))
        assertNull(n.next(notice, line = null, tournamentId = null, up = false))
        notice = n.next(notice, line = replay, tournamentId = "t1", up = false)
        assertEquals(replay, notice?.line)
        assertNull(n.next(null, line = null, tournamentId = "t1", up = false))
    }

    /**
     * Decision 5: RESTART MATCH during the duel sends CALLED (no re-welcome): back to ready with no tap, the duel's state
     * gone, no casts; START MATCH plays it again from the countdown, and its result shows as usual.
     */
    @Test fun aRestartDuringLiveGoesBackToReady() {
        val wire = Wire()
        val core = started(wire)
        core.receive(match(live, msLeft = 180_000), live = false)
        core.receive(stateOf(), live = true)
        assertTrue(core.me != null)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertTrue(core.me == null && core.opponent == null)
        assertEquals(0, core.secondsLeft)
        assertTrue(!core.showingResult && !core.resultDone)
        assertFalse(core.cast(101))
        assertTrue(wire.casts.isEmpty())
        wire.nowMs += TourneyMatchClientCore.HOST_SILENCE_MS; core.tick()
        assertEquals(TourneyMatchStep.Ready, core.step)
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertEquals(TourneyMatchStep.Countdown(3), core.step)
        core.receive(match(live, msLeft = 180_000), live = false)
        assertTrue(core.cast(101))
        core.receive(match(finished, winner = 1), live = false)
        assertEquals(fin(won = false, forfeit = false), core.step)
        assertTrue(core.showingResult)
    }

    /**
     * Task 2 handoff: a natural end's FINISHED at once, then the staff forfeit's after its write landed, after the first
     * result has left the screen: the last FINISHED is the truth, shown and logged. A stale document (the natural result,
     * read late) doesn't take it back; the document agreeing changes nothing.
     */
    @Test fun aSecondFinishedAfterTheResultCorrectsIt() {
        val wire = Wire()
        val core = started(wire, slot = 0)
        core.receive(match(live, msLeft = 180_000), live = false)
        core.receive(match(finished, winner = 0), live = false)
        assertEquals(fin(won = true, forfeit = false), core.step)
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        core.receive(match(finished, winner = 1, forfeit = true), live = false)
        assertEquals(fin(won = false, forfeit = true), core.step)
        assertFalse(core.resultDone)
        assertTrue(core.showingResult)
        assertTrue(wire.logs.any { "corrected" in it && "lost" in it })
        core.documentResult("r1m0", 0)
        assertEquals(fin(won = false, forfeit = true), core.step)
        assertEquals(TourneyResultMemory(shown = TourneyResult(1, true), superseded = listOf(TourneyResult(0, false))), core.results)
        // The same stale result after the client stopped: the gate doesn't take it back either.
        val shown = TourneyMatchGate.Shown(TourneyMatchGate.Match("t1", "r1m0"), mySlot = 0, results = core.results)
        assertNull(TourneyMatchGate.correction(shown, document = TourneyResult(0, false)))
        // The document agrees: it has caught up, so nothing is stale any more (fix round 1).
        core.documentResult("r1m0", 1, forfeit = true)
        assertEquals(fin(won = false, forfeit = true), core.step)
        assertEquals(TourneyResultMemory(shown = TourneyResult(1, true)), core.results)
        // The same FINISHED again once shown to its end: nothing more.
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        core.receive(match(finished, winner = 1, forfeit = true), live = false)
        assertTrue(core.resultDone)
        // A second FINISHED while the first is still on screen: replaced at once, its time starts again.
        val w2 = Wire()
        val quick = started(w2, slot = 0)
        quick.receive(match(finished, winner = 0), live = false)
        w2.nowMs += 2_000; quick.tick()
        quick.receive(match(finished, winner = 1, forfeit = true), live = false)
        assertEquals(fin(won = false, forfeit = true), quick.step)
        w2.nowMs += 3_000; quick.tick()
        assertFalse(quick.resultDone)
        w2.nowMs += 1_100; quick.tick()
        assertTrue(quick.resultDone)
    }

    /**
     * Fix round 1 (review Important 1): natural end A, the staff forfeit of A within the 4 s (B by forfeit), then the booth
     * undoes it: CHANGE RESULT → A WINS (`how: "played"`). Once the document has agreed with the forfeit, A is no longer
     * stale: the undo shows and is logged, in the running client and through the gate after it stopped.
     */
    @Test fun anUndoBackToTheFirstWinnerShows() {
        val wire = Wire()
        val core = started(wire, slot = 0)
        core.receive(match(live, msLeft = 180_000), live = false)
        core.receive(match(finished, winner = 0), live = false)
        wire.nowMs += 2_000; core.tick()
        core.receive(match(finished, winner = 1, forfeit = true), live = false)
        assertEquals(fin(won = false, forfeit = true), core.step)
        core.documentResult("r1m0", 1, forfeit = true)
        assertEquals(TourneyResultMemory(shown = TourneyResult(1, true)), core.results)
        wire.nowMs += 4_100; core.tick()
        assertTrue(core.resultDone)
        core.documentResult("r1m0", 0)
        assertEquals(fin(won = true, forfeit = false), core.step)
        assertTrue(core.showingResult)
        assertTrue(wire.logs.any { "corrected from the document" in it && "won" in it })
        // After the client stopped: the gate keeps the stale result out until the document agrees, then lets the undo in.
        val m1 = TourneyMatchGate.Match("t1", "r1m0")
        val stale = TourneyResultMemory(shown = TourneyResult(1, true), superseded = listOf(TourneyResult(0, false)))
        assertNull(TourneyMatchGate.correction(TourneyMatchGate.Shown(m1, mySlot = 0, results = stale), document = TourneyResult(0, false)))
        val caughtUp = stale.afterDocument(TourneyResult(1, true))
        assertEquals(TourneyResultMemory(shown = TourneyResult(1, true)), caughtUp)
        assertEquals(stale, stale.afterDocument(TourneyResult(0, false)))
        assertEquals(stale, stale.afterDocument(null))
        assertEquals(TourneyResult(0, false),
            TourneyMatchGate.correction(TourneyMatchGate.Shown(m1, mySlot = 0, results = caughtUp), document = TourneyResult(0, false)))
    }

    // ---- Phase 7: 2v2 (plan Decisions 1, 2, 7, 9, 10; Review Focus 1, 3, 4). Swift twin: the same vectors in
    // `TourneyMatchClientCore2v2Tests` (there with a fake that answers as the shared rule does; here the shared rule itself,
    // [SharedTourneyTargets] with the 2v2 numbers). Cards: 101 Cleave and 201 Firebolt (fire) attacks, 104 Shield Wall
    // (self), 404 Heal (allyOrSelf), 105 Guard Ally and 206 Mana Gift (ally), 406 Revive. ----

    private val mate: ByteString = byteArrayOf(0x0c, 0x0c).toByteString()
    private val oppA: ByteString = byteArrayOf(0x0d, 0x0d).toByteString()
    private val oppB: ByteString = byteArrayOf(0x0e, 0x0e).toByteString()
    private val targets = SharedTourneyTargets(Balance.default.forTwoVTwo())

    /** A 2v2 match: slots 0–3 hold [order], team = slot / 2. [winnerTeam] fills `winner_team` (2v2 leaves `winner_slot` at 0). */
    private fun match4(phase: TourneyPhase, msLeft: Int = 0, order: List<ByteString> = listOf(me, mate, oppA, oppB), winnerTeam: Int? = null,
                       id: String = "r1m0") = Envelope(
        tourney_match = TourneyMatch(
            match_id = id, phase = phase, stage_id = "lava_bridge", ms_left = msLeft,
            seats = order.mapIndexed { i, p -> TourneySeat(slot = i, player_id = p, hero_class = "cleric", ready = true, team = i / 2) },
            outcome = winnerTeam?.let {
                TourneyOutcome(winner_team = it, end = if (it < 0) TourneyEnd.TOURNEY_END_REPLAY else TourneyEnd.TOURNEY_END_KNOCKOUT)
            },
        ),
    )

    private fun welcome4(slot: Int) = Envelope(
        tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_FIGHTER, slot = slot, match_id = "r1m0", team = slot / 2),
    )

    /** Every hero's state (HP of 300 unless [hp]), [ko] knocked out, [glow] slots glowing fire; [aims] (slot, card, target, ‰). */
    private fun state4(hp: Map<Int, Int> = emptyMap(), ko: Set<Int> = emptySet(), glow: Set<Int> = emptySet(), guarded: Set<Int> = emptySet(),
                       aims: List<List<Int>> = emptyList()) = Envelope(
        tourney_state = TourneyState(
            match_id = "r1m0", ms_left = 100_000,
            heroes = (0 until 4).map { slot ->
                TourneyHeroState(slot = slot, hp = if (slot in ko) 0 else hp[slot] ?: 300, max_hp = 300, weakness = "fire",
                    glowing = slot in glow, knocked_out = slot in ko, guarded = slot in guarded)
            },
            aims = aims.map { (slot, card, target, progress) -> TourneyAimLine(slot = slot, card_id = card, target_slot = target, progress = progress) },
        ),
    )

    /** A fighter in a live 2v2 match at [slot] (seats in [order]), the four heroes standing. */
    private fun live4(wire: Wire, slot: Int = 0, order: List<ByteString> = listOf(me, mate, oppA, oppB)): TourneyMatchClientCore {
        val core = makeCore(wire)
        core.targets = targets
        core.start("t1", "r1m0", me, "hero-1", ByteString.EMPTY, botMode = false)
        core.receive(welcome4(slot), live = false)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_CALLED, order = order), live = false)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 100_000, order = order), live = false)
        core.receive(state4(), live = true)
        return core
    }

    private fun hit(caster: Int, target: Int, aimed: Int? = null, card: Int = 101, damage: Int = 12) = Envelope(
        tourney_hit = TourneyHit(caster_slot = caster, target_slot = target, card_id = card, damage = damage, aimed_slot = aimed),
    )

    private fun assist(caster: Int, target: Int, card: Int, healed: Int = 0, power: Int = 0, revived: Boolean = false,
                       shielded: Boolean = false, guarded: Boolean = false) = Envelope(
        tourney_assist = TourneyAssist(caster_slot = caster, target_slot = target, card_id = card, healed = healed, power = power,
            revived = revived, shielded = shielded, guarded = guarded),
    )

    private fun spectator(order: List<ByteString>): TourneyMatchClientCore {
        val core = makeCore(Wire())
        core.watch("t1", me, "h", ByteString.EMPTY)
        core.receive(Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_SPECTATOR, match_id = "r1m0")), live = false)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 100_000, order = order), live = false)
        return core
    }

    /** My team and partner come from the welcome and the seats; the opponents are the other team's slots. */
    @Test fun aFighterIn2v2KnowsItsPartnerAndOpponents() {
        val core = live4(Wire(), slot = 1, order = listOf(mate, me, oppA, oppB))
        assertTrue(core.mySlot == 1 && core.myTeam == 0 && core.partnerSlot == 0 && core.opponents == listOf(2, 3))
        // Before any seats arrive, the welcome alone (slot 2, team 1) places me.
        val early = makeCore(Wire())
        early.start("t1", "r1m0", me, "h", ByteString.EMPTY, botMode = false)
        early.receive(welcome4(2), live = false)
        assertTrue(early.myTeam == 1 && early.partnerSlot == 3 && early.opponents == listOf(0, 1))
        // Every hero's aim is kept; the incoming warning is an opponent's aim at me only.
        core.receive(state4(aims = listOf(listOf(2, 101, 0, 400), listOf(3, 201, 1, 700), listOf(0, 105, 1, 900))), live = true)
        assertEquals(mapOf(2 to TourneyHeroAim(101, 0, 400), 3 to TourneyHeroAim(201, 1, 700), 0 to TourneyHeroAim(105, 1, 900)), core.aims)
        assertEquals(201, core.incomingCard)
        core.receive(state4(aims = listOf(listOf(2, 101, 0, 400))), live = true)
        assertEquals(1, core.aims.size)
        assertEquals(0, core.incomingCard)
    }

    /** A tap: the bot rule's choice (the lowest HP share) until I pick an opponent; then that one. */
    @Test fun tapAttackGoesToTheLastTargetedOpponent() {
        val wire = Wire()
        val core = live4(wire)
        core.receive(state4(hp = mapOf(2 to 150, 3 to 270)), live = true)
        assertEquals(2, core.defaultTarget(101))
        assertTrue(core.cast(101, target = 3))
        assertEquals(3, core.defaultTarget(101))
        assertTrue(core.cast(201))
        assertEquals(listOf(3, 3), wire.casts.map { it.target_slot })
        // The glow of the card's element wins over the HP share when nothing was picked yet.
        val fresh = live4(Wire())
        fresh.receive(state4(hp = mapOf(2 to 150), glow = setOf(3)), live = true)
        assertEquals(3, fresh.defaultTarget(201))
        assertEquals(2, fresh.defaultTarget(101))
    }

    /** Review Focus 4: one opponent down, a tap goes to the standing one; both down, no cast. */
    @Test fun tapAttackSkipsAKnockedOutOpponent() {
        val wire = Wire()
        val core = live4(wire)
        assertTrue(core.cast(101, target = 3))
        core.receive(state4(ko = setOf(3)), live = true)
        assertEquals(2, core.defaultTarget(101))
        assertTrue(core.cast(101))
        assertEquals(listOf(3, 2), wire.casts.map { it.target_slot })
        core.receive(state4(ko = setOf(2, 3)), live = true)
        assertNull(core.defaultTarget(101))
        assertFalse(core.cast(101))
        assertEquals(2, wire.casts.size)
        assertEquals(TourneyClientFeedback.Kind.Refused(CastStatus.NO_TARGET), core.lastResult?.kind)
    }

    /** An `ally` card goes to the partner; a self card and a tapped allyOrSelf card to me (Decision 2: a tapped Heal is mine). */
    @Test fun tapPartnerCardGoesToThePartner() {
        val wire = Wire()
        val core = live4(wire, slot = 2, order = listOf(oppA, oppB, me, mate))
        assertEquals(3, core.defaultTarget(105))
        assertEquals(3, core.defaultTarget(206))
        assertEquals(2, core.defaultTarget(104))
        assertEquals(2, core.defaultTarget(404))
        assertTrue(core.cast(105))
        assertTrue(core.cast(404))
        assertTrue(core.cast(404, target = 3))                 // dragged onto the partner
        assertEquals(listOf(3, 2, 3), wire.casts.map { it.target_slot })
        assertTrue(core.canTarget(404, 3) && core.canTarget(404, 2) && !core.canTarget(404, 0))
        assertFalse(core.canTarget(104, 3))
        assertFalse(core.canTarget(101, 3))                    // never an attack at my own partner
        // A knocked-out partner takes no partner card.
        core.receive(state4(ko = setOf(3)), live = true)
        assertNull(core.defaultTarget(105))
        assertFalse(core.canTarget(105, 3))
        assertFalse(core.cast(105))
        assertEquals(3, wire.casts.size)
    }

    /** Revive only onto a knocked-out partner (Decision 2); a tap on a standing partner sends nothing and says "not now". */
    @Test fun reviveOnlyTargetsAKnockedOutPartner() {
        val wire = Wire()
        val core = live4(wire)
        assertNull(core.defaultTarget(406))
        assertFalse(core.canTarget(406, 1))
        assertFalse(core.cast(406))
        assertTrue(wire.casts.isEmpty())
        assertTrue(core.lastResult?.kind == TourneyClientFeedback.Kind.Refused(CastStatus.NO_TARGET) && core.lastResult?.card == 406)
        core.receive(state4(ko = setOf(1)), live = true)
        assertEquals(1, core.defaultTarget(406))
        assertTrue(core.canTarget(406, 1) && !core.canTarget(406, 2) && !core.canTarget(406, 0))
        assertTrue(core.cast(406))
        assertEquals(listOf(1), wire.casts.map { it.target_slot })
        assertTrue(core.canTarget(101, 2) && !core.canTarget(101, 1) && !core.canTarget(101, 0))
    }

    /** A 2v2 win is by team (`winner_team`; `winner_slot` stays 0): slot 2 is team 1. */
    @Test fun myTeamWins() {
        val order = listOf(oppA, oppB, me, mate)
        val core = live4(Wire(), slot = 2, order = order)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_FINISHED, order = order, winnerTeam = 1), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
        assertEquals(TourneyResult(1), core.results.shown)
        // From the document (`Match.winnerTeam`) when FINISHED never came.
        val doc = live4(Wire(), slot = 3, order = listOf(oppA, oppB, mate, me))
        doc.documentResult("r1m0", 1)
        assertEquals(TourneyMatchStep.Finished(won = true), doc.step)
    }

    /** Slot 1 is team 0: team 1 winning is a loss (neither `winner_slot` 0 nor my slot 1 decides it). */
    @Test fun myTeamLoses() {
        val order = listOf(mate, me, oppA, oppB)
        val core = live4(Wire(), slot = 1, order = order)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_FINISHED, order = order, winnerTeam = 1), live = false)
        assertEquals(TourneyMatchStep.Finished(won = false), core.step)
        val doc = live4(Wire(), slot = 1, order = order)
        doc.documentResult("r1m0", 1)
        assertEquals(TourneyMatchStep.Finished(won = false), doc.step)
        // A corrected result after the client stopped compares my team too.
        val fixed = makeCore(Wire())
        fixed.showCorrected("t1", "r1m0", mySlot = 1, results = TourneyResultMemory(), result = TourneyResult(0), myTeam = 0)
        assertEquals(TourneyMatchStep.Finished(won = true), fixed.step)
    }

    /** A spectator gets all four heroes (one guarded), every aim, a guarded hit with its aimed hero, and the team result. */
    @Test fun aSpectatorSeesFourHeroes() {
        val order = listOf(oppA, oppB, mate, them)
        val core = spectator(order)
        core.receive(state4(guarded = setOf(1), aims = listOf(listOf(0, 101, 2, 500), listOf(3, 201, 1, 300))), live = true)
        assertEquals(4, core.feed?.heroes?.size)
        assertTrue(core.feed?.heroes?.get(1)?.guarded == true && core.feed?.heroes?.get(0)?.guarded == false)
        assertEquals(2, core.aims.size)
        core.receive(hit(caster = 3, target = 0, aimed = 1), live = false)
        assertTrue(core.feed?.hits?.first()?.hit?.aimed == 1 && core.feed?.hits?.first()?.hit?.target == 0)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_FINISHED, order = order, winnerTeam = 1), live = false)
        assertEquals(TourneyWatchPhase.Finished(1), core.feed?.phase)
        assertTrue(core.myTeam == null && core.partnerSlot == null && core.opponents.isEmpty())
    }

    /**
     * `TourneyAssist` gives partner lines: every assist in the match in `assistLines` (newest first), mine or onto me as the
     * Message card's feedback; a guarded hit aimed at me is feedback too.
     */
    @Test fun assistShowsALine() {
        val core = live4(Wire())
        core.receive(assist(caster = 1, target = 0, card = 105, guarded = true), live = false)
        val guard = WatchAssist(caster = 1, target = 0, card = 105, healed = 0, power = 0, revived = false, shielded = false, guarded = true)
        assertEquals(guard, core.assistLines.first().assist)
        assertEquals(TourneyClientFeedback.Kind.Assist(guard), core.lastResult?.kind)
        core.receive(assist(caster = 0, target = 1, card = 206, power = 3), live = false)
        assertEquals(listOf(206, 105), core.assistLines.map { it.hit.card })
        assertEquals(206, core.lastResult?.card)
        val before = core.lastResult
        core.receive(assist(caster = 2, target = 3, card = 404, healed = 40), live = false)
        assertEquals(listOf(404, 206, 105), core.assistLines.map { it.hit.card })
        assertEquals(before, core.lastResult)                   // the other team's: a line, not my feedback
        // My partner (slot 1) took a hit aimed at me: my feedback names the guard and me as the aimed hero.
        core.receive(hit(caster = 2, target = 1, aimed = 0), live = false)
        val g = core.lastResult
        assertTrue(g?.kind == TourneyClientFeedback.Kind.Guarded && g.target == 1 && g.aimed == 0 && g.caster == 2)
        // I guarded my partner: the hit I took says whom it was aimed at.
        core.receive(hit(caster = 3, target = 0, aimed = 1), live = false)
        assertTrue(core.lastHitTaken?.aimed == 1 && core.lastHitTaken?.kind == TourneyClientFeedback.Kind.HitTaken)
        // A spectator's feed keeps assists among the hits.
        val spectator = spectator(listOf(oppA, oppB, mate, them))
        spectator.receive(assist(caster = 2, target = 3, card = 406, healed = 75, revived = true), live = false)
        assertEquals(true, spectator.feed?.hits?.first()?.assist?.revived)
    }

    /**
     * Task 6 (Review Focus 1): a drop on a hero `canTarget` refuses (my partner for an attack, an opponent for a partner card,
     * a standing partner for Revive, a knocked-out opponent) sends nothing and says "not now", as a tap with no target.
     */
    @Test fun aDropOnAWrongHeroIsRefused() {
        val wire = Wire()
        val core = live4(wire)
        val notNow = TourneyClientFeedback.Kind.Refused(CastStatus.NO_TARGET)
        assertFalse(core.cast(101, target = 1))
        assertTrue(core.lastResult?.kind == notNow && core.lastResult?.card == 101)
        assertFalse(core.cast(101, target = 0))
        assertFalse(core.cast(105, target = 2))
        assertFalse(core.cast(406, target = 1))
        assertTrue(core.lastResult?.kind == notNow && core.lastResult?.card == 406)
        core.receive(state4(ko = setOf(2)), live = true)
        assertFalse(core.cast(101, target = 2))
        assertTrue(wire.casts.isEmpty())
        assertTrue(core.cast(101, target = 3))
        assertEquals(listOf(3), wire.casts.map { it.target_slot })
    }

    @Test fun teamAutoPlayFiltersOnlyTheBotHand() {
        val wire = Wire()
        val core = live4(wire)
        val state = requireNotNull(state4().tourney_state).copy(hand = listOf(1012, 101), blocked_cards = listOf(1012))
        core.receive(Envelope(tourney_state = state), live = true)
        core.autoPickTeam = { heroes, slot -> heroes[slot]?.hand?.firstOrNull() }
        core.tick()
        assertEquals(listOf(101), wire.casts.map { it.card_id })
        assertEquals(listOf(1012, 101), core.me?.hand)
    }

    /**
     * Task 6 (Task 5 review, Minor 2): `--ez autoPlay true` in 2v2 casts the bot's pick ([TourneyMatchClientCore.autoPickTeam],
     * given every hero and my slot) at `targets.botTarget` (here 3, the lower HP share), even when a tap would go elsewhere
     * (the last opponent I cast at, 2): it aims there, casts there and ends the aim there, not at `opponentSlot`; then waits
     * `AUTO_CAST_MS`.
     */
    @Test fun autoPlayIn2v2CastsAtTheBotTarget() {
        val wire = Wire()
        val core = live4(wire)
        val asked = mutableListOf<Pair<Int, Int>>()
        core.autoPickTeam = { heroes, slot -> asked += heroes.size to slot; 101 }
        assertTrue(core.cast(101, target = 2))                 // a drag: the tap's target is now 2
        core.receive(state4(hp = mapOf(2 to 270, 3 to 150)), live = true)
        assertEquals(2, core.defaultTarget(101))
        wire.sent.clear()
        core.tick()
        assertEquals(listOf(4 to 0), asked)
        val aims = wire.sent.mapNotNull { it.first.tourney_aim }
        assertEquals(listOf(3, 3), aims.map { it.target_slot })
        assertEquals(listOf(101, 0), aims.map { it.card_id })
        assertEquals(1000, aims.first().progress)
        assertEquals(listOf(3), wire.casts.map { it.target_slot })
        // At most one cast per `AUTO_CAST_MS`.
        wire.nowMs += TourneyMatchClientCore.AUTO_CAST_MS - 1
        core.tick()
        assertEquals(1, wire.casts.size)
        wire.nowMs += 1
        core.tick()
        assertEquals(listOf(3, 3), wire.casts.map { it.target_slot })
        // Knocked out: no pick is asked for.
        core.receive(state4(ko = setOf(0)), live = true)
        wire.nowMs += TourneyMatchClientCore.AUTO_CAST_MS
        core.tick()
        assertTrue(asked.size == 2 && wire.casts.size == 2)
    }

    /**
     * The seat's `team` decides, not slot / 2: here slots 0–1 are team 1 and slots 2–3 team 0. As slot 0 I am team 1, my
     * partner is 1, the opponents 2 and 3; auto-play casts at an opponent; team 1 winning is my win.
     */
    @Test fun aSeatsTeamIsReadFromTheSeat() {
        val wire = Wire()
        val core = makeCore(wire)
        core.targets = targets
        core.start("t1", "r1m0", me, "hero-1", ByteString.EMPTY, botMode = false)
        core.receive(Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_FIGHTER, slot = 0, match_id = "r1m0", team = 1)),
            live = false)
        fun swapped(phase: TourneyPhase, msLeft: Int = 0, winnerTeam: Int? = null): Envelope {
            val e = match4(phase, msLeft = msLeft, winnerTeam = winnerTeam)
            val m = e.tourney_match!!
            return e.copy(tourney_match = m.copy(seats = m.seats.map { it.copy(team = if (it.slot < 2) 1 else 0) }))
        }
        core.receive(swapped(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        core.receive(swapped(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 100_000), live = false)
        core.receive(state4(hp = mapOf(2 to 150, 3 to 270)), live = true)
        assertTrue(core.myTeam == 1 && core.partnerSlot == 1 && core.opponents == listOf(2, 3))
        assertTrue(core.teamOf(2) == 0 && core.teamOf(1) == 1)
        core.autoPickTeam = { _, _ -> 101 }
        core.tick()
        assertEquals(listOf(2), wire.casts.map { it.target_slot })
        assertTrue(!core.canTarget(101, 1) && core.canTarget(105, 1))
        core.receive(swapped(TourneyPhase.TOURNEY_PHASE_FINISHED, winnerTeam = 1), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
    }

    /**
     * Task 6 (Task 5 review): the watched feed moving to another match drops the last match's aims, so no stale aim line is
     * drawn on the new match's heroes.
     */
    @Test fun watchingAnotherMatchClearsTheAims() {
        val order = listOf(oppA, oppB, mate, them)
        val core = spectator(order)
        core.receive(state4(aims = listOf(listOf(0, 101, 2, 500))), live = true)
        assertEquals(1, core.aims.size)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000, order = order, id = "r1m1"), live = false)
        assertEquals("r1m1", core.feed?.matchId)
        assertTrue(core.aims.isEmpty())
        // A NONE welcome (no longer watching) drops them too.
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 100_000, order = order, id = "r1m1"), live = false)
        val s = state4(aims = listOf(listOf(1, 101, 3, 500)))
        core.receive(s.copy(tourney_state = s.tourney_state!!.copy(match_id = "r1m1")), live = true)
        assertEquals(1, core.aims.size)
        core.receive(Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_NONE)), live = false)
        assertTrue(core.aims.isEmpty())
    }

    /** Ruling 5: 1v1 is as before. Every card (attack or not) goes at the other slot, `winner_slot` decides, no partner. */
    @Test fun oneVOneStillCastsAtTheOpponent() {
        val wire = Wire()
        val core = started(wire, slot = 1)
        core.targets = targets
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000, meSecond = true), live = false)
        assertTrue(core.myTeam == 1 && core.partnerSlot == null && core.opponents == listOf(0))
        assertTrue(core.defaultTarget(101) == 0 && core.defaultTarget(104) == 0 && core.defaultTarget(406) == 0)
        assertTrue(core.cast(104))
        assertTrue(core.cast(101))
        core.aim(101, 0.5f)
        assertEquals(0, wire.sent.last().first.tourney_aim?.target_slot)
        assertEquals(listOf(0, 0), wire.casts.map { it.target_slot })
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 1, meSecond = true), live = false)
        assertEquals(TourneyMatchStep.Finished(won = true), core.step)
    }

    /**
     * Task 6b round 2: my gauge between States refills from the last State's power and when it arrived, only while I fight a
     * live duel; the next State replaces it; watching, the countdown and the result show the State's number (null).
     */
    @Test fun myPowerRefillsBetweenStatesOnlyWhileLive() {
        val wire = Wire()
        val core = started(wire)
        fun state(power: Int) = Envelope(tourney_state = TourneyState(match_id = "r1m0", ms_left = 120_000, power_milli = power,
            heroes = listOf(TourneyHeroState(slot = 0, hp = 80, max_hp = 100), TourneyHeroState(slot = 1, hp = 30, max_hp = 120))))
        core.receive(match(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000), live = false)
        assertNull(core.myPowerMilliAt(wire.nowMs, 1, 10))
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 120_000), live = false)
        assertNull(core.myPowerMilliAt(wire.nowMs, 1, 10)) // live, no State yet
        core.receive(state(3_000), live = true)
        assertEquals(10_000L, core.stateAtMs)
        assertEquals(3_000, core.myPowerMilliAt(10_000, 1, 10))
        assertEquals(3_080, core.myPowerMilliAt(10_080, 1, 10))
        wire.nowMs = 10_100
        core.receive(state(1_000), live = true) // a cast spent power: the host's number wins
        assertEquals(10_100L, core.stateAtMs)
        assertEquals(1_050, core.myPowerMilliAt(10_150, 1, 10))
        assertEquals(10_000, core.myPowerMilliAt(30_000, 1, 10))
        core.receive(match(TourneyPhase.TOURNEY_PHASE_FINISHED, winner = 0), live = false)
        assertNull(core.myPowerMilliAt(10_200, 1, 10))
    }

    @Test fun aSpectatorHasNoRefillingGauge() {
        val wire = Wire()
        val core = watching(wire)
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 120_000), live = false)
        core.receive(watchedState(), live = true)
        assertNull(core.myPowerMilliAt(wire.nowMs + 50, 1, 10))
    }

    // ---- Link mode (booth ping, Task 2) ----
    // A registered phone on its Tournament screen keeps a quiet link to the iPad ([TourneyLinkGate], the core's link mode),
    // so the booth can draw its ping. Swift twin: the same tests and vectors in `TourneyMatchClientCoreTests`.

    private fun linkedWelcome() = Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_LINKED))

    @Test fun theGateStartsALinkForAnEntrantOnTheScreen() {
        val g = TourneyLinkGate
        assertEquals(TourneyLinkGate.Action.START, g.decide(screenActive = true, entrant = true, tournamentId = "t1", matchOrWatchRunning = false, linked = false))
        // Already linked: nothing to do.
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = true, entrant = true, tournamentId = "t1", matchOrWatchRunning = false, linked = true))
    }

    @Test fun leavingTheScreenStopsTheLinkAndReturningStartsIt() {
        val g = TourneyLinkGate
        assertEquals(TourneyLinkGate.Action.STOP, g.decide(screenActive = false, entrant = true, tournamentId = "t1", matchOrWatchRunning = false, linked = true))
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = false, entrant = true, tournamentId = "t1", matchOrWatchRunning = false, linked = false))
        assertEquals(TourneyLinkGate.Action.START, g.decide(screenActive = true, entrant = true, tournamentId = "t1", matchOrWatchRunning = false, linked = false))
        // With the core: stop drops link mode; a new link says hello again.
        val wire = Wire()
        wire.nowMs = 0
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = 0)
        core.receive(linkedWelcome(), live = false)
        assertTrue(core.isLinking)
        core.stop()
        assertFalse(core.isLinking)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        wire.nowMs = 5_000
        core.link("t1", me, "hero-1", nowMs = 5_000)
        assertEquals(4, wire.hellos.size)
        assertTrue(core.isLinking)
    }

    @Test fun aMatchOrWatchTakesTheHubOver() {
        val g = TourneyLinkGate
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = true, entrant = true, tournamentId = "t1", matchOrWatchRunning = true, linked = true))
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = true, entrant = true, tournamentId = "t1", matchOrWatchRunning = true, linked = false))
        // With the core: my match called while linked → fighter on the same hub (hello watch: false), link mode ends.
        val wire = Wire()
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = wire.nowMs)
        core.receive(linkedWelcome(), live = false)
        core.start("t1", "r1m0", me, "hero-1", ByteString.EMPTY, botMode = false)
        assertFalse(core.isLinking)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertEquals(4, wire.hellos.size)
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER), live = false)
        assertEquals(TourneyMatchStep.Ready, core.step)
        assertEquals(1, wire.readies.size)
    }

    @Test fun noTournamentOrNotAnEntrantNeverLinks() {
        val g = TourneyLinkGate
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = true, entrant = true, tournamentId = null, matchOrWatchRunning = false, linked = false))
        assertEquals(TourneyLinkGate.Action.NONE, g.decide(screenActive = true, entrant = false, tournamentId = "t1", matchOrWatchRunning = false, linked = false))
    }

    @Test fun aLinkEndsWhenTheTournamentEnds() {
        val g = TourneyLinkGate
        assertEquals(TourneyLinkGate.Action.STOP, g.decide(screenActive = true, entrant = true, tournamentId = null, matchOrWatchRunning = false, linked = true))
        assertEquals(TourneyLinkGate.Action.STOP, g.decide(screenActive = true, entrant = false, tournamentId = "t1", matchOrWatchRunning = false, linked = true))
    }

    @Test fun aLinkedWelcomeIsQuiet() {
        val wire = Wire()
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = wire.nowMs)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertEquals(2, wire.hellos.size)
        assertEquals(setOf(false, true), wire.hellos.map { it.second }.toSet())
        assertTrue(wire.helloBodies().all { !it.watch && it.tournament_id == "t1" && it.player_id == me && it.hero_id == "hero-1" })
        val h = core.helloEnvelope.tourney_hello!!
        assertTrue(!h.watch && h.tournament_id == "t1")
        core.receive(linkedWelcome(), live = false)
        assertEquals(TourneyMatchStep.Linked, core.step)
        assertTrue(core.feed == null && core.mySlot == null)
        // Quiet: no Ready, no hello again, not on a repeat link, nor over a minute of ticks; a stray match message changes nothing.
        val sent = wire.sent.size
        core.link("t1", me, "hero-1", nowMs = wire.nowMs)
        repeat(60) { wire.nowMs += 1_000; core.tick() }
        core.receive(match(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        assertEquals(sent, wire.sent.size)
        assertEquals(TourneyMatchStep.Linked, core.step)
        assertFalse(core.linkDue(wire.nowMs))
    }

    @Test fun aRefusedLinkRetriesAfter30s() {
        val wire = Wire()
        wire.nowMs = 0
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = 0)
        core.receive(noneWelcome(full = true), live = false)
        assertEquals(TourneyMatchStep.LinkRefused, core.step)
        assertEquals(30_000L, TourneyMatchClientCore.LINK_RETRY_MS)
        assertEquals(30_000L, core.linkRetryAtMs)
        assertFalse(core.linkDue(29_999))
        assertTrue(core.linkDue(30_000))
        // The core says nothing by itself (the shell closed the hub); the shell links again when due.
        wire.nowMs = 30_000; core.tick()
        assertEquals(2, wire.hellos.size)
        core.link("t1", me, "hero-1", nowMs = 30_000)
        assertEquals(4, wire.hellos.size)
        assertEquals(TourneyMatchStep.Connecting, core.step)
        assertFalse(core.linkDue(30_000))
        // A plain NONE (not an entrant) is refused the same way.
        core.receive(noneWelcome(full = false), live = false)
        assertEquals(TourneyMatchStep.LinkRefused, core.step)
        assertEquals(60_000L, core.linkRetryAtMs)
    }

    @Test fun anUnsolicitedRefusalWhileLinkedRetriesAfter30s() {
        val wire = Wire()
        wire.nowMs = 0
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = 0)
        core.receive(linkedWelcome(), live = false)
        assertEquals(TourneyMatchStep.Linked, core.step)
        // The host went Bluetooth-only and pushes NONE + full with no hello asked.
        wire.nowMs = 5_000
        core.receive(noneWelcome(full = true), live = false)
        assertEquals(TourneyMatchStep.LinkRefused, core.step)
        assertFalse(core.linkDue(34_999))
        assertTrue(core.linkDue(35_000))
        assertEquals(2, wire.hellos.size)
    }

    /**
     * Final review M2: in link mode a FIGHTER or SPECTATOR welcome (the host still seats me: my last match's `played`
     * write hasn't landed) is a refusal with the 2 s hello retry, not ignored. Swift twin: the same vectors.
     */
    @Test fun aFighterOrSpectatorWelcomeWhileLinkingRetriesAfter2s() {
        val wire = Wire()
        wire.nowMs = 0
        val core = makeCore(wire)
        core.link("t1", me, "hero-1", nowMs = 0)
        wire.nowMs = 1_000
        core.receive(welcome(TourneyRole.TOURNEY_ROLE_FIGHTER), live = false)
        assertEquals(TourneyMatchStep.LinkRefused, core.step)
        assertFalse(core.linkDue(2_999))
        assertTrue(core.linkDue(3_000))
        // The shell links again; this time the host answers SPECTATOR: the same short retry.
        wire.nowMs = 3_000
        core.link("t1", me, "hero-1", nowMs = 3_000)
        assertEquals(4, wire.hellos.size)
        wire.nowMs = 3_500
        core.receive(spectatorWelcome(), live = false)
        assertEquals(TourneyMatchStep.LinkRefused, core.step)
        assertFalse(core.linkDue(5_499))
        assertTrue(core.linkDue(5_500))
        // Then LINKED: linked, no retry pending.
        core.link("t1", me, "hero-1", nowMs = 5_500)
        core.receive(linkedWelcome(), live = false)
        assertEquals(TourneyMatchStep.Linked, core.step)
        assertFalse(core.linkDue(60_000))
        assertTrue(core.isLinking)
    }

    /**
     * Task 4: which tournament the shell links to. One of mine still in registration or running (the frozen bracket),
     * the selected one first; never a done or cancelled one, and never one I'm not in. Swift twin: the same vectors.
     */
    @Test fun theLinkTargetIsMyOpenOrRunningTournament() {
        val G = TourneyLinkGate
        assertNull(G.target(emptyList(), selected = null))
        assertNull(G.target(listOf(Triple("t1", false, TourneyStatus.REGISTRATION), Triple("t2", false, TourneyStatus.RUNNING)), selected = "t1"))
        assertNull(G.target(listOf(Triple("t1", true, TourneyStatus.DONE), Triple("t2", true, TourneyStatus.CANCELLED)), selected = "t1"))
        assertEquals("t2", G.target(listOf(Triple("t1", false, TourneyStatus.REGISTRATION), Triple("t2", true, TourneyStatus.REGISTRATION)), selected = "t1"))
        assertEquals("t1", G.target(listOf(Triple("t1", true, TourneyStatus.RUNNING), Triple("t2", true, TourneyStatus.REGISTRATION)), selected = null))
        assertEquals("t2", G.target(listOf(Triple("t1", true, TourneyStatus.RUNNING), Triple("t2", true, TourneyStatus.REGISTRATION)), selected = "t2"))
    }

    // Task 5 (spritekit duel and hit effects): `fxHits` lists every hit, poison tick and assist. Swift twin: same names, same inputs.

    @Test fun everyHitAndAssistIsNumberedInOrder() {
        val core = started(Wire())
        core.receive(match(TourneyPhase.TOURNEY_PHASE_LIVE, msLeft = 180_000), live = false)
        core.receive(hitOf(1, 0, 7, damage = 12), live = false)
        core.receive(hitOf(0, 1, 8, damage = 5), live = false)
        core.receive(assist(0, 0, 105, healed = 20), live = false)
        assertEquals(3, core.fxHits.size)
        val seqs = core.fxHits.map { it.seq }
        assertEquals(seqs.sorted(), seqs)
        assertEquals(3, seqs.toSet().size)
        assertEquals(listOf(7, 8, 105), core.fxHits.map { it.hit.card })
        assertTrue(core.fxHits[2].assist != null && core.fxHits[0].assist == null)
        assertNull(core.fxHits[0].hit.aimed)
        assertEquals(core.lastHitTaken?.seq?.toInt(), core.fxHits[0].seq)
    }

    @Test fun partnersHitOnOpponentIsKept() {
        val core = live4(Wire())
        core.receive(hit(1, 2, damage = 9), live = false)
        assertEquals(1, core.fxHits.size)
        assertTrue(core.fxHits[0].hit.caster == 1 && core.fxHits[0].hit.target == 2 && core.fxHits[0].hit.damage == 9)
        assertNull(core.lastResult)
        assertNull(core.lastHitTaken)
    }

    @Test fun poisonTickOnOpponentIsKept() {
        val core = live4(Wire())
        core.receive(hitOf(3, 2, 101, damage = 4, poison = true), live = false)
        assertEquals(1, core.fxHits.size)
        val h = core.fxHits[0].hit
        assertTrue(h.poison && !h.selfCast && h.target == 2 && h.caster == 3)
        assertNull(core.lastHitTaken)
    }

    @Test fun fxHitsKeepTheNewest32() {
        val core = live4(Wire())
        for (i in 1..40) core.receive(hit(1, 2, card = 100 + i), live = false)
        assertEquals(32, core.fxHits.size)
        assertEquals(109, core.fxHits.first().hit.card)
        assertEquals(140, core.fxHits.last().hit.card)
    }

    @Test fun fxHitsClearOnNewCountdown() {
        val core = live4(Wire())
        core.receive(hit(1, 2), live = false)
        assertEquals(1, core.fxHits.size)
        core.receive(match4(TourneyPhase.TOURNEY_PHASE_COUNTDOWN, msLeft = 3_000, order = listOf(me, mate, oppA, oppB)), live = false)
        assertTrue(core.fxHits.isEmpty())
    }

    @Test fun watchingFillsFxHits() {
        val core = watching(Wire())
        core.receive(watched(TourneyPhase.TOURNEY_PHASE_CALLED), live = false)
        core.receive(hitOf(1, 0, 7, damage = 12), live = false)
        core.receive(assist(0, 1, 206, power = 3), live = false)
        assertEquals(listOf(7, 206), core.fxHits.map { it.hit.card })
        assertEquals(listOf(1, 2), core.fxHits.map { it.seq })
        assertTrue(core.fxHits[1].assist != null)
    }
}
