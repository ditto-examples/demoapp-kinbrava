package com.ditto.runeraid.cocos

import com.ditto.runeraid.net.ArenaOpponent
import com.ditto.runeraid.net.ArenaStage
import com.ditto.runeraid.net.CastFeedback
import com.ditto.runeraid.net.DuelAim
import com.ditto.runeraid.net.DuelFxInput
import com.ditto.runeraid.net.DuelHero
import com.ditto.runeraid.net.DuelPartyLook
import com.ditto.runeraid.net.DuelSource
import com.ditto.runeraid.net.DuelTeams
import com.ditto.runeraid.net.DuelUi
import com.ditto.runeraid.net.IncomingWarning
import com.ditto.runeraid.net.MainMenu
import com.ditto.runeraid.net.SharedTourneyTargets
import com.ditto.runeraid.net.TournamentUiState
import com.ditto.runeraid.net.TourneyClientFeedback
import com.ditto.runeraid.net.TourneyMatchClientCore
import com.ditto.runeraid.net.TourneyMatchStep
import com.ditto.runeraid.net.TourneyMatchView
import com.ditto.runeraid.net.TourneyWatchHit
import com.ditto.runeraid.net.TourneyWatchPhase
import com.ditto.runeraid.net.wholeSecondsLeft
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.TourneyAim
import com.ditto.runeraid.proto.TourneyCast
import com.ditto.runeraid.proto.TourneyHeroState
import com.ditto.runeraid.proto.TourneyMatch
import com.ditto.runeraid.proto.TourneyPhase
import com.ditto.runeraid.proto.TourneyRole
import com.ditto.runeraid.proto.TourneySeat
import com.ditto.runeraid.proto.TourneyState
import com.ditto.runeraid.proto.TourneyWelcome
import com.ditto.runeraid.rules.ArenaHeroView
import com.ditto.runeraid.rules.ArenaRules
import com.ditto.runeraid.rules.Balance
import com.ditto.runeraid.rules.CardDef
import com.ditto.runeraid.rules.CastStatus
import com.ditto.runeraid.rules.Element
import com.ditto.runeraid.tournament.Registration
import com.ditto.runeraid.tournament.TeamDuel
import com.ditto.runeraid.tournament.Watch
import com.ditto.runeraid.tournament.WatchAssist
import com.ditto.runeraid.tournament.WatchHit
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Task 5: the 1v1 tournament duel on the Arena's renderer (Decisions 2-5). [CocosDuelSession] maps the match client's
 * [DuelUi] to the renderer's [CocosReplayState] and publishes only when something visible changed (Review Focus 1);
 * [CocosTournamentDuel] starts and stops it with the TOURNAMENT page and returns there (Review Focus 2).
 */
class CocosDuelAdapterTest {
    private val balance = Balance.default
    private val x = Registration.phoneText
    private val stage = ArenaStage.forOverride("lava_bridge")!!
    private val hand = balance.cards.filter { it.isAttack }.take(4)
    private val look = CocosDuelLook(classId = "mage", portraitId = 7)

    private fun me(powerMilli: Int, hp: Int = 200) = ArenaHeroView(hp, 250, powerMilli, hand.map(CardDef::wireId), Element.FIRE,
        glowing = false, knockedOut = false)

    private val opponent = ArenaOpponent("p2", "", "Mara", "warrior", 3, hp = 300, maxHp = 320)

    private fun live(nowMs: Long, endsInMs: Long, powerMilli: Int = 4_000) = DuelUi(
        live = true, countdownLine = x.startingIn, me = me(powerMilli), opponent = opponent,
        liveEndsAtMs = nowMs + endsInMs, stage = stage,
    )

    private fun session(source: FakeDuelSource, published: MutableList<CocosReplayState>, autoPlay: Boolean = false) =
        CocosDuelSession(source, look = { look }, autoPlay = { autoPlay }, stopWatching = x.stopWatching) { published += it }

    private fun snapshot(state: CocosReplayState) = CocosReplaySnapshotFactory.create(state,
        CocosReplayViewport.fromPixels(1080, 2340, 2.625f, 1f), selected = false, revision = 1, balance = balance)

    @Test
    fun aStateWithNothingVisibleChangedKeepsTheRevision() {
        // A host State at 10 Hz: the end of the clock is worked out again from every State, a few ms apart; the power
        // creeps within one gauge step; nothing on screen moves. Only the clock's next second may rebuild the scene.
        val source = FakeDuelSource(refills = true)
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val t0 = 50_000L
        val end = t0 + 90_900
        source.duel.value = live(t0, 90_900, powerMilli = 4_010)
        source.power = { 4_010 }
        duel.update(t0)
        assertEquals(1L, duel.revision)
        for (i in 1..8) {
            val now = t0 + i * 100L
            source.duel.value = source.duel.value.copy(
                me = me(4_010 + i * 10), liveEndsAtMs = end + (if (i % 2 == 0) 3 else -2),
                opponent = opponent.copy(incomingAtMs = 0),
            )
            source.power = { 4_010 + i * 10 }
            duel.update(now)
        }
        assertEquals(1L, duel.revision, "a State that changes nothing visible must not rebuild the scene")
        assertEquals(1, published.size)
        // The clock's next whole second: one new revision.
        duel.update(t0 + 1_000)
        assertEquals(2L, duel.revision)
        assertEquals(90, published.last().clockSeconds)
        // A real change (HP) is a new revision at once.
        source.duel.value = source.duel.value.copy(me = me(4_090, hp = 150))
        duel.update(t0 + 1_050)
        assertEquals(3L, duel.revision)
    }

    @Test
    fun clockFromLiveEndsAtChangesOncePerSecond() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val end = 100_000L
        source.duel.value = live(0, 0).copy(liveEndsAtMs = end, me = me(10_000))
        var now = end - 3_250
        var wake = duel.update(now)
        assertEquals(wholeSecondsLeft(end - now), published.last().clockSeconds)
        assertEquals("0:04", snapshot(published.last()).clock)
        // The session asks to wake when the shown second changes (here 250 ms), not every frame.
        assertEquals(250L, wake)
        val seconds = mutableListOf(published.last().clockSeconds)
        while (now < end + 500) {
            now += 50
            wake = duel.update(now)
            if (published.last().clockSeconds != seconds.last()) seconds += published.last().clockSeconds
        }
        assertEquals(listOf<Int?>(4, 3, 2, 1, 0), seconds)
        assertEquals(5L, duel.revision, "one revision per shown second")
        assertEquals("0:00", snapshot(published.last()).clock)
        assertNull(wake, "nothing left to tick once the clock is out")
        // No end yet: "0:00" (DuelUi.liveEndsAtMs null).
        source.duel.value = source.duel.value.copy(liveEndsAtMs = null)
        duel.update(now)
        assertEquals(0, published.last().clockSeconds)
        // The Arena keeps its own clock (no clockSeconds): unchanged.
        assertNull(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0)).clockSeconds)
    }

    @Test
    fun spectatingHasNoHand() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val line = "Vex hit Mara with Fireball: 120"
        source.duel.value = DuelUi(
            live = true, me = me(5_000), opponent = opponent, liveEndsAtMs = 60_000, stage = stage, spectating = true,
            watchLine = line, watchRow = "Watching: Vex against Mara", partyLook = DuelPartyLook("Vex", 5, "rogue"),
        )
        duel.update(1_000)
        val state = published.last()
        assertTrue(state.spectating)
        assertFalse(state.interactive)
        assertNull(state.powerMilli, "spectators get no power: no gauge")
        val s = snapshot(state)
        assertTrue(s.spectating)
        assertTrue(s.hand.isEmpty(), "no hand while watching")
        assertFalse(s.interactive, "no drag, tap or aim while watching")
        assertEquals("Vex", s.local.name)
        assertEquals("Vex", s.local.displayName, "a watched hero is not \"(you)\"")
        assertEquals("Rogue", s.local.classTitle)
        assertEquals("portraits/portrait_05.png", s.local.portrait)
        assertEquals(listOf(line), s.message)
        assertEquals("F2EAD8", s.messageFirstColor, "the hit line in the text colour while live")
        assertEquals("Watching: Vex against Mara", s.watchRow)
        assertEquals(line, s.watchLine)
        assertEquals(x.stopWatching, s.footer?.text)
        assertEquals(CocosTournamentScreen.STOP_WATCHING, s.footer?.action)
        assertNotNull(s.layout.footer)
        assertNull(s.opponent.incomingText.takeIf { s.opponent.incomingVisible })
        // The result: the winner line in gold, no clock.
        source.duel.value = source.duel.value.copy(live = false, watchLine = "Vex wins!", watchWinner = true)
        duel.update(1_100)
        val done = snapshot(published.last())
        assertEquals(listOf("Vex wins!"), done.message)
        assertEquals("FFD75E", done.messageFirstColor)
        assertEquals("", done.clock)
        // Before the first hit: the stage's name.
        source.duel.value = source.duel.value.copy(live = true, watchLine = null, watchWinner = false)
        duel.update(1_200)
        assertEquals(listOf(stage.name), snapshot(published.last()).message)
        // Fighting: the hand is back, and no footer.
        source.duel.value = live(1_300, 30_000)
        duel.update(1_300)
        val fighting = snapshot(published.last())
        assertEquals(hand.map { it.id }, fighting.hand.map { it.id })
        assertTrue(fighting.interactive)
        assertNull(fighting.footer)
        assertNull(fighting.layout.footer)
        assertEquals("Mage", fighting.local.classTitle)
        assertEquals("Rook (you)", fighting.local.displayName)
        assertEquals("portraits/portrait_07.png", fighting.local.portrait)
        // The Arena's own snapshot keeps the defaults.
        val arena = snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0)))
        assertFalse(arena.spectating)
        assertNull(arena.footer)
        assertNull(arena.watchRow)
        assertNull(arena.powerMilli)
    }

    @Test
    fun powerRefillsLocallyBetweenStates() {
        val source = FakeDuelSource(refills = true)
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val stateAt = 10_000L
        source.duel.value = live(stateAt, 60_000, powerMilli = 3_000)
        // DuelPower: the State's power plus the refill since it arrived (1 point a second).
        source.power = { now -> 3_000 + (now - stateAt).toInt() }
        var wake = duel.update(stateAt)
        assertEquals(3_000, published.last().powerMilli)
        assertEquals(3.0, snapshot(published.last()).local.power)
        // Fold-in 1: C++ refills the gauge between revisions from the rate and the published power, so the scene is
        // rebuilt only when a whole point changes (at most once a second here), not at every tenth.
        assertEquals(source.balance.power.refillPerSecond, snapshot(published.last()).powerRefillPerSecond)
        assertEquals(1_000L, wake, "wakes when the gauge reaches its next whole point")
        wake = duel.update(stateAt + 250)
        assertEquals(1L, duel.revision, "no rebuild within a whole point: C++ eases the gauge on its own")
        assertEquals(750L, wake)
        duel.update(stateAt + 1_000)
        assertEquals(2L, duel.revision)
        assertEquals(4_000, published.last().powerMilli)
        // A rebuild for another reason carries the gauge's exact power, so C++ re-anchors where it is (no step back).
        source.duel.value = source.duel.value.copy(me = me(3_000, hp = 150))
        duel.update(stateAt + 1_400)
        assertEquals(3L, duel.revision)
        assertEquals(4_400, published.last().powerMilli)
        // Affordability still goes by the State's power (3): the 4-cost card stays greyed until the host says so.
        val four = hand.first { it.cost == 4 }
        assertFalse(snapshot(published.last()).hand.first { it.id == four.id }.affordable)
        assertTrue(snapshot(published.last()).hand.first { it.cost == 3 }.affordable)
        // Full: no more wakes for the gauge, and no refill rate for C++.
        source.power = { 10_000 }
        source.duel.value = source.duel.value.copy(me = me(10_000), liveEndsAtMs = null)
        assertNull(duel.update(stateAt + 1_500))
        // Not live (the countdown) and not a local refill: the State's own power, no refill in C++.
        source.power = { null }
        source.duel.value = source.duel.value.copy(live = false, countdownUntilMs = stateAt + 3_000, me = me(5_000))
        duel.update(stateAt + 1_600)
        assertEquals(5_000, published.last().powerMilli)
        assertNull(snapshot(published.last()).powerRefillPerSecond)
        // The Arena: no local refill either.
        assertNull(snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0))).powerRefillPerSecond)
    }

    /** Fold-in 2: host jitter on `liveEndsAtMs` near a second boundary never makes the shown second go up while live. */
    @Test
    fun clockNeverTicksBackWhileLive() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val end = 100_000L
        source.duel.value = live(0, 0).copy(liveEndsAtMs = end, me = me(10_000))
        duel.update(end - 3_000)
        assertEquals(3, published.last().clockSeconds)
        // The next State moves the end 5 ms later: 3.005 s left would show 4.
        source.duel.value = source.duel.value.copy(liveEndsAtMs = end + 5)
        duel.update(end - 3_000 + 2)
        assertEquals(3, published.last().clockSeconds, "the clock never goes back up between States")
        assertEquals(1L, duel.revision)
        duel.update(end - 2_000 + 10)
        assertEquals(2, published.last().clockSeconds)
        // Not live (a restarted match counts down again), then live with a fresh clock: shown as it is.
        source.duel.value = source.duel.value.copy(live = false, countdownUntilMs = end + 3_000)
        duel.update(end - 1_000)
        source.duel.value = source.duel.value.copy(live = true, countdownUntilMs = null, liveEndsAtMs = end + 180_000)
        duel.update(end)
        assertEquals(180, published.last().clockSeconds)
    }

    /** Fold-in 5: watching before side A's look arrives shows a neutral placeholder, never this phone's own hero. */
    @Test
    fun watchingWithNoPartyLookShowsNoOwnHero() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        session(source, published).let { duel ->
            source.duel.value = DuelUi(live = true, opponent = opponent, liveEndsAtMs = 60_000, stage = stage, spectating = true,
                watchRow = "Watching: Vex against Mara")
            duel.update(1_000)
        }
        val s = snapshot(published.last())
        assertTrue(s.spectating)
        assertEquals("?", s.local.name)
        assertEquals("?", s.local.displayName)
        assertEquals(CocosArenaAssets.portrait(1), s.local.portrait)
        assertTrue(s.local.name != "Rook" && s.local.portrait != CocosArenaAssets.portrait(look.portraitId))
    }

    // ---- Task 7: the effects' inputs, by the wire's slots ----

    private fun watchHit(seq: Int, caster: Int, target: Int, card: String, damage: Int, aimed: Int? = null, b: Balance = balance) =
        TourneyWatchHit(seq, WatchHit(caster, target, b.card(card).wireId, damage, weakness = false, blocked = false,
            reflected = false, knockedOut = false, poison = false, selfCast = false, aimed = aimed))

    /**
     * Final review M3: a 2v2 hit between two other heroes changes nothing else the duel shows, so the match client's DuelUi
     * would be equal and its StateFlow would drop it (the hit then waited for the next State, ~200 ms). The client stamps
     * the newest hit's seq ([DuelUi.fxRevision]), so the running duel wakes and draws the hit at once.
     */
    @Test
    fun aHitNotInvolvingMeWakesTheDuelAtOnce() {
        val fake = FakeDuelSource()
        val tournament = FakeTournament(duelSource = fake)
        val published = mutableListOf<CocosReplayState>()
        val sink = object : CocosLiveSink {
            override fun startLive(driver: CocosArenaDriver) = Unit
            override fun publishLiveState(state: CocosReplayState, sourceNanos: Long, fromUpdate: Boolean) { published += state }
            override fun stopLive(driver: CocosArenaDriver) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            fake.duel.value = live(1_000, 60_000).copy(mySlot = 0, opponentSlot = 2)
            val duel = CocosTournamentDuel(tournament, sink, look = { look }, now = { 1_000L }, context = Dispatchers.Unconfined)
            duel.sync(true, scope)
            val before = published.size
            // Slot 3 hits slot 1: neither is me. Only the hits and their revision change.
            fake.hits = listOf(watchHit(7, caster = 3, target = 1, card = "fireball", damage = 12))
            fake.duel.value = fake.duel.value.copy(fxRevision = 7)
            assertTrue(published.size > before, "the duel woke for the hit")
            assertEquals(listOf(7L), published.last().fxInputs.map { it.seq })
            duel.stop()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun tournamentHitsBecomeFxInputs() {
        // I'm side B (slot 1); the opponent is slot 0. Each hit is the core's, by its seq, as DuelFxInput.of makes it.
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        source.duel.value = live(1_000, 60_000).copy(mySlot = 1, opponentSlot = 0)
        duel.update(1_000)
        assertTrue(published.last().fxInputs.isEmpty())
        val before = duel.revision
        source.hits = listOf(watchHit(1, caster = 0, target = 1, card = "fireball", damage = 40))
        duel.update(1_010)
        assertEquals(before + 1, duel.revision, "a new hit is a visible change")
        val state = published.last()
        assertEquals(source.hits.map { DuelFxInput.of(it, balance) }, state.fxInputs)
        assertEquals(1, state.localSlot)
        assertEquals(0, state.opponentSlot)
        val s = snapshot(state)
        val input = s.fxInputs.single()
        assertEquals(1L, input.seq)
        assertEquals("TOURNEY_HIT", input.source)
        assertEquals(0 to 1, input.caster to input.target)
        assertEquals(-1, input.aimed)
        assertEquals("Fireball", input.label)
        assertEquals("fire", input.element)
        assertEquals(40, input.amount)
        assertEquals(1, s.local.slot, "my card is my wire slot")
        assertEquals(0, s.opponent.slot)
        // The same hits again: nothing new to publish.
        duel.update(1_020)
        assertEquals(before + 1, duel.revision)
        // The Arena's own snapshot: me 0, the opponent 1, no inputs unless its client sends them.
        val arena = snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0)))
        assertEquals(0 to 1, arena.local.slot to arena.opponent.slot)
        assertTrue(arena.fxInputs.isEmpty())
    }

    @Test
    fun noPowerRefusalBecomesAnFxInput() {
        // Fighting as slot 1: the host refused my Fireball (NO_POWER). The refusal's seq is the core's, in order with the hits.
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val fireball = balance.card("fireball")
        source.hits = listOf(watchHit(2, caster = 0, target = 1, card = "cleave", damage = 9))
        source.feedback = TourneyClientFeedback(3, TourneyClientFeedback.Kind.Refused(CastStatus.NO_POWER), fireball.wireId)
        source.duel.value = live(1_000, 60_000).copy(mySlot = 1, opponentSlot = 0)
        duel.update(1_000)
        val inputs = published.last().fxInputs
        assertEquals(listOf(2L, 3L), inputs.map { it.seq })
        assertEquals(
            DuelFxInput(3, DuelFxInput.Source.NO_POWER, 1, 1, cardId = fireball.wireId, label = "Fireball", element = "fire"),
            inputs.last(),
        )
        assertEquals("NO_POWER", snapshot(published.last()).fxInputs.last().source)
        // Another refusal (not live, no target) is no NO POWER.
        source.feedback = TourneyClientFeedback(4, TourneyClientFeedback.Kind.Refused(CastStatus.INVALID), fireball.wireId)
        duel.update(1_010)
        assertEquals(listOf(2L), published.last().fxInputs.map { it.seq })
        // Watching: never (spectators don't cast).
        source.feedback = TourneyClientFeedback(5, TourneyClientFeedback.Kind.Refused(CastStatus.NO_POWER), fireball.wireId)
        source.duel.value = source.duel.value.copy(spectating = true, mySlot = 0, opponentSlot = 1)
        duel.update(1_020)
        assertTrue(published.last().fxInputs.none { it.source == DuelFxInput.Source.NO_POWER })
    }

    @Test
    fun watchingFillsFxInputs() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val revive = balance.card("revive")
        source.hits = listOf(
            watchHit(4, caster = 1, target = 0, card = "fireball", damage = 25),
            TourneyWatchHit.of(5, WatchAssist(1, 1, revive.wireId, healed = 0, power = 0, revived = false, shielded = true,
                guarded = false)),
        )
        source.duel.value = DuelUi(
            live = true, me = me(0), opponent = opponent, liveEndsAtMs = 60_000, stage = stage, spectating = true,
            watchRow = "Watching: Vex against Mara", partyLook = DuelPartyLook("Vex", 5, "rogue"), mySlot = 0, opponentSlot = 1,
        )
        duel.update(1_000)
        val state = published.last()
        assertEquals(listOf(4L, 5L), state.fxInputs.map { it.seq })
        assertEquals(DuelFxInput.Source.TOURNEY_ASSIST, state.fxInputs[1].source)
        val s = snapshot(state)
        assertEquals(listOf("TOURNEY_HIT", "TOURNEY_ASSIST"), s.fxInputs.map { it.source })
        assertTrue(s.fxInputs[1].shielded)
        assertEquals("Revive", s.fxInputs[1].label)
        // Side A's hero is the party card (slot 0), side B's the opponent (slot 1).
        assertEquals(0 to 1, s.local.slot to s.opponent.slot)
    }

    @Test
    fun twoVTwoInputsCarrySlots() {
        val source = FakeDuelSource(balance = two).also { it.targetRule = rule(teams()) }
        val guard = two.card("guard_ally")
        source.hits = listOf(
            // Gorin (3) hits Mara (1) aimed at me (0): Mara's Guard Ally took it.
            watchHit(1, caster = 3, target = 1, card = "cleave", damage = 18, aimed = 0, b = two),
            TourneyWatchHit.of(2, WatchAssist(1, 0, guard.wireId, healed = 0, power = 0, revived = false, shielded = false,
                guarded = true)),
        )
        val published = mutableListOf<CocosReplayState>()
        source.duel.value = duel2v2()
        session(source, published).update(1_000)
        val s = snapshot2(published.last())
        assertEquals(listOf(3 to 1, 1 to 0), s.fxInputs.map { it.caster to it.target })
        assertEquals(0, s.fxInputs[0].aimed)
        assertEquals("Cleave", s.fxInputs[0].label)
        assertEquals("physical", s.fxInputs[0].element)
        assertTrue(s.fxInputs[1].guarded)
        // Every hero's card carries its wire slot: me 0, my partner 1, the opponents 2 and 3.
        assertEquals(0, s.local.slot)
        assertEquals(2, s.opponent.slot)
        assertEquals(listOf(3), s.otherOpponents.map { it.person.slot })
        assertEquals(listOf(1), s.teammates.map { it.person.slot })
    }

    // ---- Task 6: the 2v2 tournament duel ----

    private val two = balance.forTwoVTwo()
    private fun wire(id: String) = two.card(id).wireId
    /** My hand in the 2v2 match: an attack, a partner card, a self card, an ally-or-self card. */
    private val hand4 = listOf("cleave", "guard_ally", "shield_wall", "heal")

    private fun hero(slot: Int, name: String, cls: String, portrait: Int, isMe: Boolean = false, ko: Boolean = false,
                     guarded: Boolean = false) = DuelHero(slot, name, cls, portrait, hp = if (ko) 0 else 300, maxHp = 400,
        hasPower = isMe, weakness = Element.FIRE, glowing = false, knockedOut = ko, shielded = false, reflecting = false,
        poisoned = false, marked = false, guarded = guarded, isMe = isMe)

    /** Me (Vex, slot 0) and my partner Mara (slot 1) against Tess (2) and Gorin (3); [aims] every aim on the wire. */
    private fun teams(aims: List<DuelAim> = emptyList(), gorinDown: Boolean = false, tessGuarded: Boolean = false,
                      maraDown: Boolean = false) = DuelTeams(
        opponents = listOf(hero(2, "Tess", "rogue", 4, guarded = tessGuarded), hero(3, "Gorin", "warrior", 6, ko = gorinDown)),
        party = listOf(hero(1, "Mara", "cleric", 9, ko = maraDown), hero(0, "Vex", "mage", 7, isMe = true)),
        opponentTeam = "Tess & Gorin", partyTeam = "Vex & Mara", aims = aims,
    )

    private fun duel2v2(teams: DuelTeams = teams(), powerMilli: Int = 6_000) = DuelUi(
        live = true, countdownLine = x.startingIn,
        me = ArenaHeroView(300, 400, powerMilli, hand4.map(::wire), Element.FIRE, glowing = false, knockedOut = false),
        opponent = ArenaOpponent("p2", "", "Tess", "rogue", 4, hp = 300, maxHp = 400),
        liveEndsAtMs = 120_000, stage = stage, teams = teams,
    )

    /** The core's rule (Decision 9) for [teams]: attacks onto a standing opponent, ally onto a standing partner, self onto me. */
    private fun rule(t: DuelTeams): (Int, Int) -> Boolean = { card, slot ->
        val h = t.hero(slot)
        when (two.cardByWireId(card)?.id) {
            "cleave" -> slot in listOf(2, 3) && h?.knockedOut == false
            "guard_ally" -> slot == 1 && h?.knockedOut == false
            "shield_wall" -> slot == 0
            "heal" -> slot == 0 || (slot == 1 && h?.knockedOut == false)
            else -> false
        }
    }

    private fun snapshot2(state: CocosReplayState) = CocosReplaySnapshotFactory.create(state,
        CocosReplayViewport.fromPixels(1080, 2340, 2.625f, 1f), selected = false, revision = 1, balance = two)

    private fun twoVTwo(t: DuelTeams = teams(), spectating: Boolean = false): CocosReplaySnapshot {
        val source = FakeDuelSource(balance = two).also { it.targetRule = rule(t) }
        val published = mutableListOf<CocosReplayState>()
        source.duel.value = duel2v2(t).let { if (spectating) it.copy(spectating = true, watchRow = "Watching: Vex & Mara against Tess & Gorin") else it }
        session(source, published).update(1_000)
        return snapshot2(published.last())
    }

    @Test
    fun twoVTwoTargetsFollowCanTarget() {
        val s = twoVTwo(teams(gorinDown = true))
        val bySlot = s.targets.associateBy { it.slot }
        assertEquals(setOf(0, 1, 2, 3), bySlot.keys, "every hero on screen is a drop target")
        // Each target's cards are the hand's cards DuelSource.canTarget allows there; a knocked-out opponent takes none
        // (a drop there says "not now").
        assertEquals(listOf("cleave"), bySlot.getValue(2).cards)
        assertEquals(emptyList(), bySlot.getValue(3).cards)
        assertEquals(listOf("guard_ally", "heal"), bySlot.getValue(1).cards)
        assertEquals(listOf("shield_wall", "heal"), bySlot.getValue(0).cards)
        // The rects are the Kotlin layout's: the opponents' cards side by side, my partner over me in the party column.
        assertEquals(s.layout.opponent.hit, bySlot.getValue(2).rect)
        assertEquals(s.otherOpponents.single().geometry.hit, bySlot.getValue(3).rect)
        assertEquals(s.teammates.single().geometry.member, bySlot.getValue(1).rect)
        assertEquals(s.layout.partyMember.member, bySlot.getValue(0).rect)
        assertEquals("Tess", s.opponent.name)
        assertEquals("Gorin", s.otherOpponents.single().person.name)
        assertTrue(s.otherOpponents.single().person.dimmed, "a knocked-out opponent is dimmed")
        assertEquals("Mara", s.teammates.single().person.name)
        assertFalse(s.teammates.single().person.showsPower, "my partner's power isn't on the wire: no gauge")
        assertEquals("Vex (you)", s.local.displayName)
        assertTrue(s.local.showsPower)
        assertTrue(bySlot.getValue(2).rect.y < bySlot.getValue(1).rect.y && bySlot.getValue(1).rect.y < bySlot.getValue(0).rect.y,
            "one stacked column: both opponents at the top, then my partner, then me")
        // The match's balance (fold-in 4): Heal's and the hand's numbers are the 2v2 ones.
        assertEquals(hand4, s.hand.map { it.id })
        // Watching, the countdown and auto-play: no targets (nothing can be dragged).
        assertTrue(twoVTwo(spectating = true).targets.isEmpty())
        // 1v1 and the Arena: no targets (the opponent's own hit rect, as before).
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        source.duel.value = live(0, 30_000)
        session(source, published).update(0)
        assertTrue(snapshot(published.last()).targets.isEmpty())
        assertTrue(snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0))).targets.isEmpty())
    }

    @Test
    fun dropOnAnUntargetableSlotSendsNothing() {
        val match = CoreMatch(two)
        val driver = CocosDuelDriver(match.source, onLeave = {}, onMain = { it() })
        CocosReplayBridge.startLive(driver)
        try {
            // Review Focus 4: Revive dropped on my standing partner, an attack on my partner: nothing is sent, "not now".
            CocosReplayBridge.cast("revive", 1)
            assertTrue(match.casts.isEmpty())
            assertEquals(TourneyClientFeedback.Kind.Refused(CastStatus.NO_TARGET), match.core.lastResult?.kind)
            CocosReplayBridge.cast("cleave", 1)
            // An attack dropped on a knocked-out opponent: nothing either.
            match.state(ko = setOf(3))
            CocosReplayBridge.cast("cleave", 3)
            assertTrue(match.casts.isEmpty())
            // Dropped on a standing opponent: cast there.
            CocosReplayBridge.cast("cleave", 2)
            assertEquals(listOf(2), match.casts.map { it.target_slot })
            // My partner down: Revive dropped on it is cast there.
            match.state(ko = setOf(1))
            CocosReplayBridge.cast("revive", 1)
            assertEquals(listOf(2, 1), match.casts.map { it.target_slot })
            // The aim follows the hero under the finger only where the card may land; elsewhere where a tap would go.
            CocosReplayBridge.aim("cleave", 1, 1f)
            assertEquals(2, match.aims.last().target_slot)
        } finally {
            CocosReplayBridge.stopLive(driver)
        }
    }

    /**
     * Final review 3: the match client's balance follows its main-thread 2v2 flag, so C++'s GL thread (a cast's card id,
     * the snapshot under setSelected) reads only the copy the driver took on the main thread, refreshed by the duel's loop.
     */
    @Test
    fun theGlThreadReadsTheDriversBalanceNotTheSources() {
        var reads = 0
        var current = balance
        val fake = FakeDuelSource()
        val source = object : DuelSource by fake {
            override val balance: Balance get() { reads++; return current }
        }
        val driver = CocosDuelDriver(source, onLeave = {}, onMain = { it() })
        val taken = reads
        CocosReplayBridge.startLive(driver)
        try {
            driver.cast("cleave")
            driver.aimAt("cleave", 2, 0.5f)
            CocosReplayBridge.liveSnapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0)))
            assertEquals(taken, reads, "no read of the source's balance off the main thread")
            assertTrue(driver.balance === balance)
            // The match turns out 2v2: the main-thread refresh hands the 2v2 numbers over.
            current = two
            driver.refreshBalance()
            assertTrue(driver.balance === two)
        } finally {
            CocosReplayBridge.stopLive(driver)
        }
        // The duel's loop refreshes it on the main thread before each update.
        val tournament = FakeTournament(duelSource = source)
        val sink = object : CocosLiveSink {
            var started: CocosArenaDriver? = null
            override fun startLive(driver: CocosArenaDriver) { started = driver }
            override fun publishLiveState(state: CocosReplayState, sourceNanos: Long, fromUpdate: Boolean) = Unit
            override fun stopLive(driver: CocosArenaDriver) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            current = balance
            val duel = CocosTournamentDuel(tournament, sink, look = { look }, now = { 1_000L }, context = Dispatchers.Unconfined)
            duel.sync(true, scope)
            val started = assertNotNull(sink.started)
            assertTrue(started.balance === balance)
            current = two
            fake.duel.value = DuelUi(live = true, liveEndsAtMs = 90_000)
            assertTrue(started.balance === two, "the 2v2 numbers reach the driver with the next update")
            duel.stop()
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun tapUsesDefaultTarget() {
        val match = CoreMatch(two)
        val driver = CocosDuelDriver(match.source, onLeave = {}, onMain = { it() })
        CocosReplayBridge.startLive(driver)
        try {
            match.state(hp = mapOf(2 to 300, 3 to 120))
            // A tap (or a fling onto no hero) is slot -1: the core's defaultTarget. Guard Ally to my partner; an attack to
            // the bot rule's pick (the lower HP share), then to the opponent I last picked.
            CocosReplayBridge.cast("guard_ally", -1)
            CocosReplayBridge.cast("cleave", -1)
            CocosReplayBridge.cast("cleave", 2)
            CocosReplayBridge.cast("cleave", -1)
            assertEquals(listOf(1, 3, 2, 2), match.casts.map { it.target_slot })
            // A self card's tap goes to me.
            CocosReplayBridge.cast("shield_wall", -1)
            assertEquals(0, match.casts.last().target_slot)
        } finally {
            CocosReplayBridge.stopLive(driver)
        }
    }

    @Test
    fun aimBadgesForEveryHero() {
        val aims = listOf(
            DuelAim(caster = 0, target = 2, card = wire("cleave"), progress = 1f),       // mine at Tess
            DuelAim(caster = 1, target = 0, card = wire("heal"), progress = 0.1f),       // Mara's Heal at me, just started
            DuelAim(caster = 2, target = 1, card = two.card("firebolt").wireId, progress = 0.6f),
            DuelAim(caster = 3, target = 3, card = wire("shield_wall"), progress = 0.5f), // Gorin's self card
        )
        val s = twoVTwo(teams(aims))
        assertEquals(listOf(2, 0, 1, 3), s.aimBadges.map { it.slot }, "one badge per aim, on the hero it aims at")
        val tess = s.aimBadges.first { it.slot == 2 }
        assertEquals(CocosArenaAssets.portrait(7), tess.portrait, "the caster's portrait (Vex)")
        assertEquals(CocosArenaAssets.elementColor(Element.PHYSICAL), tess.ring, "ringed in the card's element colour")
        assertEquals(1f, tess.alpha)
        val mine = s.aimBadges.first { it.slot == 0 }
        assertEquals(CocosArenaAssets.portrait(9), mine.portrait)
        assertEquals("FFD75E", mine.ring, "a card with no element: gold")
        assertTrue(mine.alpha < 0.5f, "fainter early in the drag")
        assertEquals(CocosArenaAssets.elementColor(Element.FIRE), s.aimBadges.first { it.slot == 1 }.ring)
        // Each badge sits at the top-right inside its hero's card.
        fun inside(r: CocosReplayRect, outer: CocosReplayRect) = r.x >= outer.x && r.right <= outer.right && r.y >= outer.y && r.bottom <= outer.bottom
        assertTrue(inside(tess.rect, s.layout.opponent.card))
        assertTrue(inside(mine.rect, s.layout.partyMember.member))
        assertTrue(inside(s.aimBadges.first { it.slot == 1 }.rect, s.teammates.single().geometry.member))
        assertTrue(inside(s.aimBadges.first { it.slot == 3 }.rect, s.otherOpponents.single().geometry.card))
        assertEquals(18, tess.rect.w)
        // An aim's progress moving within its step keeps the revision (the badge's alpha is stepped).
        val source = FakeDuelSource(balance = two)
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        source.duel.value = duel2v2(teams(listOf(DuelAim(2, 0, wire("cleave"), 0.52f))))
        duel.update(1_000)
        source.duel.value = duel2v2(teams(listOf(DuelAim(2, 0, wire("cleave"), 0.55f))))
        duel.update(1_010)
        assertEquals(1L, duel.revision)
        source.duel.value = duel2v2(teams(emptyList()))
        duel.update(1_020)
        assertEquals(2L, duel.revision, "an aim ending removes its badge at once")
        assertTrue(snapshot2(published.last()).aimBadges.isEmpty())
    }

    @Test
    fun teamCaptions() {
        val s = twoVTwo()
        val (theirs, ours) = s.teamCaptions
        assertEquals("Tess & Gorin", theirs.text)
        assertEquals("Vex & Mara", ours.text)
        // The other team's name over its two cards, in the backdrop; mine at the party column's top left, in gold.
        assertTrue(theirs.rect.bottom <= s.layout.opponent.hit.y && theirs.rect.y >= s.layout.backdrop.y)
        assertEquals("center", theirs.align)
        assertEquals(s.layout.party.x + 10, ours.rect.x)
        assertEquals(s.layout.party.y + 4, ours.rect.y)
        assertEquals("FFD75E", ours.color)
        assertEquals("left", ours.align)
        // The hint names the other team.
        assertEquals("Drag a card onto Tess & Gorin", s.message.last())
        // Watching: the same captions (side B over side A), the party not "(you)".
        val watched = twoVTwo(spectating = true)
        assertEquals(listOf("Tess & Gorin", "Vex & Mara"), watched.teamCaptions.map { it.text })
        assertEquals("Vex", watched.local.displayName)
        assertEquals("Watching: Vex & Mara against Tess & Gorin", watched.watchRow)
        // 1v1: none.
        assertTrue(snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0))).teamCaptions.isEmpty())
    }

    @Test
    fun assistAndGuardedLines() {
        // A partner card (TourneyAssist) and a hit my partner's Guard Ally took read the shared Watch lines (the client
        // writes them into the feedback); the Message card shows the newest, gold for a good one, warn for a hit taken.
        val assist = Watch.assistLine(WatchAssist(1, 0, wire("heal"), healed = 60, power = 0, revived = false, shielded = false,
            guarded = false), "Mara", "Vex", "Heal")
        val guarded = Watch.hitLine(WatchHit(2, 0, wire("cleave"), 30, false, false, false, false, false, false, aimed = 1),
            "Tess", "Vex", "Cleave", aimedName = "Mara")
        val source = FakeDuelSource(balance = two)
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        source.duel.value = duel2v2(teams(tessGuarded = true, maraDown = true)).copy(lastResult = CastFeedback(1, assist, true, false, seq = 5))
        duel.update(1_000)
        var s = snapshot2(published.last())
        assertEquals(assist, s.message.first())
        assertEquals("FFD75E", s.messageFirstColor)
        source.duel.value = source.duel.value.copy(lastHitTaken = CastFeedback(2, guarded, false, false, seq = 6))
        duel.update(1_100)
        s = snapshot2(published.last())
        assertEquals(guarded, s.message.first())
        assertEquals("FF7A45", s.messageFirstColor)
        // GUARDED on an opponent's card (gold, beside its class); KNOCKED OUT on my partner's.
        assertTrue(s.opponent.guarded)
        assertEquals("Rogue · ${TeamDuel.text.guarded}", s.opponent.classStatus)
        assertEquals(TeamDuel.text.knockedOut, s.teammates.single().person.chips.first().text)
        assertTrue(s.teammates.single().person.dimmed)
        // Watching: the watch line (an assist line too) is the Message card's.
        source.duel.value = duel2v2().copy(spectating = true, watchLine = assist)
        duel.update(1_200)
        assertEquals(listOf(assist), snapshot2(published.last()).message)
    }

    // ---- Task 7 ----

    /** Fold-in 1: INCOMING! in 2v2 stays on the last caster while IncomingWarning.fresh holds, as in 1v1. */
    @Test
    fun incomingOutlivesTheAimIn2v2() {
        val source = FakeDuelSource(balance = two)
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val at = 1_000L
        val aimed = duel2v2(teams(listOf(DuelAim(caster = 3, target = 0, card = wire("cleave"), progress = 1f))))
        source.duel.value = aimed.copy(opponent = aimed.opponent!!.copy(incomingCard = wire("cleave"), incomingAtMs = at))
        duel.update(at)
        assertTrue(snapshot2(published.last()).otherOpponents.single().person.incomingVisible, "Gorin aims at me: INCOMING! on Gorin")
        // The aim ends 100 ms later; the warning is still fresh, so it stays on Gorin (not hidden, not moved).
        source.duel.value = source.duel.value.copy(teams = teams())
        duel.update(at + 100)
        var s = snapshot2(published.last())
        assertTrue(s.otherOpponents.single().person.incomingVisible, "INCOMING! holds on the last caster while fresh")
        assertFalse(s.opponent.incomingVisible)
        // Stale: gone, at the same time as in 1v1.
        duel.update(at + IncomingWarning.FRESH_MS + 1)
        s = snapshot2(published.last())
        assertFalse(s.otherOpponents.single().person.incomingVisible || s.opponent.incomingVisible)
        // A warning whose aim was never seen sits on the primary opponent.
        val other = session(source, published)
        source.duel.value = duel2v2().let { it.copy(opponent = it.opponent!!.copy(incomingCard = wire("cleave"), incomingAtMs = 5_000)) }
        other.update(5_050)
        assertTrue(snapshot2(published.last()).opponent.incomingVisible, "no aim seen: on the primary opponent (Tess)")
    }

    /** Fold-in 2: a 2v2 duel shows the match's numbers (cost, HP, affordability); the live snapshot uses the driver's balance. */
    @Test
    fun twoVTwoNumbersComeFromTheMatchBalance() {
        val shield = "divine_shield"
        assertTrue(two.card(shield).cost != balance.card(shield).cost && ArenaRules.arenaHp(two, "mage") != ArenaRules.arenaHp(balance, "mage"),
            "the 2v2 numbers differ from the Arena's (balance.json twoVTwo)")
        val source = FakeDuelSource(balance = two)
        val published = mutableListOf<CocosReplayState>()
        val power = balance.card(shield).cost * 1000
        source.duel.value = duel2v2(powerMilli = power).let { it.copy(me = it.me!!.copy(hand = listOf(wire(shield)))) }
        session(source, published).update(1_000)
        val card = snapshot2(published.last()).hand.single()
        assertEquals(two.card(shield).cost, card.cost)
        assertFalse(card.affordable, "affordable by the Arena's cost, not by the match's")
        // Before the first State, my full HP is the match's.
        source.duel.value = DuelUi(live = true, stage = stage)
        session(source, published).update(1_000)
        assertEquals(ArenaRules.arenaHp(two, "mage"), published.last().local.maxHp)
        // publishLiveState's snapshot: the live driver's balance (the tournament driver: the source's), else the Arena's.
        val state = published.first()
        val driver = CocosDuelDriver(source, onLeave = {}, onMain = { it() })
        CocosReplayBridge.startLive(driver)
        try {
            assertEquals(two.card(shield).cost, CocosReplayBridge.liveSnapshot(state).hand.single().cost)
        } finally {
            CocosReplayBridge.stopLive(driver)
        }
        CocosReplayBridge.startLive(ArenaOnly)
        try {
            assertEquals(balance.card(shield).cost, CocosReplayBridge.liveSnapshot(state).hand.single().cost)
        } finally {
            CocosReplayBridge.stopLive(ArenaOnly)
        }
    }

    /** Decision 7: each 2v2 target carries what TalkBack reads and one "Cast {card} on {name}" action per card. */
    @Test
    fun heroTargetsCarryTalkBackActions() {
        val s = twoVTwo(teams(gorinDown = true))
        val bySlot = s.targets.associateBy { it.slot }
        fun name(id: String) = two.card(id).name
        assertEquals(listOf(TeamDuel.castOn(name("cleave"), "Tess")), bySlot.getValue(2).actions)
        assertEquals(emptyList(), bySlot.getValue(3).actions, "a knocked-out opponent offers no cast")
        assertEquals(listOf(TeamDuel.castOn(name("guard_ally"), "Mara"), TeamDuel.castOn(name("heal"), "Mara")),
            bySlot.getValue(1).actions)
        assertEquals(listOf(TeamDuel.castOn(name("shield_wall"), "Vex"), TeamDuel.castOn(name("heal"), "Vex")),
            bySlot.getValue(0).actions)
        // Each hero is read once, with the words drawn on its card (never a slot).
        assertEquals("Tess, ${s.opponent.classStatus}, ${s.opponent.hpText}, ${s.opponent.weaknessStatus}", bySlot.getValue(2).label)
        assertTrue(bySlot.getValue(3).label.startsWith("Gorin, ") && "KNOCKED OUT" in bySlot.getValue(3).label)
        assertTrue(bySlot.getValue(1).label.startsWith("Mara, Cleric, "))
        assertFalse("POWER" in bySlot.getValue(1).label.uppercase(), "my partner's card has no gauge")
        assertTrue(bySlot.getValue(0).label.startsWith("Vex (you), Mage, ") && s.local.powerText in bySlot.getValue(0).label)
        assertTrue(s.targets.none { "P" + it.slot in it.label.split(", ") })
    }

    /**
     * Fold-in 5: the other team's caption never lands in the stage-title row (title and clock) nor on the cards (their
     * hit area, where INCOMING! sits). Where the backdrop is too short for a row between them it is left out: the hint and
     * the watch row still name the team, and every card names its hero.
     */
    @Test
    fun opponentCaptionNeverOverlapsTheTitleRowOrTheCards() {
        val screens = listOf(
            Triple(904, 2316, 2.625f),   // Galaxy Z Fold5 cover
            Triple(1812, 2176, 2.625f),  // Fold5 inner
            Triple(1080, 2400, 2.625f),  // Pixel 6 / 6a
            Triple(720, 1280, 2.0f),     // a short phone
            Triple(2400, 1080, 2.625f),  // a phone held sideways
        )
        var shown = 0
        for ((w, h, d) in screens) for (font in listOf(1f, 1.3f, 2f)) for (watching in listOf(false, true)) {
            val st = CocosReplayState(CocosReplayPhase.LIVE, 0, 0, ArenaHeroView(300, 400, 5_000, listOf(wire("cleave")), Element.FIRE,
                glowing = false, knockedOut = false), ArenaHeroView(300, 400, 0, emptyList(), Element.FIRE, glowing = false, knockedOut = false),
                tournament = true, spectating = watching, teams = teams(),
                footer = if (watching) CocosDuelButton(x.stopWatching, CocosTournamentScreen.STOP_WATCHING) else null)
            val s = CocosReplaySnapshotFactory.create(st, CocosReplayViewport.fromPixels(w, h, d, font), false, 1, two)
            val l = s.layout
            val where = "${w}x$h font $font watching $watching"
            assertEquals("Vex & Mara", s.teamCaptions.last().text, "my team's caption always shows ($where)")
            val theirs = s.teamCaptions.singleOrNull { it.text == "Tess & Gorin" } ?: continue
            shown++
            val titleBottom = maxOf(l.stageTitle.bottom, l.stageClock.bottom)
            val hitTop = minOf(l.opponent.hit.y, s.otherOpponents.single().geometry.hit.y)
            assertTrue(theirs.rect.y >= titleBottom, "caption below the title row ($where): ${theirs.rect} vs $titleBottom")
            assertTrue(theirs.rect.bottom <= hitTop, "caption above the cards ($where): ${theirs.rect} vs $hitTop")
        }
        assertTrue(shown >= 10, "the caption still shows wherever there is room ($shown)")
    }

    /** Decision 7: only the watched winner line is announced (polite); hit lines and the fighter's own lines are not. */
    @Test
    fun onlyTheWatchedWinnerLineIsAnnounced() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        val watched = DuelUi(live = true, me = me(5_000), opponent = opponent, liveEndsAtMs = 60_000, stage = stage, spectating = true,
            watchLine = "Vex hit Mara with Fireball: 120", partyLook = DuelPartyLook("Vex", 5, "rogue"))
        source.duel.value = watched
        duel.update(1_000)
        assertNull(snapshot(published.last()).announce, "a hit line is not announced")
        val wins = x.watchWins.replace("{name}", "Vex")
        source.duel.value = watched.copy(live = false, watchLine = wins, watchWinner = true)
        duel.update(1_100)
        assertEquals(wins, snapshot(published.last()).announce)
        // Fighting: nothing is announced from the duel (my result shows on the TOURNAMENT page).
        source.duel.value = live(1_200, 30_000).copy(watchLine = wins, watchWinner = true)
        duel.update(1_200)
        assertNull(snapshot(published.last()).announce)
        // The Arena: none.
        assertNull(snapshot(CocosReplayState(CocosReplayPhase.LIVE, 0, 0, me(0), me(0))).announce)
    }

    @Test
    fun countdownLineFromDuelUi() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        val duel = session(source, published)
        source.duel.value = DuelUi(countdownUntilMs = 12_400, countdownLine = x.startingIn, me = me(5_000), opponent = opponent,
            stage = stage)
        val wake = duel.update(10_000)
        val s = snapshot(published.last())
        assertEquals(CocosReplayPhase.COUNTDOWN, s.phase)
        assertEquals(listOf("Lava Bridge", "Starting in 3"), s.message)
        assertEquals("Starting in 3", s.countdownLine)
        assertEquals("FFD75E", s.messageAccent)
        assertEquals("FFD75E", s.messageFirstColor)
        assertEquals(400L, wake)
        duel.update(10_400)
        assertEquals(listOf("Lava Bridge", "Starting in 2"), snapshot(published.last()).message)
        // At least 1 until it ends.
        duel.update(12_399)
        assertEquals("Starting in 1", snapshot(published.last()).countdownLine)
        // The Arena's countdown ("Lava Bridge — 3", one line) is unchanged.
        val arena = snapshot(CocosReplayState(CocosReplayPhase.COUNTDOWN, 0, 3, me(0), me(0),
            stage = CocosArenaStage.forOverride("lava_bridge")!!))
        assertEquals(listOf("Lava Bridge — 3"), arena.message)
        assertNull(arena.countdownLine)
    }

    @Test
    fun leavingATournamentResultReturnsToTheTournament() {
        val tournament = FakeTournament(duelSource = FakeDuelSource().also {
            it.duel.value = DuelUi(live = true, me = me(5_000), opponent = opponent, liveEndsAtMs = 90_000, stage = stage)
        })
        val sink = FakeSink()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            // Every read of the nano clock returns the next value, so a stamp shows which read it came from.
            val reads = mutableListOf<Long>()
            val duel = CocosTournamentDuel(tournament, sink, look = { look }, now = { 1_000L }, context = Dispatchers.Unconfined,
                nanos = { ((reads.size + 1L) * 1_000L).also(reads::add) })
            tournament.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Live)
            assertTrue(duel.shows(TOURNAMENT_PAGE, tournament.state.value, tournament.match.value))
            assertFalse(duel.sync(true, scope))
            val driver = assertNotNull(sink.started)
            assertEquals(TOURNAMENT_PAGE, driver.returnPage, "leaving a tournament duel returns to TOURNAMENT, not ARENA")
            assertTrue(sink.published.isNotEmpty(), "the duel draws at once")
            // Task 7 (perf): a revision a State caused carries the collector's stamp (the moment the match client's DuelUi
            // reached Kotlin), read once, before the publish; the session doesn't read the clock again for it.
            val readsBefore = reads.size
            val publishedBefore = sink.published.size
            (tournament.duel as FakeDuelSource).duel.value = DuelUi(live = true, me = me(5_000, hp = 120), opponent = opponent,
                liveEndsAtMs = 90_000, stage = stage)
            assertEquals(publishedBefore + 1, sink.published.size, "the HP change is one new revision")
            assertEquals(readsBefore + 1, reads.size, "one clock read: the collector's stamp")
            assertEquals(reads.last(), sink.sources.last(), "the revision carries the stamp taken when the State arrived")
            assertTrue(sink.fromUpdates.last(), "and says it came from a received update")
            // My result: the duel gives way to the page (its result card), which republishes.
            tournament.mutableMatch.value = TourneyMatchView(running = true, step = TourneyMatchStep.Finished(won = true),
                resultLine = x.youWon)
            assertFalse(duel.shows(TOURNAMENT_PAGE, tournament.state.value, tournament.match.value))
            assertTrue(duel.sync(false, scope), "stopping says the page must be shown again")
            assertTrue(sink.stopped === driver)
            assertEquals(TOURNAMENT_PAGE, CocosLiveRoute.afterLeave(driver))
            assertEquals("ARENA", CocosLiveRoute.afterLeave(null))
            // Back on the duel (or its settings sheet) goes through the page's Back rules, never leave().
            assertEquals(CocosLiveRoute.Back.PAGES, CocosLiveRoute.back(overlay = false, driver = driver, replay = false))
            assertEquals(CocosLiveRoute.Back.LEAVE, CocosLiveRoute.back(overlay = false, driver = ArenaOnly, replay = false))
            assertEquals(CocosLiveRoute.Back.PAGES, CocosLiveRoute.back(overlay = true, driver = ArenaOnly, replay = false))
            assertEquals(CocosLiveRoute.Back.PAGES, CocosLiveRoute.back(overlay = false, driver = null, replay = false))
            assertEquals(CocosLiveRoute.Back.LEAVE, CocosLiveRoute.back(overlay = false, driver = null, replay = true))
            // Watching a result: the duel stays until Back (or STOP WATCHING) stops watching.
            tournament.mutableMatch.value = TourneyMatchView(running = false, step = TourneyMatchStep.Watching, watching = true,
                watchPhase = TourneyWatchPhase.Finished(0))
            assertTrue(duel.shows(TOURNAMENT_PAGE, tournament.state.value, tournament.match.value))
            assertFalse(duel.sync(true, scope))
            val watched = assertNotNull(sink.started)
            // The driver's leave (System Configuration's leave over the duel) stops watching.
            watched.leave()
            assertTrue("stopWatching" in tournament.calls)
            // Off the TOURNAMENT page (or not watching) there is no duel.
            assertFalse(duel.shows("MENU", tournament.state.value, tournament.match.value))
            assertFalse(duel.shows(TOURNAMENT_PAGE, TournamentUiState(), TourneyMatchView()))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun theTournamentDuelHeaderIsTheModes() {
        val source = FakeDuelSource()
        val published = mutableListOf<CocosReplayState>()
        session(source, published).update(0)
        // No DuelUi yet (before the first message): the countdown-less duel still draws with the mode's header.
        assertEquals(MainMenu.Screen.TOURNAMENT.header, published.last().header)
    }

    private object ArenaOnly : CocosArenaDriver {
        override fun cast(cardId: String) = Unit
        override fun aim(cardId: String, progress: Float) = Unit
        override fun endAim() = Unit
        override fun leave() = Unit
    }

    private class FakeSink : CocosLiveSink {
        var started: CocosArenaDriver? = null
        var stopped: CocosArenaDriver? = null
        val published = mutableListOf<CocosReplayState>()
        override fun startLive(driver: CocosArenaDriver) { started = driver }
        val sources = mutableListOf<Long>()
        val fromUpdates = mutableListOf<Boolean>()
        override fun publishLiveState(state: CocosReplayState, sourceNanos: Long, fromUpdate: Boolean) {
            published += state; sources += sourceNanos; fromUpdates += fromUpdate
        }
        override fun stopLive(driver: CocosArenaDriver) { stopped = driver }
    }
}

/**
 * A live 2v2 match on a real [TourneyMatchClientCore] (android/core, the rules the match client runs): me in slot 0, my
 * partner in 1, the other team in 2 and 3. [source] passes through to the core as `TourneyMatchClient` does.
 */
internal class CoreMatch(balance: Balance) {
    private val sent = mutableListOf<Envelope>()
    val core = TourneyMatchClientCore(send = { e, _ -> sent += e }, now = { 10_000L }, log = {}, protocolVersion = 12)
    val casts: List<TourneyCast> get() = sent.mapNotNull { it.tourney_cast }
    val aims: List<TourneyAim> get() = sent.mapNotNull { it.tourney_aim }
    val source: DuelSource = object : DuelSource {
        override val duel = MutableStateFlow(DuelUi())
        override val playerNameState: StateFlow<String?> = MutableStateFlow("Vex")
        override val balance: Balance = balance
        override fun incomingWarning(): CardDef? = null
        override fun cast(cardWireId: Int) { core.cast(cardWireId) }
        override fun aim(cardWireId: Int, progress: Float) = core.aim(cardWireId, progress)
        override fun endAim() = core.endAim()
        override fun canTarget(cardWireId: Int, slot: Int) = core.canTarget(cardWireId, slot)
        override fun castAt(cardWireId: Int, slot: Int) { core.cast(cardWireId, slot) }
        override fun aimAt(cardWireId: Int, slot: Int?, progress: Float) =
            core.aim(cardWireId, slot?.takeIf { canTarget(cardWireId, it) }, progress)
    }

    init {
        core.targets = SharedTourneyTargets(balance)
        val ids = (0 until 4).map { byteArrayOf(it.toByte(), 9).toByteString() }
        core.start("t1", "r1m0", ids[0], "hero-1", ByteString.EMPTY, botMode = false)
        core.receive(Envelope(tourney_welcome = TourneyWelcome(role = TourneyRole.TOURNEY_ROLE_FIGHTER, slot = 0, match_id = "r1m0",
            team = 0)), live = false)
        for (phase in listOf(TourneyPhase.TOURNEY_PHASE_CALLED, TourneyPhase.TOURNEY_PHASE_LIVE)) {
            core.receive(Envelope(tourney_match = TourneyMatch(match_id = "r1m0", phase = phase, stage_id = "lava_bridge",
                ms_left = 100_000, seats = ids.mapIndexed { i, p ->
                    TourneySeat(slot = i, player_id = p, hero_class = "cleric", ready = true, team = i / 2)
                })), live = false)
        }
        state()
    }

    /** Every hero's state: 300 HP unless [hp], [ko] knocked out. */
    fun state(hp: Map<Int, Int> = emptyMap(), ko: Set<Int> = emptySet()) = core.receive(Envelope(tourney_state = TourneyState(
        match_id = "r1m0", ms_left = 100_000, heroes = (0 until 4).map { s ->
            TourneyHeroState(slot = s, hp = if (s in ko) 0 else hp[s] ?: 300, max_hp = 300, weakness = "fire", knocked_out = s in ko)
        })), live = true)
}

/**
 * A [DuelSource] with no match client: [duel] is set by the test; [power] is `powerMilliAt`; [targetRule] is `canTarget`;
 * [balance] the match's numbers (fold-in 4: a 2v2 match plays `Balance.forTwoVTwo()`).
 */
internal class FakeDuelSource(
    private val refills: Boolean = false,
    override val balance: Balance = Balance.default,
) : DuelSource {
    override val duel = MutableStateFlow(DuelUi())
    override val playerNameState: StateFlow<String?> = MutableStateFlow("Rook")
    var power: (Long) -> Int? = { null }
    var targetRule: (Int, Int) -> Boolean = { _, _ -> false }
    /** Task 7: the match client core's `fxHits` (newest last). */
    var hits: List<TourneyWatchHit> = emptyList()
    override val fxHits: List<TourneyWatchHit> get() = hits
    /** Task 7 fix 1: the core's last feedback on my own cast. */
    var feedback: TourneyClientFeedback? = null
    override val castFeedback: TourneyClientFeedback? get() = feedback
    val casts = mutableListOf<Int>()
    override fun incomingWarning(): CardDef? = null
    override fun cast(cardWireId: Int) { casts += cardWireId }
    override fun aim(cardWireId: Int, progress: Float) = Unit
    override fun endAim() = Unit
    override fun canTarget(cardWireId: Int, slot: Int): Boolean = targetRule(cardWireId, slot)
    override val refillsPowerLocally: Boolean get() = refills
    override fun powerMilliAt(nowMs: Long): Int? = power(nowMs)
}
