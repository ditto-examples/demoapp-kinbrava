package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Telegraphed monster abilities (charge, slam, boss signatures) and the once-per-run Interrupt.
 * The fixture pins Normal's ability timing (first ability at 10 s, then 10 s × the bracket's % after
 * the last one ended: 1 hero 160 %, 2 heroes 140 %; a 2.5 s wind-up; at least 4 s of quiet) so the times
 * below stay readable; damage % comes from balance.json.
 */
class AbilityTest {
    private val b = Balance.default.let { d ->
        val pinnedPct = mapOf(1 to 160, 2 to 140)
        d.copy(
            difficulties = d.difficulties + (Difficulty.NORMAL to d.difficulties.getValue(Difficulty.NORMAL).copy(abilityEveryMs = 10_000, firstAbilityMs = 10_000, windupMs = 2_500, minQuietMs = 4_000)),
            scaling = d.scaling.copy(brackets = d.scaling.brackets.map { it.copy(abilityEveryPct = pinnedPct[it.players] ?: it.abilityEveryPct) }),
        )
    }
    private val normal = b.difficulties.getValue(Difficulty.NORMAL)
    private val interrupt = b.raid.interruptWireId
    private val charge = b.abilities.first { it.id == "charge" }
    private val slam = b.abilities.first { it.id == "slam" }

    /**
     * Ordinary attacks never land (and do nothing if they did), so only abilities hurt. The warrior's
     * hand opens with Guard Ally, Taunt and Shield Wall.
     */
    private val calm = b.copy(
        monsters = b.monsters.map { it.copy(damage = 0) },
        scaling = b.scaling.copy(brackets = b.scaling.brackets.map { it.copy(attackEveryMinMs = 10_000_000, attackEveryMaxMs = 10_000_000) }),
        classes = b.classes.map {
            if (it.id == "warrior") it.copy(deck = listOf("guard_ally", "taunt", "shield_wall", "cleave", "shatter_strike", "flame_brand")) else it
        },
    )

    /** Elites use only [ids]. */
    private fun elitesUse(vararg ids: String, balance: Balance = calm) =
        balance.copy(monsters = balance.monsters.map { if (it.tier == MonsterTier.ELITE) it.copy(abilities = ids.toList()) else it })

    /** Heroes that never fall. */
    private fun Balance.sturdy() = copy(classes = classes.map { it.copy(raidHp = 100_000) })

    private fun wire(id: String) = b.card(id).wireId

    private fun room(
        vararg players: Pair<String, String>,
        balance: Balance = elitesUse("charge"),
        kind: RoomKind? = RoomKind.ELITE,
        difficulty: Difficulty = Difficulty.NORMAL,
        seed: Long = 1,
    ): RaidRoom = RaidRoom(balance, seed).apply {
        this.difficulty = difficulty
        players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
        startRoom(0, kind)
    }

    private fun RaidRoom.me(id: String, now: Long) = view(now).players.first { it.id == id }

    /** Ticks every [step] ms over [from]..[to] and returns each event with the time it happened. */
    private fun RaidRoom.run(from: Long, to: Long, step: Long = 50): List<Pair<Long, RaidEvent>> {
        val out = mutableListOf<Pair<Long, RaidEvent>>()
        var t = from
        while (t <= to) {
            tick(t)
            drainEvents().forEach { out += t to it }
            t += step
        }
        return out
    }

    private fun List<Pair<Long, RaidEvent>>.telegraphs() = mapNotNull { (t, e) -> (e as? RaidEvent.AbilityTelegraph)?.let { t to it.telegraph } }
    private fun List<Pair<Long, RaidEvent>>.landings() = mapNotNull { (t, e) -> (e as? RaidEvent.AbilityLanded)?.let { t to it } }

    /** Ticks up to the first telegraph and returns it. */
    private fun RaidRoom.firstTelegraph(from: Long = 0, to: Long = 60_000): Telegraph {
        var t = from
        while (t <= to) {
            tick(t)
            drainEvents().filterIsInstance<RaidEvent.AbilityTelegraph>().firstOrNull()?.let { return it.telegraph }
            t += 50
        }
        throw AssertionError("no telegraph by $to")
    }

    /** Clears rooms until the boss room; returns its start time. */
    private fun RaidRoom.walkToBoss(): Long {
        var now = 0L
        while (view(now).kind != RoomKind.BOSS) {
            now += 1_000
            clearRoomForTest(now)
            now += b.raid.resultsTimeoutMs
            assertTrue(tick(now))
        }
        drainEvents()
        return now
    }

    @Test
    fun countersReadAsThePhonesShowThem() {
        assertEquals("SHIELD · DODGE · GUARD · TAUNT · FREEZE · INTERRUPT", AbilityText.counters(charge))
        assertEquals("SHIELD · DODGE · FREEZE · INTERRUPT", AbilityText.counters(slam))
    }

    @Test
    fun anEliteTelegraphsAfterTheFirstDelayThenOnItsTimer() {
        val r = room("w" to "warrior", balance = elitesUse("charge").sturdy())
        assertTrue(r.run(0, 9_950).telegraphs().isEmpty())
        val first = r.run(10_000, 10_000).telegraphs().single().second
        assertEquals(Telegraph(0, charge.wireId, "w", 10_000, 10_000 + normal.windupMs), first)
        val m = r.view(11_000).monsters[0]
        assertEquals(first, m.telegraph)
        assertEquals(1_500, m.telegraph!!.msLeft(11_000))
        assertTrue(r.view(11_000).players.single().interruptReady)
        // Lands after the wind-up, then the next one comes on the timer: 10 s × 160 % for one hero, from the landing.
        val landed = r.run(10_050, 28_450)
        assertEquals(listOf(12_500L), landed.landings().map { it.first })
        assertTrue(landed.telegraphs().isEmpty())
        assertNull(r.view(13_000).monsters[0].telegraph)
        val second = r.run(28_500, 28_500).telegraphs().single().second
        assertEquals(28_500, second.startMs)
    }

    @Test
    fun theNextAbilityIsTimedFromTheLandingNotTheWindupStart() {
        val r = room("w" to "warrior", balance = elitesUse("charge").sturdy())
        val first = r.firstTelegraph() // 10 000, lands at 12 500
        val events = r.run(first.startMs + 50, 28_450)
        assertEquals(listOf(12_500L), events.landings().map { it.first })
        assertTrue(events.telegraphs().isEmpty(), "16 s (10 s × 160 %) count from the landing, not the wind-up's start")
        assertEquals(28_500, r.firstTelegraph(from = 28_500).startMs)
    }

    @Test
    fun anInterruptedOrFrozenAbilityRestartsTheTimerWhenItEnds() {
        // Interrupted at 11 s: the next one is 16 s later.
        val i = room("w" to "warrior", balance = elitesUse("charge").sturdy())
        i.firstTelegraph()
        assertEquals(CastStatus.OK, i.cast("w", interrupt, 11_000).status)
        assertTrue(i.run(11_000, 26_950).telegraphs().isEmpty())
        assertEquals(27_000, i.firstTelegraph(from = 27_000).startMs)
        // Frozen for 2 s mid-wind-up: it lands at 14 500, so the next one starts at 30 500.
        val f = room("m" to "mage", balance = elitesUse("charge").sturdy())
        f.firstTelegraph()
        f.tick(11_000)
        assertTrue(f.cast("m", wire("frost_lance"), 11_000, monsterIndex = 0).froze)
        val events = f.run(11_050, 30_450)
        assertEquals(listOf(14_500L), events.landings().map { it.first })
        assertTrue(events.telegraphs().isEmpty())
        assertEquals(30_500, f.firstTelegraph(from = 30_500).startMs)
    }

    @Test
    fun everyTelegraphIsFollowedBySeveralSecondsOfQuiet() {
        // The shipped balance: every difficulty and party size, an elite room, no ordinary attacks, heroes that never fall.
        val shipped = Balance.default.let { d ->
            d.copy(
                monsters = d.monsters.map { it.copy(damage = 0) },
                classes = d.classes.map { it.copy(raidHp = 100_000) },
            )
        }
        val all = listOf("w" to "warrior", "m" to "mage", "c" to "cleric", "r" to "rogue")
        for (d in Difficulty.entries) for (n in 1..4) {
            val r = room(*all.take(n).toTypedArray(), balance = shipped, difficulty = d)
            val events = r.run(0, 120_000)
            val starts = events.telegraphs().map { it.first }
            val ends = events.landings().map { it.first }
            assertTrue(starts.size >= 3, "$d × $n: $starts")
            val profile = shipped.difficulties.getValue(d)
            assertTrue(profile.minQuietMs >= QUIET_MS, "$d minQuietMs ${profile.minQuietMs}")
            starts.drop(1).forEachIndexed { k, next ->
                val quiet = next - ends[k]
                assertTrue(quiet >= profile.minQuietMs, "$d × $n heroes: only $quiet ms between telegraphs (starts $starts, ends $ends)")
            }
        }
    }

    @Test
    fun aChargeHitsItsTargetWhenItLands() {
        val r = room("w" to "warrior", "m" to "mage", balance = elitesUse("charge").sturdy())
        val t = r.firstTelegraph()
        val target = assertNotNull(t.targetId)
        assertTrue(r.run(t.startMs + 50, t.landsAtMs - 50).landings().isEmpty())
        val landed = r.run(t.landsAtMs, t.landsAtMs).landings().single().second
        assertEquals(0, landed.monsterIndex)
        assertEquals(charge.wireId, landed.abilityWireId)
        val hit = landed.hits.single()
        val damage = charge.damage * normal.damagePct / 100 
        assertEquals(RaidEvent.MonsterAttack(0, target, damage, blocked = false, dodged = false, guardId = null, knockedDown = false), hit)
        val me = r.me(target, t.landsAtMs)
        assertEquals(me.maxHp - damage, me.hp)
        assertEquals(0, me.lastHitBy)
        val other = r.view(t.landsAtMs).players.first { it.id != target }
        assertEquals(other.maxHp, other.hp)
    }

    @Test
    fun aShieldOrDodgeAbsorbsTheCharge() {
        for ((cls, card) in listOf("warrior" to "shield_wall", "rogue" to "shadowstep")) {
            val r = room("p" to cls)
            val t = r.firstTelegraph()
            assertTrue(r.cast("p", wire(card), t.startMs + 500).ok)
            val hit = r.run(t.startMs + 500, t.landsAtMs).landings().single().second.hits.single()
            assertEquals(0, hit.damage)
            assertEquals(card == "shield_wall", hit.blocked, cls)
            assertEquals(card == "shadowstep", hit.dodged, cls)
            val me = r.me("p", t.landsAtMs)
            assertEquals(me.maxHp, me.hp)
            assertFalse(me.blocking || me.dodging, "the counter is used up")
        }
    }

    @Test
    fun aGuardTakesTheChargeAtHalf() {
        val r = room("a" to "warrior", "b" to "warrior")
        val t = r.firstTelegraph()
        val target = t.targetId!!
        val guard = if (target == "a") "b" else "a"
        assertTrue(r.cast(guard, wire("guard_ally"), t.startMs + 500, targetPlayerId = target).ok)
        val hit = r.run(t.startMs + 500, t.landsAtMs).landings().single().second.hits.single()
        val half = charge.damage * normal.damagePct / 100 * b.effects.guardDamagePct / 100
        assertEquals(guard, hit.guardId)
        assertEquals(half, hit.damage)
        assertEquals(r.me(target, t.landsAtMs).maxHp, r.me(target, t.landsAtMs).hp)
        assertEquals(r.me(guard, t.landsAtMs).maxHp - half, r.me(guard, t.landsAtMs).hp)
    }

    @Test
    fun aTauntDrawsTheCharge() {
        val r = room("a" to "warrior", "b" to "warrior")
        val t = r.firstTelegraph()
        val target = t.targetId!!
        val taunter = if (target == "a") "b" else "a"
        assertTrue(r.cast(taunter, wire("taunt"), t.startMs + 500).ok)
        val hit = r.run(t.startMs + 500, t.landsAtMs).landings().single().second.hits.single()
        assertEquals(taunter, hit.targetId)
        assertEquals(charge.damage * normal.damagePct / 100, hit.damage)
        assertEquals(r.me(target, t.landsAtMs).maxHp, r.me(target, t.landsAtMs).hp)
        assertFalse(r.me(taunter, t.landsAtMs).taunting, "a taunt draws one hit")
    }

    /**
     * Ordinary attacks every 400 ms for 1 damage (so several land during a wind-up), sturdy heroes, elites
     * with only the charge.
     */
    private val busy = elitesUse("charge", balance = calm.copy(
        monsters = calm.monsters.map { it.copy(damage = 1) },
        scaling = calm.scaling.copy(brackets = calm.scaling.brackets.map { it.copy(attackEveryMinMs = 400, attackEveryMaxMs = 400) }),
    )).sturdy()

    private fun List<Pair<Long, RaidEvent>>.attacks() = mapNotNull { (t, e) -> (e as? RaidEvent.MonsterAttack)?.let { t to it } }

    /** The first seed (of 40) whose first charge names [target]. */
    private fun chargeAt(target: String, vararg players: Pair<String, String>): Pair<RaidRoom, Telegraph> =
        (1L..40L).asSequence().map { seed ->
            val room = room(*players, balance = busy, seed = seed)
            room to room.firstTelegraph()
        }.first { it.second.targetId == target }

    @Test
    fun ordinaryAttacksPickAnotherHeroWhileAChargeWindsUpAtOne() {
        val (r, t) = chargeAt("w", "w" to "warrior", "m" to "mage")
        assertTrue(r.cast("w", wire("shield_wall"), t.startMs + 100).ok)
        val events = r.run(t.startMs + 100, t.landsAtMs)
        val during = events.attacks().filter { it.first < t.landsAtMs }.map { it.second }
        assertTrue(during.isNotEmpty(), "no ordinary attack during the wind-up")
        assertTrue(during.all { it.targetId == "m" }, "attacks leave the charge's hero alone: $during")
        assertTrue(events.landings().single().second.hits.single().blocked, "the shield is still up for the charge")
    }

    @Test
    fun aGuardOnTheChargeTargetIsStillThereForTheCharge() {
        // The warrior's hand opens with Guard Ally.
        val (r, t) = chargeAt("m", "w" to "warrior", "m" to "mage")
        assertTrue(r.cast("w", wire("guard_ally"), t.startMs + 100, targetPlayerId = "m").ok)
        val events = r.run(t.startMs + 100, t.landsAtMs)
        assertTrue(events.attacks().filter { it.first < t.landsAtMs }.none { it.second.targetId == "m" })
        assertEquals("w", events.landings().single().second.hits.single().guardId, "the guard takes the charge")
    }

    @Test
    fun aTaunterTakingTheChargeIsLeftAloneMeanwhile() {
        val (r, t) = chargeAt("a", "a" to "warrior", "b" to "warrior")
        assertTrue(r.cast("b", wire("taunt"), t.startMs + 100).ok)
        val events = r.run(t.startMs + 100, t.landsAtMs)
        val during = events.attacks().filter { it.first < t.landsAtMs }.map { it.second }
        assertTrue(during.isNotEmpty() && during.all { it.targetId == "a" }, "the taunter is kept for the charge: $during")
        assertEquals("b", events.landings().single().second.hits.single().targetId, "the taunt draws the charge")
    }

    @Test
    fun aLoneChargeTargetIsHitAndTheShieldIsUsedUpAsTheCardSays() {
        val r = room("w" to "warrior", balance = busy)
        val t = r.firstTelegraph()
        assertTrue(r.cast("w", wire("shield_wall"), t.startMs + 100).ok)
        val events = r.run(t.startMs + 100, t.landsAtMs)
        val first = events.attacks().first { it.first < t.landsAtMs }.second
        assertTrue(first.blocked, "Shield Wall blocks the next hit")
        assertFalse(events.landings().single().second.hits.single().blocked, "used up before the charge")
    }

    @Test
    fun withoutAChargeAnOrdinaryAttackStillUsesUpTheShield() {
        val r = room("w" to "warrior", balance = busy)
        assertTrue(r.cast("w", wire("shield_wall"), 100).ok)
        val first = r.run(100, 2_000).attacks().first().second
        assertTrue(first.blocked)
        assertFalse(r.me("w", 2_000).blocking)
    }

    @Test
    fun onlyAHardSignatureKnocksOutAFullHpHero() {
        // Every ability on every difficulty, calm and enraged, stays under the smallest hero's HP, except a
        // signature on a lethal difficulty (Hard). Checked on the shipped balance, not the fixture.
        val shipped = Balance.default
        val smallest = shipped.classes.minOf { it.raidHp }
        for ((d, profile) in shipped.difficulties) for (a in shipped.abilities) {
            if (a.signature && profile.lethalSignature) continue
            for (enraged in listOf(false, true)) {
                val hit = Abilities.damage(a, profile, enraged, smallest)
                assertTrue(hit < smallest, "$d ${a.id}${if (enraged) " enraged" else ""}: $hit ≥ $smallest HP")
            }
        }
    }

    @Test
    fun noOrdinaryAttackComesCloseToKnockingOutAFullHpHero() {
        // An ordinary attack has no warning, so no monster or boss on any difficulty, calm or enraged, may
        // take more than 80 % of the smallest hero's HP in one swing. Checked on the shipped balance.
        val shipped = Balance.default
        val smallest = shipped.classes.minOf { it.raidHp }
        val limit = smallest * 80 / 100
        for ((d, profile) in shipped.difficulties) for (m in shipped.monsters) for (enraged in listOf(false, true)) {
            val hit = Combat.attackDamage(m, profile, enraged)
            assertTrue(hit <= limit, "$d ${m.id}${if (enraged) " enraged" else ""}: $hit > $limit (80 % of $smallest HP)")
        }
    }

    @Test
    fun freezingPausesTheWindup() {
        val r = room("m" to "mage", balance = elitesUse("charge").sturdy())
        val t = r.firstTelegraph() // 10 000, lands at 12 500
        r.tick(11_000)
        val out = r.cast("m", wire("frost_lance"), 11_000, monsterIndex = 0) // frozen until 13 000
        assertTrue(out.froze)
        assertEquals(1_500, r.view(12_000).monsters[0].telegraph!!.msLeft(12_000), "the wind-up doesn't run while frozen")
        // 1.5 s were left when it froze; the freeze ends at 13 000, so it lands at 14 500.
        val landed = r.run(11_050, 16_000).landings()
        assertEquals(listOf(13_000L + 1_500), landed.map { it.first })
        assertEquals(t.monsterIndex, landed.single().second.monsterIndex)
    }

    @Test
    fun aSlamHitsEveryStandingHero() {
        val r = room("w" to "warrior", "m" to "mage", "r" to "rogue", "c" to "cleric", balance = elitesUse("slam"))
        r.knockOutForTest("m", 5_000)
        r.setAway("c", true, 5_000)
        val t = r.firstTelegraph(from = 5_000)
        assertNull(t.targetId, "a slam targets everyone")
        assertEquals(slam.wireId, t.abilityWireId)
        assertTrue(r.cast("r", wire("shadowstep"), t.startMs + 500).ok)
        val hits = r.run(t.startMs + 500, t.landsAtMs).landings().single().second.hits
        assertEquals(setOf("w", "r"), hits.map { it.targetId }.toSet())
        val damage = slam.damage * normal.damagePct / 100
        assertEquals(damage, hits.first { it.targetId == "w" }.damage)
        assertTrue(hits.first { it.targetId == "r" }.dodged)
        assertEquals(r.me("w", t.landsAtMs).maxHp - damage, r.me("w", t.landsAtMs).hp)
        assertEquals(r.me("c", t.landsAtMs).maxHp, r.me("c", t.landsAtMs).hp, "away heroes are protected")
    }

    @Test
    fun anInterruptCancelsItOncePerRun() {
        val r = room("w" to "warrior", balance = elitesUse("charge").sturdy())
        val t = r.firstTelegraph()
        val out = r.cast("w", interrupt, 11_000, monsterIndex = 3) // the index doesn't matter
        assertEquals(CastStatus.OK, out.status)
        assertEquals(interrupt, out.cardWireId)
        assertEquals(0, out.monsterIndex)
        assertEquals(listOf<RaidEvent>(RaidEvent.AbilityInterrupted(0, t.abilityWireId, "w")), r.drainEvents())
        assertNull(r.view(11_000).monsters[0].telegraph)
        assertFalse(r.me("w", 11_000).interruptReady)
        assertTrue(r.run(11_000, 26_950).landings().isEmpty(), "nothing lands")
        // The next one comes on the timer, counted from the Interrupt; the Interrupt is used up.
        val next = r.firstTelegraph(from = 27_000)
        assertEquals(27_000, next.startMs)
        assertEquals(CastStatus.INVALID, r.cast("w", interrupt, 27_000).status)
        assertEquals(1, r.run(27_000, next.landsAtMs).landings().size)
        // Back in the lobby, everyone has their Interrupt again.
        r.reset(40_000)
        assertTrue(r.me("w", 40_000).interruptReady)
    }

    @Test
    fun anInterruptWithNothingToStopIsNotUsedUp() {
        val r = room("w" to "warrior", "m" to "mage", balance = elitesUse("charge").sturdy())
        assertEquals(CastStatus.NO_TARGET, r.cast("w", interrupt, 5_000).status)
        assertTrue(r.me("w", 5_000).interruptReady)
        r.knockOutForTest("m", 6_000)
        val t = r.firstTelegraph(from = 6_000)
        // Down heroes can't interrupt, and that doesn't use it up either.
        assertEquals(CastStatus.KNOCKED_DOWN, r.cast("m", interrupt, t.startMs + 100).status)
        assertTrue(r.me("m", t.startMs + 100).interruptReady)
        assertNotNull(r.view(t.startMs + 100).monsters[0].telegraph)
        assertEquals(CastStatus.OK, r.cast("w", interrupt, t.startMs + 200).status)
    }

    @Test
    fun onHardTheSignatureIsLethalUnlessCountered() {
        val hard = b.difficulties.getValue(Difficulty.HARD)
        val molten = b.abilities.first { it.id == "molten_charge" }
        // Unprotected: knocked down (not killed) whatever the raw damage, and the revive window runs.
        val r = room("a" to "warrior", "b" to "warrior", kind = null, difficulty = Difficulty.HARD, balance = calm)
        val start = r.walkToBoss()
        assertEquals(335, r.view(start).monsters[0].wireId) // the Iron Tyrant
        val t = r.firstTelegraph(from = start)
        assertEquals(start + hard.firstAbilityMs, t.startMs)
        assertEquals(molten.wireId, t.abilityWireId, "the boss opens with its signature")
        val target = t.targetId!!
        val events = r.run(t.startMs + 50, t.landsAtMs)
        val hit = events.landings().single().second.hits.single()
        val warriorHp = b.heroClass("warrior").raidHp
        assertTrue(molten.damage * hard.damagePct / 100 < warriorHp, "lethal comes from max HP, not raw damage")
        assertEquals(warriorHp, hit.damage)
        assertTrue(hit.knockedDown)
        assertTrue(events.any { it.second == RaidEvent.HeroDown(target) })
        val me = r.me(target, t.landsAtMs)
        assertEquals(HeroLife.UNCONSCIOUS, me.life)
        assertEquals(b.raid.reviveWindowMs.getValue(Difficulty.HARD), me.downMs)

        // Countered: a shield absorbs it.
        val s = room("a" to "warrior", "b" to "warrior", kind = null, difficulty = Difficulty.HARD, balance = calm)
        val t2 = s.firstTelegraph(from = s.walkToBoss())
        assertTrue(s.cast(t2.targetId!!, wire("shield_wall"), t2.startMs + 100).ok)
        val blocked = s.run(t2.startMs + 100, t2.landsAtMs).landings().single().second.hits.single()
        assertTrue(blocked.blocked)
        assertEquals(HeroLife.UP, s.me(t2.targetId!!, t2.landsAtMs).life)
    }

    @Test
    fun onEasyTheSignatureIsNotLethal() {
        val easy = b.difficulties.getValue(Difficulty.EASY)
        val boneStorm = b.abilities.first { it.id == "blood_tithe" } // Count Vharos
        val r = room("w" to "warrior", kind = null, difficulty = Difficulty.EASY, balance = calm)
        val start = r.walkToBoss()
        val t = r.firstTelegraph(from = start)
        assertEquals(boneStorm.wireId, t.abilityWireId)
        assertNull(t.targetId)
        assertEquals(easy.windupMs, t.landsAtMs - t.startMs)
        val hit = r.run(t.startMs + 50, t.landsAtMs).landings().single().second.hits.single()
        val damage = boneStorm.damage * easy.damagePct / 100
        assertEquals(damage, hit.damage)
        assertFalse(hit.knockedDown)
        assertTrue(damage < b.heroClass("warrior").raidHp)
        assertEquals(b.heroClass("warrior").raidHp - damage, r.me("w", t.landsAtMs).hp)
    }

    @Test
    fun neverTwoTelegraphsAtOnce() {
        // Every monster has the charge; they all come due at 10 s.
        val all = calm.copy(monsters = calm.monsters.map { it.copy(abilities = listOf("charge")) }).sturdy()
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric", "r" to "rogue", balance = all, kind = RoomKind.NORMAL, seed = 3)
        assertTrue(r.view(0).monsters.size >= 2)
        var t = 0L
        val telegraphs = mutableListOf<Telegraph>()
        while (t <= 40_000) {
            r.tick(t)
            r.drainEvents().filterIsInstance<RaidEvent.AbilityTelegraph>().forEach { telegraphs += it.telegraph }
            assertTrue(r.view(t).monsters.count { it.telegraph != null } <= 1, "at $t")
            t += 50
        }
        // They queue rather than drop: each starts once the previous one has landed and the room's quiet gap is over.
        assertTrue(telegraphs.size >= 2)
        telegraphs.zipWithNext().forEach { (a, c) -> assertTrue(c.startMs >= a.landsAtMs + normal.minQuietMs, "$a then $c") }
        assertTrue(telegraphs.map { it.monsterIndex }.toSet().size >= 2, "more than one monster gets a turn")
    }

    @Test
    fun aMonsterDyingMidWindupStillLeavesTheRoomQuiet() {
        // Every monster has the charge and they all come due at 10 s. The first one to wind up dies halfway;
        // the next telegraph (another monster's, already due) waits out the room's quiet gap from the death.
        val all = calm.copy(monsters = calm.monsters.map { it.copy(abilities = listOf("charge")) }).sturdy()
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric", "r" to "rogue", balance = all, kind = RoomKind.NORMAL, seed = 3)
        assertTrue(r.view(0).monsters.size >= 2)
        val t = r.firstTelegraph()
        val killedAt = t.startMs + 1_000
        r.run(t.startMs + 50, killedAt - 50)
        r.setMonsterHpForTest(t.monsterIndex, 1)
        assertTrue(r.cast("w", wire("cleave"), killedAt, monsterIndex = t.monsterIndex).killed)
        val after = r.run(killedAt, killedAt + normal.minQuietMs + 1_000)
        assertTrue(after.landings().none { it.second.monsterIndex == t.monsterIndex }, "the dead monster's charge never lands")
        val next = after.telegraphs().first().second
        assertTrue(next.monsterIndex != t.monsterIndex, "another monster takes its turn: $next")
        assertTrue(next.startMs >= killedAt + normal.minQuietMs, "no telegraph before the quiet gap ends: killed at $killedAt, next $next")
        assertTrue(next.startMs <= killedAt + normal.minQuietMs + 100, "the waiting monster starts as soon as the gap ends: $next")
    }

    @Test
    fun theBossAlternatesSignatureAndPool() {
        val r = room("w" to "warrior", kind = null, balance = calm.sturdy())
        val start = r.walkToBoss()
        assertEquals(361, r.view(start).monsters[0].wireId) // Gorrax the Thunderjaw
        val crush = b.abilities.first { it.id == "thunder_rush" }.wireId
        val seen = r.run(start, start + 80_000).telegraphs().map { it.second.abilityWireId }
        assertTrue(seen.size >= 4, "$seen")
        seen.forEachIndexed { i, w ->
            if (i % 2 == 0) assertEquals(crush, w, "$seen") else assertTrue(w in setOf(charge.wireId, slam.wireId), "$seen")
        }
    }

    @Test
    fun aChargeFizzlesIfItsTargetGoesDownOrAway() {
        for (how in listOf("down", "away")) {
            val r = room("a" to "warrior", "b" to "warrior")
            val t = r.firstTelegraph()
            val target = t.targetId!!
            val other = if (target == "a") "b" else "a"
            if (how == "down") r.knockOutForTest(target, t.startMs + 500) else r.setAway(target, true, t.startMs + 500)
            val landed = r.run(t.startMs + 500, t.landsAtMs).landings().single().second
            assertTrue(landed.hits.isEmpty(), how)
            assertEquals(r.me(other, t.landsAtMs).maxHp, r.me(other, t.landsAtMs).hp, how)
        }
    }

    @Test
    fun aTelegraphEndsWithItsMonsterOrTheRoom() {
        // Its monster dies (grunts, with no abilities, fight on).
        val four = arrayOf("w" to "warrior", "m" to "mage", "c" to "cleric", "r" to "rogue")
        val dies = room(*four, seed = 2)
        assertTrue(dies.view(0).monsters.size >= 2)
        val t = dies.firstTelegraph()
        dies.setMonsterHpForTest(0, 1)
        assertTrue(dies.cast("w", wire("cleave"), t.startMs + 100, monsterIndex = 0).killed)
        assertNull(dies.view(t.startMs + 100).monsters[0].telegraph)
        val after = dies.run(t.startMs + 100, t.landsAtMs + 20_000)
        assertTrue(after.landings().isEmpty() && after.telegraphs().isEmpty())
        assertFalse(dies.view(t.landsAtMs).cleared)

        // The room is cleared.
        val cleared = room("w" to "warrior")
        val t2 = cleared.firstTelegraph()
        cleared.clearRoomForTest(t2.startMs + 100)
        assertNull(cleared.view(t2.startMs + 100).monsters[0].telegraph)
        assertTrue(cleared.run(t2.startMs + 100, t2.landsAtMs).landings().isEmpty())

        // The raid is lost.
        val lost = room("w" to "warrior")
        val t3 = lost.firstTelegraph()
        lost.knockOutForTest("w", t3.startMs + 100)
        lost.tick(t3.startMs + 150)
        assertTrue(lost.view(t3.startMs + 150).lost)
        assertNull(lost.view(t3.startMs + 150).monsters[0].telegraph)
        assertTrue(lost.run(t3.startMs + 200, t3.landsAtMs).landings().isEmpty())

        // The host ends the raid.
        val ended = room("w" to "warrior")
        val t4 = ended.firstTelegraph()
        ended.end()
        assertNull(ended.view(t4.startMs + 100).monsters[0].telegraph)
        assertTrue(ended.run(t4.startMs + 100, t4.landsAtMs).landings().isEmpty())
        assertEquals(CastStatus.INVALID, ended.cast("w", interrupt, t4.startMs + 200).status)
    }

    @Test
    fun abilityDamageIsTheWarningTheHostSends() {
        // Targeted.damage (host): the hit before counters, with this run's profile and enrage; signature lethal on Hard.
        val r = room("w" to "warrior", difficulty = Difficulty.HARD)
        val hard = b.difficulties.getValue(Difficulty.HARD)
        val maxHp = r.me("w", 0).maxHp
        assertEquals(Abilities.damage(charge, hard, false, maxHp), r.abilityDamage(charge.wireId, maxHp))
        val signature = b.abilities.first { it.signature }
        assertTrue(r.abilityDamage(signature.wireId, maxHp) >= maxHp, "a Hard signature is lethal")
        assertEquals(0, r.abilityDamage(interrupt, maxHp), "not an ability")
    }

    private companion object {
        /** "Several seconds" without a telegraph (spec: big moves on a timer, not all the time). */
        const val QUIET_MS = 3_000L
    }
}
