package com.ditto.runeraid.bot

import com.ditto.runeraid.proto.CastOutcome
import com.ditto.runeraid.proto.CastResult
import com.ditto.runeraid.proto.CatchKind
import com.ditto.runeraid.proto.CatchPrompt
import com.ditto.runeraid.proto.Envelope
import com.ditto.runeraid.proto.HeroClass
import com.ditto.runeraid.proto.HeroLife
import com.ditto.runeraid.proto.HeroResult
import com.ditto.runeraid.proto.HeroState
import com.ditto.runeraid.proto.JoinRefusal
import com.ditto.runeraid.proto.LootDrop
import com.ditto.runeraid.proto.JoinRefused
import com.ditto.runeraid.proto.MonsterState
import com.ditto.runeraid.proto.Phase
import com.ditto.runeraid.proto.PhaseChange
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.proto.Welcome
import com.ditto.runeraid.rules.Balance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BotPlayerTest {
    private val b = Balance.default
    private val hand = listOf("cleave", "shatter_strike", "flame_brand", "taunt").map { b.card(it).wireId }

    private fun bytes(e: Envelope) = Envelope.ADAPTER.encode(e)
    private val welcome = bytes(Envelope(slot = 0, welcome = Welcome(slot = 0, player_count = 1)))
    private fun phase(p: Phase) = bytes(Envelope(phase = PhaseChange(phase = p)))
    private val room = phase(Phase.PHASE_ROOM)

    /** The host's State counter: each State gets the next tick, as `TableHost` does. */
    private var tick = 0
    private fun state(power: Int = 10, life: HeroLife = HeroLife.HERO_LIFE_UP, tick: Int = ++this.tick) = bytes(Envelope(slot = 0, state = State(
        tick = tick,
        monsters = listOf(MonsterState(id = 301, hp_pct = 100)),
        heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = 140, max_hp = 140, life = life)),
        your_power_tenths = power * 10,
        hand = hand,
    )))

    private class Out(val atMs: Long, val topic: BotTopic, val envelope: Envelope)

    /** Runs [bot] at 20 Hz from [fromMs] to [toMs], feeding a State every 100 ms; [at] injects messages. */
    private fun run(bot: BotPlayer, fromMs: Long, toMs: Long, stateBytes: () -> ByteArray = { state() },
                    at: (Long) -> List<ByteArray> = { emptyList() }): List<Out> {
        val out = mutableListOf<Out>()
        var t = fromMs
        while (t <= toMs) {
            at(t).forEach { bot.onMessage(it, t) }
            if (t % 100 == 0L) bot.onMessage(stateBytes(), t)
            bot.tick(t).forEach { out += Out(t, it.topic, Envelope.ADAPTER.decode(it.bytes)) }
            t += 50
        }
        return out
    }

    private fun bot(skill: BotSkill = BotSkill.GOOD, seed: Long = 3) = BotPlayer(b, skill, "warrior", seed)
    private fun casts(out: List<Out>) = out.filter { it.envelope.cast != null }

    private fun seated(bot: BotPlayer) { bot.onMessage(welcome, 0); bot.onMessage(room, 0) }

    @Test fun ignoresStateBeforeWelcome() {
        val bot = bot()
        assertTrue(run(bot, 0, 3000).isEmpty())
    }

    @Test fun castsOnlyAfterTheReactionTime() {
        repeat(10) { seed ->
            val bot = bot(seed = seed.toLong())
            seated(bot)
            val first = casts(run(bot, 0, 4000)).firstOrNull()
            assertNotNull(first, "seed $seed never cast")
            assertTrue(first.atMs >= 500, "seed $seed cast at ${first.atMs}")
            assertTrue(first.atMs <= 900 + 120 + 600 + 100, "seed $seed cast late at ${first.atMs}")
        }
    }

    @Test fun sendsAimDuringTheDragThenOneCast() {
        val bot = bot()
        seated(bot)
        val out = run(bot, 0, 1800)
        val cast = casts(out).single()
        val aims = out.filter { it.atMs < cast.atMs && it.envelope.aim != null }
        assertTrue(aims.size >= 3, "only ${aims.size} aims before the cast")
        assertTrue(aims.all { it.topic == BotTopic.LIVE && it.envelope.aim!!.card_id == cast.envelope.cast!!.card_id })
        assertEquals(BotTopic.CTRL, cast.topic)
        // The drag ends with a "stopped" aim.
        assertTrue(out.any { it.atMs >= cast.atMs && it.envelope.aim?.card_id == 0 })
    }

    @Test fun aimCoordinatesRetainTheWirePrecisionOfThePhoneDrag() {
        // A fused multiply-add changes some coordinates by one ULP on ARM. A replay
        // must encode the same protobuf floats regardless of the bot's CPU.
        repeat(12) { seed ->
            val bot = bot(seed = seed.toLong())
            seated(bot)
            val out = run(bot, 0, 2200)
            val drag = bot.gestures.first { it.kind == BotGesture.Kind.CARD }
            val startX = (hand.indexOf(drag.wireId) + 0.5f) / hand.size
            for (packet in out) {
                val aim = packet.envelope.aim ?: continue
                if (aim.card_id == 0 || packet.atMs !in drag.pressMs until drag.releaseMs) continue
                val t = (packet.atMs - drag.pressMs).toFloat() / (drag.releaseMs - drag.pressMs)
                val expectedX = (startX + (0.5f - startX) * t + BotPlayer.wobble(drag.wobbleSeed, t)).coerceIn(0f, 1f)
                val expectedY = 0.9f + (0.25f - 0.9f) * t
                assertEquals(expectedX.toBits(), aim.x.toBits())
                assertEquals(expectedY.toBits(), aim.y.toBits())
            }
        }
    }

    @Test fun waitsForCastResultBeforeTheNextMove() {
        val bot = bot()
        seated(bot)
        val first = casts(run(bot, 0, 2000)).first()
        val t0 = (first.atMs / 50 + 1) * 50
        // No answer yet: nothing new within the in-flight time.
        assertTrue(casts(run(bot, t0, first.atMs + 550)).isEmpty())
        // With an answer (and a fresh State) the next move goes.
        val bot3 = bot()
        seated(bot3)
        val c3 = casts(run(bot3, 0, 2000)).first()
        val s3 = (c3.atMs / 50 + 1) * 50
        val answer = bytes(Envelope(cast_result = CastResult(cast_id = c3.envelope.cast!!.cast_id, outcome = CastOutcome.CAST_OUTCOME_OK)))
        val after = casts(run(bot3, s3, s3 + 3000, at = { if (it == s3) listOf(answer) else emptyList() }))
        assertTrue(after.isNotEmpty(), "no cast after the answer")
    }

    @Test fun aStaleStateAfterTheCastResultDoesNotLetItCastAgain() {
        val bot = bot()
        seated(bot)
        val first = casts(run(bot, 0, 2000)).first()
        val start = (first.atMs / 50 + 1) * 50
        val staleTick = tick // a State the host built before it applied the cast, arriving after the CastResult
        val answer = bytes(Envelope(cast_result = CastResult(cast_id = first.envelope.cast!!.cast_id, outcome = CastOutcome.CAST_OUTCOME_OK)))
        val stale = casts(run(bot, start, start + 2500, stateBytes = { state(tick = staleTick) },
            at = { if (it == start) listOf(answer) else emptyList() }))
        assertTrue(stale.isEmpty(), "cast again from a stale State")
        // Fresh States: it plays on.
        assertTrue(casts(run(bot, start + 2550, start + 6000)).isNotEmpty(), "no cast after fresh States")
    }

    @Test fun aRestartedHostsLowTicksAreReadAfterItsWelcome() {
        val bot = bot()
        seated(bot)
        run(bot, 0, 1000, stateBytes = { state(life = HeroLife.HERO_LIFE_UNCONSCIOUS, tick = 500) }) // down: nothing to play
        // The host restarts: a new Welcome, and its States count from 1 again.
        tick = 0
        bot.onMessage(welcome, 1050)
        assertTrue(casts(run(bot, 1100, 5000)).isNotEmpty(), "ignored the new host's States")
    }

    @Test fun aCatchPromptInterruptsAMoveInProgress() {
        repeat(5) { seed ->
            val bot = bot(seed = seed.toLong())
            seated(bot)
            // The bot has just decided on a card (at t = 0) when the heal comes in.
            val prompt = bytes(Envelope(catch_prompt = CatchPrompt(catch_id = 4, kind = CatchKind.CATCH_KIND_HEAL, from_slot = 1, window_ms = 1500)))
            val out = run(bot, 0, 3000, at = { if (it == 100L) listOf(prompt) else emptyList() })
            val answer = out.firstOrNull { it.envelope.catch_result != null }
            assertNotNull(answer, "seed $seed never answered")
            assertTrue(answer.atMs < 1600, "seed $seed answered at ${answer.atMs}, after the window")
        }
    }

    @Test fun waitsForAFreshStateAfterGrabbingLoot() {
        val bot = bot()
        seated(bot)
        // A Treasure room's results, one potion on the floor: the bot taps it once, then waits for a State that shows the grab.
        val loot = { t: Int -> bytes(Envelope(slot = 0, state = State(tick = t,
            monsters = listOf(MonsterState(id = 301, hp_pct = 100)),
            heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = 140, max_hp = 140, life = HeroLife.HERO_LIFE_UP)),
            your_power_tenths = 0, hand = hand, loot = listOf(LootDrop(loot_id = 9, item_id = 601))))) }
        val staleTick = 7
        // The stale State keeps showing the potion.
        val out = run(bot, 0, 4000, stateBytes = { loot(staleTick) }) { t -> if (t == 0L) listOf(results(0)) else emptyList() }
        assertEquals(1, out.count { it.envelope.item_claim != null }, "tapped the same potion twice")
    }

    @Test fun answersACatchPromptInsideItsWindow() {
        val bot = bot()
        seated(bot)
        val prompt = bytes(Envelope(catch_prompt = CatchPrompt(catch_id = 9, kind = CatchKind.CATCH_KIND_HEAL, from_slot = 1, window_ms = 1500)))
        val out = run(bot, 0, 2000, stateBytes = { state(power = 0) }, at = { if (it == 100L) listOf(prompt) else emptyList() })
        val answer = out.single { it.envelope.catch_result != null }
        assertEquals(9, answer.envelope.catch_result!!.catch_id)
        assertTrue(answer.atMs in 100..1600, "answered at ${answer.atMs}")
        assertEquals(BotTopic.CTRL, answer.topic)
    }

    @Test fun resetsOnLobbyAndResults() {
        for (p in listOf(Phase.PHASE_LOBBY, Phase.PHASE_RESULTS)) {
            val bot = bot()
            seated(bot)
            // Mid-drag, the raid ends: no cast follows, and the aim stops.
            val out = run(bot, 0, 4000, at = { if (it == 600L) listOf(phase(p)) else emptyList() })
            assertTrue(casts(out).none { it.atMs >= 600 }, "cast after $p")
            assertTrue(bot.gestures.none { it.releaseMs > 600 }, "gesture kept after $p")
            // The next raid: it plays again.
            assertTrue(casts(run(bot, 4050, 7000, at = { if (it == 4050L) listOf(room) else emptyList() })).isNotEmpty(), "no cast in the next raid after $p")
        }
    }

    @Test fun castsNothingAfterJoinRefused() {
        val bot = bot()
        bot.onMessage(bytes(Envelope(join_refused = JoinRefused(reason = JoinRefusal.JOIN_REFUSAL_RAID_IN_PROGRESS))), 0)
        bot.onMessage(room, 0)
        assertTrue(casts(run(bot, 0, 3000)).isEmpty())
    }

    @Test fun castsNothingWhileDown() {
        val bot = bot()
        seated(bot)
        assertTrue(run(bot, 0, 3000, stateBytes = { state(life = HeroLife.HERO_LIFE_UNCONSCIOUS) }).isEmpty())
    }

    @Test fun gestureMatchesTheCastTarget() {
        val bot = bot()
        seated(bot)
        val cast = casts(run(bot, 0, 2000)).first().envelope.cast!!
        val g = bot.gestures.last { it.kind == BotGesture.Kind.CARD }
        assertEquals(cast.card_id, g.wireId)
        assertEquals(cast.target?.monster_index, g.targetMonster)
        assertTrue(g.startMs < g.pressMs && g.pressMs < g.releaseMs)
    }

    @Test fun readsTelegraphsFromState() {
        val shieldHand = listOf("cleave", "shield_wall", "flame_brand", "taunt").map { b.card(it).wireId }
        val charge = b.abilities.first { it.id == "charge" }.wireId
        var shields = 0
        repeat(10) { seed ->
            val bot = bot(skill = BotSkill.EXPERT, seed = seed.toLong())
            seated(bot)
            // A charge aimed at slot 0 (ability_target = slot + 1), 3 s from landing at t = 0.
            val out = run(bot, 0, 2500, stateBytes = { bytes(Envelope(slot = 0, state = State(tick = ++tick,
                monsters = listOf(MonsterState(id = 301, hp_pct = 100, ability = charge, ability_ms = 3000, ability_windup_ms = 3000, ability_target = 1)),
                heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = 140, max_hp = 140, life = HeroLife.HERO_LIFE_UP)),
                your_power_tenths = 100, hand = shieldHand, interrupt_ready = true))) })
            if (casts(out).firstOrNull()?.envelope?.cast?.card_id == b.card("shield_wall").wireId) shields++
        }
        assertTrue(shields >= 9, "shielded the charge in only $shields of 10")
    }

    @Test fun expectsTheChargeDamageForTheTablesDifficulty() {
        // Easy: Charge × Easy's damage %; enraged, × the enrage % too. A warrior with just more HP than the
        // calm hit interrupts only the enraged one.
        val chargeDef = b.abilities.first { it.id == "charge" }
        val easy = b.difficulties.getValue(com.ditto.runeraid.rules.Difficulty.EASY)
        val calmHit = chargeDef.damage * easy.damagePct / 100
        val angryHit = (chargeDef.damage.toLong() * easy.damagePct * easy.enrageDamagePct / 10_000).toInt()
        val hp = calmHit + 1
        assertTrue(hp < angryHit)
        val charge = chargeDef.wireId
        val noDefence = listOf("cleave", "shatter_strike", "flame_brand", "cleave").map { b.card(it).wireId }
        fun interrupts(enraged: Boolean): Boolean {
            val bot = bot(skill = BotSkill.EXPERT, seed = 5)
            bot.onMessage(welcome, 0)
            bot.onMessage(bytes(Envelope(phase = PhaseChange(phase = Phase.PHASE_ROOM, difficulty = com.ditto.runeraid.proto.Difficulty.DIFFICULTY_EASY))), 0)
            val out = run(bot, 0, 2500, stateBytes = { bytes(Envelope(slot = 0, state = State(tick = ++tick, enraged = enraged,
                monsters = listOf(MonsterState(id = 301, hp_pct = 100, ability = charge, ability_ms = 3000, ability_windup_ms = 3000, ability_target = 1)),
                heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = hp, max_hp = maxOf(hp, angryHit + 1), life = HeroLife.HERO_LIFE_UP)),
                your_power_tenths = 100, hand = noDefence, interrupt_ready = true))) })
            return casts(out).any { it.envelope.cast!!.card_id == b.raid.interruptWireId }
        }
        assertTrue(!interrupts(enraged = false), "interrupted a hit it survives")
        assertTrue(interrupts(enraged = true), "didn't interrupt a knockout hit")
    }

    @Test fun forgetsTheDifficultyAfterTheRaid() {
        // A signature at a full-HP teammate is worth an Interrupt only when it kills (Hard). After the raid
        // ends, a room with no difficulty doesn't keep Hard's lethal signatures.
        val molten = b.abilities.first { it.id == "molten_charge" }.wireId
        val noDefence = listOf("cleave", "shatter_strike", "flame_brand", "cleave").map { b.card(it).wireId }
        val st = { bytes(Envelope(slot = 0, state = State(tick = ++tick,
            monsters = listOf(MonsterState(id = 301, hp_pct = 100, ability = molten, ability_ms = 3000, ability_windup_ms = 3000, ability_target = 2)),
            heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = 140, max_hp = 140, life = HeroLife.HERO_LIFE_UP),
                HeroState(slot = 1, hero_class = HeroClass.HERO_CLASS_MAGE, hp = 300, max_hp = 300, life = HeroLife.HERO_LIFE_UP)),
            your_power_tenths = 100, hand = noDefence, interrupt_ready = true))) }
        fun interrupts(bot: BotPlayer) = casts(run(bot, 0, 2500, stateBytes = st)).any { it.envelope.cast!!.card_id == b.raid.interruptWireId }
        val hard = bytes(Envelope(phase = PhaseChange(phase = Phase.PHASE_ROOM, difficulty = com.ditto.runeraid.proto.Difficulty.DIFFICULTY_HARD)))
        val onHard = bot(skill = BotSkill.EXPERT, seed = 5).also { it.onMessage(welcome, 0); it.onMessage(hard, 0) }
        assertTrue(interrupts(onHard), "didn't interrupt a lethal signature on Hard")
        val after = bot(skill = BotSkill.EXPERT, seed = 5).also {
            it.onMessage(welcome, 0); it.onMessage(hard, 0); it.onMessage(phase(Phase.PHASE_RESULTS), 0); it.onMessage(room, 0)
        }
        assertTrue(!interrupts(after), "kept Hard's lethal signatures after the raid")
    }

    // ---- room results ----

    private fun results(room: Int, continued: Boolean = false, last: Boolean = false) = bytes(Envelope(room_results = RoomResults(
        room_index = room, heroes = listOf(HeroResult(slot = 0, continued = continued)), ready = if (continued) 1 else 0, needed = 1,
        ms_left = 10_000, last_room = last,
    )))
    private fun continues(out: List<Out>) = out.filter { it.envelope.continue_room != null }

    @Test fun continuesOnceAfterAHumanReadingTime() {
        for (skill in BotSkill.entries) repeat(5) { seed ->
            val def = skill.def(b)
            val bot = bot(skill, seed.toLong())
            seated(bot)
            // The host resends the results whenever readiness changes: still one CONTINUE.
            val out = run(bot, 0, 8_000) { t -> if (t == 0L || t == 1_000L || t == 2_000L) listOf(results(2)) else emptyList() }
            val c = continues(out)
            assertEquals(1, c.size, "$skill seed $seed: ${c.map { it.atMs }}")
            assertEquals(2, c.single().envelope.continue_room!!.room_index)
            assertEquals(BotTopic.CTRL, c.single().topic)
            val at = c.single().atMs
            assertTrue(at >= def.readMinMs && at <= def.readMaxMs + BotPlayer.TAP_MS + 50, "$skill seed $seed continued at $at")
        }
        assertTrue(BotSkill.entries.all { it.def(b).readMinMs >= 1_000 }, "bots read like humans, not instantly")
    }

    @Test fun continuesWhileDownToo() {
        val bot = bot()
        seated(bot)
        val out = run(bot, 0, 6_000, stateBytes = { state(life = HeroLife.HERO_LIFE_DEAD) }) { t -> if (t == 0L) listOf(results(0)) else emptyList() }
        assertEquals(1, continues(out).size)
    }

    @Test fun noContinueForTheBossRoomOrWhenTheHostAlreadyHasIt() {
        val boss = bot()
        seated(boss)
        assertTrue(continues(run(boss, 0, 6_000) { t -> if (t == 0L) listOf(results(4, last = true)) else emptyList() }).isEmpty())
        // A rejoin: the host replays results that already show this bot's CONTINUE.
        val back = bot()
        seated(back)
        assertTrue(continues(run(back, 0, 6_000) { t -> if (t == 0L) listOf(results(1, continued = true)) else emptyList() }).isEmpty())
    }

    @Test fun aNewRoomCancelsACONTINUENotSentYet() {
        val bot = bot()
        seated(bot)
        val next = bytes(Envelope(phase = PhaseChange(phase = Phase.PHASE_ROOM, room_index = 1)))
        val out = run(bot, 0, 6_000) { t -> when (t) { 0L -> listOf(results(0)); 200L -> listOf(next); else -> emptyList() } }
        assertTrue(continues(out).isEmpty(), "the host moved on: a CONTINUE now would be late")
    }

    @Test fun playsNothingBetweenRoomsButCONTINUEAndPlaysAgainInTheNextRoom() {
        for (skill in BotSkill.entries) {
            val bot = bot(skill, 5)
            seated(bot)
            val next = bytes(Envelope(phase = PhaseChange(phase = Phase.PHASE_ROOM, room_index = 1)))
            val out = run(bot, 0, 12_000) { t -> when (t) { 0L -> listOf(results(0)); 8_000L -> listOf(next); else -> emptyList() } }
            val during = out.filter { it.atMs < 8_000 }
            assertTrue(during.none { it.envelope.cast != null || it.envelope.item_claim != null || (it.envelope.aim?.card_id ?: 0) != 0 },
                "$skill acted between rooms: ${during.map { it.envelope }}")
            assertEquals(1, continues(during).size, "$skill")
            assertTrue(casts(out.filter { it.atMs >= 8_000 }).isNotEmpty(), "$skill plays again in the next room")
        }
    }

    /** A cleared Treasure room's State: no monsters left, [loot] on the floor (ids from 20), [belt] potions in the belt. */
    private fun treasureState(loot: Int, claimed: Set<Int> = emptySet(), belt: Int = 0) = bytes(Envelope(slot = 0, state = State(
        tick = ++tick,
        monsters = listOf(MonsterState(id = 301, hp_pct = 0)),
        heroes = listOf(HeroState(slot = 0, hero_class = HeroClass.HERO_CLASS_WARRIOR, hp = 140, max_hp = 140, life = HeroLife.HERO_LIFE_UP)),
        your_power_tenths = 100, hand = hand, belt = List(belt) { 601 },
        loot = List(loot) { LootDrop(loot_id = 20 + it, item_id = 601, claimed = (20 + it) in claimed) },
    )))

    @Test fun grabsTreasureOnTheResultsScreenBeforeCONTINUE() {
        for (skill in listOf(BotSkill.CASUAL, BotSkill.GOOD, BotSkill.EXPERT)) repeat(3) { seed ->
            assertTrue(skill.def(b).grabsLoot)
            val bot = bot(skill, seed.toLong())
            seated(bot)
            // The host marks each claimed potion in the next States, and the belt fills.
            val claimed = mutableSetOf<Int>()
            val out = mutableListOf<Out>()
            var t = 0L
            bot.onMessage(results(0), 0)
            while (t <= 15_000) {
                if (t % 100 == 0L) bot.onMessage(treasureState(10, claimed, claimed.size), t)
                bot.tick(t).forEach { o ->
                    val e = Envelope.ADAPTER.decode(o.bytes)
                    out += Out(t, o.topic, e)
                    e.item_claim?.let { if (claimed.size < b.raid.beltSlots) claimed += it.item_id }
                }
                t += 50
            }
            val grabs = out.filter { it.envelope.item_claim != null }
            assertEquals(b.raid.beltSlots, grabs.size, "$skill seed $seed: grabs ${grabs.map { it.envelope.item_claim!!.item_id }}")
            assertEquals(grabs.size, grabs.map { it.envelope.item_claim!!.item_id }.toSet().size, "the same potion twice")
            val c = continues(out).single()
            assertTrue(grabs.all { it.atMs < c.atMs }, "$skill seed $seed: CONTINUE before the last grab")
            assertTrue(casts(out).isEmpty(), "no casts between rooms")
        }
    }

    @Test fun stillContinuesWhenItsGrabsAreNeverConfirmed() {
        for (skill in listOf(BotSkill.CASUAL, BotSkill.GOOD, BotSkill.EXPERT)) repeat(3) { seed ->
            val bot = bot(skill, seed.toLong())
            seated(bot)
            // The host refuses every grab (or its States never show them): the potions stay on the floor, the belt empty.
            val out = run(bot, 0, 20_000, stateBytes = { treasureState(10) }) { t -> if (t == 0L) listOf(results(0)) else emptyList() }
            val c = continues(out)
            assertEquals(1, c.size, "$skill seed $seed never continued")
            val cap = skill.def(b).readMaxMs + BotPlayer.TREASURE_HOLD_MS + BotPlayer.TAP_MS + 100
            assertTrue(c.single().atMs <= cap, "$skill seed $seed continued at ${c.single().atMs}, cap $cap")
            assertTrue(out.none { it.envelope.item_claim != null && it.atMs > c.single().atMs }, "grabbed after CONTINUE")
        }
    }

    @Test fun mashersLeaveTheTreasureAndContinue() {
        val bot = bot(BotSkill.MASHER)
        seated(bot)
        val out = run(bot, 0, 6_000, stateBytes = { treasureState(10) }) { t -> if (t == 0L) listOf(results(0)) else emptyList() }
        assertTrue(out.none { it.envelope.item_claim != null })
        assertEquals(1, continues(out).size)
    }

    @Test fun answersAHealCatchInFlightBetweenRooms() {
        val bot = bot(BotSkill.EXPERT)
        seated(bot)
        val prompt = bytes(Envelope(catch_prompt = CatchPrompt(catch_id = 9, kind = CatchKind.CATCH_KIND_HEAL, window_ms = 1500)))
        val out = run(bot, 0, 3_000) { t -> when (t) { 0L -> listOf(results(0)); 50L -> listOf(prompt); else -> emptyList() } }
        assertEquals(9, out.mapNotNull { it.envelope.catch_result }.single().catch_id)
    }

    @Test fun lateResultsForARoomAlreadyOverAreIgnored() {
        val bot = bot()
        seated(bot)
        val next = bytes(Envelope(phase = PhaseChange(phase = Phase.PHASE_ROOM, room_index = 1)))
        // The next room's PhaseChange overtakes a last readiness update for room 0.
        val out = run(bot, 0, 6_000) { t -> when (t) { 0L -> listOf(results(0)); 3_900L -> listOf(next); 4_000L -> listOf(results(0)); else -> emptyList() } }
        assertTrue(casts(out.filter { it.atMs > 4_000 }).isNotEmpty(), "the bot keeps playing room 1")
    }
}
