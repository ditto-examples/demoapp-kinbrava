package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Room results (docs/superpowers/specs/2026-11-20-room-results-design.md): per-hero damage, healing and
 * saves, per room and per run; the results phase between rooms and its continue rule (everyone seated
 * and connected continued, the timeout, or the host); the boss room's results lead into VICTORY.
 */
class ResultsTest {
    private val b = Balance.default
    /** Monsters that never hurt anyone, so only the test decides who falls and when. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    private fun wire(id: String) = b.card(id).wireId
    private val timeout = b.raid.resultsTimeoutMs

    private fun room(vararg players: Pair<String, String>, balance: Balance = harmless, kind: RoomKind? = null,
                     difficulty: Difficulty = Difficulty.NORMAL): RaidRoom =
        RaidRoom(balance, 1).apply {
            this.difficulty = difficulty
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0, kind)
        }

    private fun ResultsView.of(id: String) = heroes.first { it.id == id }
    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }

    // ---- counting ----

    @Test
    fun damageCountsTheHpTakenNotTheOverkill() {
        val r = room("w" to "warrior", "m" to "mage")
        val hp = r.view(0).monsters[0].hp
        val out = r.cast("w", wire("cleave"), 0, monsterIndex = 0)
        assertTrue(out.ok)
        val dealt = hp - r.view(0).monsters[0].hp
        assertEquals(out.damage, dealt, "an ordinary hit: everything it did")
        // A 1-HP monster: only the 1 HP counts, whatever the card would have done.
        r.view(0).monsters.indices.forEach { r.setMonsterHpForTest(it, 1) }
        val kill = r.cast("m", wire("firebolt"), 0, monsterIndex = 0)
        assertTrue(kill.killed && kill.damage > 1)
        r.view(0).monsters.indices.drop(1).forEach { r.setMonsterHpForTest(it, 0) }
        r.clearRoomForTest(10)
        val res = assertNotNull(r.results(10))
        assertEquals(dealt, res.of("w").room.damage)
        assertEquals(1, res.of("m").room.damage)
    }

    @Test
    fun poisonTicksCountForTheHeroWhoPoisoned() {
        val r = room("r" to "rogue", "w" to "warrior")
        val m0 = r.view(0).monsters[0].hp
        assertTrue(r.cast("r", wire("poison_dagger"), 0, monsterIndex = 0).ok)
        var now = 0L
        while (now < 4_000) { now += 50; r.tick(now) }
        val taken = m0 - r.view(now).monsters[0].hp
        assertTrue(taken > 0)
        r.clearRoomForTest(now)
        val res = assertNotNull(r.results(now))
        assertEquals(taken, res.of("r").room.damage, "the dagger's hit and every poison tick")
        assertEquals(0, res.of("w").room.damage)
    }

    @Test
    fun steamBurstSplashCountsForTheHeroWhoSetItOff() {
        // One mage sets up the Ice hit, the other's Fire hit sets off the burst.
        val r2 = room("m" to "mage", "n" to "mage")
        val hp0 = r2.view(0).monsters.sumOf { it.hp }
        assertTrue(r2.cast("n", wire("frost_lance"), 0, monsterIndex = 0).ok)
        val afterIce = r2.view(0).monsters.sumOf { it.hp }
        val burst = r2.cast("m", wire("firebolt"), 100, monsterIndex = 0)
        assertTrue(Combo.STEAM_BURST in burst.combos, "$burst")
        val afterBurst = r2.view(100).monsters.sumOf { it.hp }
        r2.clearRoomForTest(200)
        val res = assertNotNull(r2.results(200))
        assertEquals(hp0 - afterIce, res.of("n").room.damage)
        assertEquals(afterIce - afterBurst, res.of("m").room.damage, "the firebolt and the splash on every monster")
        assertEquals(1, res.combos)
    }

    @Test
    fun healingCountsOnlyTheHpRestoredNeverTheOverheal() {
        val r = room("c" to "cleric", "m" to "mage")
        val max = r.me("m").maxHp
        // A full-HP teammate: the heal restores nothing.
        val full = r.cast("c", wire("heal"), 0, targetPlayerId = "m")
        assertTrue(full.ok)
        assertEquals(0, r.catchResult("m", full.catchId, success = true, accuracy = 1f, nowMs = 100))
        // Hurt to 10 HP: a perfect heal brings them to full, and only the HP restored counts.
        r.setHeroHpForTest("m", 10)
        r.cast("c", wire("radiant_mark"), 3_100) // cycle the hand back to Heal
        r.cast("c", wire("divine_shield"), 6_100, targetPlayerId = "c")
        r.cast("c", wire("holy_nova"), 11_100)
        val heal = r.view(14_000).players.first { it.id == "c" }.hand
        assertTrue(wire("heal") in heal, "heal is back in hand: $heal")
        val hpBeforeHeal = r.me("m", 14_000).hp
        val out = r.cast("c", wire("heal"), 14_000, targetPlayerId = "m")
        assertTrue(out.ok)
        val healed = assertNotNull(r.catchResult("m", out.catchId, success = true, accuracy = 1f, nowMs = 14_100))
        assertEquals(max, r.me("m", 14_100).hp)
        assertEquals(max - hpBeforeHeal, healed)
        r.clearRoomForTest(15_000)
        val res = assertNotNull(r.results(15_000))
        // Holy Nova's party heal (10 %) also landed on the mage while hurt: count everything actually restored.
        val novaOnMage = minOf(max - 10, maxOf(1, max * b.card("holy_nova").partyHealPct / 100))
        assertEquals(novaOnMage + healed, res.of("c").room.healing)
        assertEquals(0, res.of("c").room.saves)
        assertEquals(0, res.of("m").room.healing)
    }

    @Test
    fun aSaveIsBringingAnUnconsciousTeammateUpByReviveHealOrPotion() {
        val slots = b.raid.beltSlots
        val bal = harmless.copy(loot = listOf(b.lootItem("health_potion")), treasure = b.treasure.copy(lootMin = slots, lootMax = slots))
        val r = room("c" to "cleric", "w" to "warrior", "m" to "mage", balance = bal, kind = RoomKind.TREASURE)
        // Potions come with the Treasure room's clear; the saves are counted in the next room.
        r.clearRoomForTest(5)
        r.view(5).loot.forEach { assertTrue(r.claimLoot("w", it.lootId, 10)) }
        r.startRoom(15, RoomKind.NORMAL)
        // Heal on an unconscious teammate: a save (and the HP it restored is healing).
        r.knockOutForTest("m", 20)
        assertTrue(r.cast("c", wire("heal"), 30, targetPlayerId = "m").ok)
        val healHp = r.me("m", 30).hp
        // A Health Potion on an unconscious teammate: a save.
        r.knockOutForTest("m", 40)
        assertTrue(r.cast("w", b.lootItem("health_potion").wireId, 50, targetPlayerId = "m").ok)
        val potionHp = r.me("m", 50).hp
        // A potion on a teammate who is up: healing, never a save. On yourself: never a save either.
        r.setHeroHpForTest("m", 1)
        assertTrue(r.cast("w", b.lootItem("health_potion").wireId, 60, targetPlayerId = "m").ok)
        val upHp = r.me("m", 60).hp - 1
        r.setHeroHpForTest("w", 1)
        assertTrue(r.cast("w", b.lootItem("health_potion").wireId, 70).ok)
        val selfHp = r.me("w", 70).hp - 1
        r.clearRoomForTest(80)
        val res = assertNotNull(r.results(80))
        assertEquals(1, res.of("c").room.saves)
        assertEquals(healHp, res.of("c").room.healing)
        assertEquals(1, res.of("w").room.saves)
        assertEquals(potionHp + upHp + selfHp, res.of("w").room.healing)
        assertEquals(0, res.of("m").room.saves)
    }

    @Test
    fun reviveIsASaveAndItsHpIsHealing() {
        val r = room("c" to "cleric", "m" to "mage")
        assertTrue(r.cast("c", wire("smite"), 0).ok)
        assertTrue(r.cast("c", wire("radiant_mark"), 0).ok)
        r.knockOutForTest("m", 2_600)
        assertTrue(r.cast("c", wire("revive"), 3_000, targetPlayerId = "m").ok)
        val revived = r.me("m", 3_000).hp
        r.clearRoomForTest(4_000)
        val res = assertNotNull(r.results(4_000))
        assertEquals(1, res.of("c").room.saves)
        assertEquals(revived, res.of("c").room.healing)
    }

    @Test
    fun theTreasureRoomsPartyHealIsNobodysHealingOrSave() {
        val bal = harmless.copy(treasure = b.treasure.copy(lootMin = 0, lootMax = 0))
        val r = room("w" to "warrior", "m" to "mage", balance = bal)
        r.knockOutForTest("m", 10)
        r.clearRoomForTest(20)
        assertTrue(r.continueRoom("w", 0, 30))
        assertTrue(r.continueRoom("m", 0, 30))
        assertTrue(r.tick(40))
        assertEquals(RoomKind.TREASURE, r.view(40).kind)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", 40).life) // the treasure heal comes with the clear
        r.clearRoomForTest(50)
        assertEquals(HeroLife.UP, r.me("m", 50).life) // the treasure room's clear healed them up
        val res = assertNotNull(r.results(50))
        assertTrue(res.heroes.all { it.room == RaidStats() && it.run == RaidStats() }, "$res")
    }

    @Test
    fun statsAreKeptPerRoomAndForTheWholeRun() {
        val r = room("w" to "warrior", "m" to "mage")
        val hp = r.view(0).monsters[0].hp
        assertTrue(r.cast("w", wire("cleave"), 0, monsterIndex = 0).ok)
        val first = hp - r.view(0).monsters[0].hp
        r.clearRoomForTest(1_000)
        assertEquals(first, assertNotNull(r.results(1_000)).of("w").run.damage)
        r.hostContinue(1_100)
        assertTrue(r.tick(1_100))
        assertNull(r.results(1_100), "no results while a room is being fought")
        val hp1 = r.view(1_100).monsters[0].hp
        assertTrue(r.cast("w", wire("shatter_strike"), 1_200, monsterIndex = 0).ok)
        val second = hp1 - r.view(1_200).monsters[0].hp
        r.clearRoomForTest(5_000)
        val res = assertNotNull(r.results(5_000))
        assertEquals(1, res.roomIndex)
        assertEquals(second, res.of("w").room.damage)
        assertEquals(first + second, res.of("w").run.damage)
        assertEquals(3_900L, res.roomMs)
        assertEquals(5_000L, res.runMs)
    }

    // ---- the results phase and the continue rule ----

    @Test
    fun clearingARoomOpensItsResultsWithTheRoomsPointsAndTheTimeout() {
        val r = room("w" to "warrior", "m" to "mage")
        assertNull(r.results(0))
        r.drainEvents()
        val scoreBefore = r.score
        r.clearRoomForTest(2_000)
        assertTrue(r.drainEvents().any { it is RaidEvent.ResultsUpdated && it.roomIndex == 0 })
        val res = assertNotNull(r.results(2_000))
        assertEquals(0, res.roomIndex)
        assertEquals(RoomKind.NORMAL, res.kind)
        assertEquals(r.wing, res.wing)
        assertEquals(r.score, res.score)
        assertEquals(r.score - scoreBefore, res.roomPoints, "the clean-room bonus at least")
        assertTrue(res.roomPoints >= b.scoring.cleanRoom)
        assertEquals(2_000L, res.roomMs)
        assertEquals(timeout, res.msLeft)
        assertEquals(timeout - 1_500, assertNotNull(r.results(3_500)).msLeft)
        assertFalse(res.lastRoom)
        assertEquals(0, res.ready)
        assertEquals(2, res.needed)
        assertEquals(listOf("w", "m"), res.heroes.map { it.id })
    }

    @Test
    fun theNextRoomStartsWhenEveryoneHasContinued() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(1_000)
        r.drainEvents()
        assertTrue(r.continueRoom("w", 0, 1_200))
        assertTrue(r.drainEvents().any { it is RaidEvent.ResultsUpdated }, "readiness changed: resend")
        val res = assertNotNull(r.results(1_200))
        assertEquals(1, res.ready)
        assertTrue(res.of("w").continued)
        assertFalse(res.of("m").continued)
        assertFalse(r.tick(1_300), "still waiting for the mage")
        assertTrue(r.continueRoom("m", 0, 1_400))
        assertTrue(r.tick(1_450))
        assertEquals(1, r.view(1_450).roomIndex)
        assertNull(r.results(1_450))
    }

    @Test
    fun theNextRoomStartsWhenTheTimeoutRunsOut() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(1_000)
        assertTrue(r.continueRoom("w", 0, 1_200))
        assertFalse(r.tick(1_000 + timeout - 1))
        assertTrue(r.tick(1_000 + timeout))
        assertEquals(1, r.roomIndex)
    }

    @Test
    fun theHostContinuingMovesEveryoneOn() {
        val r = room("w" to "warrior", "m" to "mage")
        assertFalse(r.hostContinue(500), "nothing to continue during a fight")
        r.clearRoomForTest(1_000)
        assertTrue(r.hostContinue(1_100))
        assertTrue(r.tick(1_150))
        assertEquals(1, r.roomIndex)
    }

    @Test
    fun aPlayerGoingAwayDuringTheResultsDoesntBlockTheNextRoom() {
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric")
        r.clearRoomForTest(1_000)
        assertTrue(r.continueRoom("w", 0, 1_100))
        assertTrue(r.continueRoom("c", 0, 1_100))
        r.drainEvents()
        r.setAway("m", true, 1_200)
        assertTrue(r.drainEvents().any { it is RaidEvent.ResultsUpdated }, "readiness changed: resend")
        val res = assertNotNull(r.results(1_200))
        assertEquals(2, res.needed)
        assertEquals(2, res.ready)
        assertTrue(res.of("m").away)
        assertTrue(r.tick(1_250), "the away mage doesn't block")
    }

    @Test
    fun withEveryoneAwayTheResultsWaitForTheTimeout() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(1_000)
        r.setAway("w", true, 1_100)
        r.setAway("m", true, 1_100)
        assertFalse(r.tick(1_200), "nobody to wait for is not everyone continuing")
        assertTrue(r.tick(1_000 + timeout))
    }

    @Test
    fun deadHeroesAreStillAskedToContinue() {
        val r = room("w" to "warrior", "m" to "mage")
        r.knockOutForTest("m", 0)
        r.tick(b.raid.reviveWindowMs.getValue(Difficulty.NORMAL))
        assertEquals(HeroLife.DEAD, r.me("m", 30_000).life)
        r.clearRoomForTest(30_000)
        assertEquals(2, assertNotNull(r.results(30_000)).needed)
        assertTrue(r.continueRoom("w", 0, 30_100))
        assertFalse(r.tick(30_200))
        assertTrue(r.continueRoom("m", 0, 30_300))
        assertTrue(r.tick(30_400))
    }

    @Test
    fun aLateOrDuplicateContinueIsIgnored() {
        val r = room("w" to "warrior", "m" to "mage")
        assertFalse(r.continueRoom("w", 0, 500), "during the fight")
        r.clearRoomForTest(1_000)
        assertTrue(r.continueRoom("w", 0, 1_100))
        r.drainEvents()
        assertFalse(r.continueRoom("w", 0, 1_150), "a duplicate")
        assertTrue(r.drainEvents().none { it is RaidEvent.ResultsUpdated }, "nothing changed")
        assertFalse(r.continueRoom("x", 0, 1_150), "not seated")
        assertFalse(r.continueRoom("m", 7, 1_150), "another room's results")
        assertTrue(r.continueRoom("m", 0, 1_200))
        assertTrue(r.tick(1_250))
        // The next room is being fought: a late Continue for room 0 does nothing.
        assertFalse(r.continueRoom("m", 0, 1_300))
        assertNull(r.results(1_300))
        // Room 1's results: a stale room-0 Continue still doesn't count.
        r.clearRoomForTest(2_000)
        assertFalse(r.continueRoom("w", 0, 2_100))
        assertEquals(0, assertNotNull(r.results(2_100)).ready)
        assertFalse(r.tick(2_200))
        assertEquals(1, r.roomIndex)
    }

    @Test
    fun aRejoiningPhoneSeesTheResultsAndCanContinue() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(1_000)
        assertTrue(r.continueRoom("w", 0, 1_050))
        r.setAway("m", true, 1_100)
        // The mage's phone comes back (Hello again): same hero, the results are still open.
        assertTrue(r.addPlayer("m", "mage", 2_000))
        r.setAway("m", false, 2_000)
        val res = assertNotNull(r.results(2_000))
        assertEquals(0, res.roomIndex)
        assertFalse(res.of("m").continued)
        assertFalse(res.of("m").away)
        assertEquals(2, res.needed)
        assertFalse(r.tick(2_050), "the mage is back: wait for them")
        assertTrue(r.continueRoom("m", 0, 2_100))
        assertTrue(r.tick(2_150))
    }

    @Test
    fun goingAwayAndBackKeepsAContinue() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(1_000)
        assertTrue(r.continueRoom("m", 0, 1_050))
        r.setAway("m", true, 1_100)
        r.setAway("m", false, 1_200)
        assertTrue(assertNotNull(r.results(1_200)).of("m").continued)
        assertTrue(r.continueRoom("w", 0, 1_300))
        assertTrue(r.tick(1_350))
    }

    @Test
    fun theBossRoomsResultsShowTheRunAndLeadIntoVictory() {
        val r = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        var now = 0L
        var runDamage = 0
        while (r.kind != RoomKind.BOSS) {
            val hp = r.view(now).monsters[0].hp
            // Cleave goes to the bottom of the hand once played: play whichever attack is held.
            val card = r.me("w", now).hand.first { b.cardByWireId(it)!!.isAttack && b.cardByWireId(it)!!.cost <= 3 }
            assertTrue(r.cast("w", card, now, monsterIndex = 0).ok)
            runDamage += hp - r.view(now).monsters[0].hp
            now += 3_000
            r.clearRoomForTest(now)
            assertTrue(r.hostContinue(now))
            assertTrue(r.tick(now))
            now += 3_000
        }
        r.drainEvents()
        val before = r.score
        r.view(now).monsters.indices.drop(1).forEach { r.setMonsterHpForTest(it, 0) }
        r.setMonsterHpForTest(0, 1)
        assertTrue(r.cast("m", wire("firebolt"), now, monsterIndex = 0).killed)
        runDamage += 1
        val events = r.drainEvents()
        val opened = events.indexOfFirst { it is RaidEvent.ResultsUpdated }
        val won = events.indexOfFirst { it is RaidEvent.RaidWon }
        assertTrue(opened in 0 until won, "the results go out before VICTORY: $events")
        assertTrue(r.won)
        val res = assertNotNull(r.results(now))
        assertTrue(res.lastRoom)
        assertEquals(RoomKind.BOSS, res.kind)
        assertEquals(r.score, res.score, "the final score, full clear included")
        assertEquals(r.score - before, res.roomPoints)
        assertEquals(runDamage, res.heroes.sumOf { it.run.damage })
        assertEquals(1, res.of("m").room.damage)
        assertEquals(0L, res.msLeft, "no countdown: VICTORY follows")
        // No CONTINUE to wait for: nothing to accept, nothing deadlocks, the raid stays won.
        assertFalse(r.continueRoom("w", r.roomIndex, now + 100))
        assertFalse(r.hostContinue(now + 100))
        assertFalse(r.tick(now + timeout * 2))
        assertTrue(r.won)
        assertNotNull(r.results(now + timeout * 2), "the VICTORY screen keeps the run's totals")
    }

    @Test
    fun aLostOrEndedRaidHasNoResultsAndResetClearsTheStats() {
        val r = room("w" to "warrior", "m" to "mage")
        assertTrue(r.cast("w", wire("cleave"), 0, monsterIndex = 0).ok)
        r.clearRoomForTest(1_000)
        r.end()
        assertNull(r.results(1_000))
        assertFalse(r.continueRoom("w", 0, 1_100))
        r.reset(2_000)
        r.startRoom(2_000)
        r.clearRoomForTest(3_000)
        val res = assertNotNull(r.results(3_000))
        assertTrue(res.heroes.all { it.run == RaidStats() }, "a new run starts from zero: $res")
        assertEquals(1_000L, res.runMs)
    }

    // ---- the time between rooms is neutral (review I-1, I-2) ----

    private val between = b.raid.betweenRoomPower

    @Test
    fun powerFreezesDuringTheResultsAndTheNextRoomAddsAFixedRefill() {
        val r = room("w" to "warrior", "m" to "mage")
        assertTrue(r.cast("w", wire("cleave"), 0, monsterIndex = 0).ok) // 5 → 3 power
        r.clearRoomForTest(1_000)
        val atClear = r.me("w", 1_000).powerMilli
        assertEquals(4_000, atClear)
        assertEquals(atClear, r.me("w", 9_000).powerMilli, "no refill while the results are up")
        // However long the table reads, the next room starts with the same power.
        for (wait in listOf(100L, 4_000L, timeout)) {
            val t = RaidRoom(harmless, 1).apply { difficulty = Difficulty.NORMAL; addPlayer("w", "warrior", 0); addPlayer("m", "mage", 0); startRoom(0) }
            assertTrue(t.cast("w", wire("cleave"), 0, monsterIndex = 0).ok)
            t.clearRoomForTest(1_000)
            if (wait < timeout) t.hostContinue(1_000 + wait)
            assertTrue(t.tick(1_000 + wait))
            assertEquals(minOf(b.power.max * 1000, atClear + between * 1000), t.me("w", 1_000 + wait).powerMilli, "after $wait ms of results")
            // The bar refills as usual once the room is on.
            assertEquals(minOf(b.power.max * 1000, atClear + between * 1000 + 1_000), t.me("w", 2_000 + wait).powerMilli)
        }
    }

    @Test
    fun theReviveWindowPausesDuringTheResults() {
        // Easy: the next room is the elite room (a Treasure room would heal everyone up).
        val r = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        val window = b.raid.reviveWindowMs.getValue(Difficulty.EASY)
        r.knockOutForTest("m", 0)
        val c = 22_000L
        val left = window - c
        assertTrue(left < timeout, "the hero would die while the table reads")
        r.clearRoomForTest(c)
        assertEquals(left, r.me("m", c).downMs)
        // Everyone reads for the whole timeout, longer than the time left: nobody dies on the results screen.
        var t = c
        while (t < c + timeout - 50) { t += 50; assertFalse(r.tick(t)); assertEquals(left, r.me("m", t).downMs) }
        assertTrue(r.tick(c + timeout))
        val start = c + timeout
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", start).life)
        assertEquals(left, r.me("m", start).downMs, "the clock picks up where it stopped")
        assertTrue(r.drainEvents().none { it is RaidEvent.HeroDied })
        r.tick(start + left - 1)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", start + left - 1).life)
        r.tick(start + left)
        assertEquals(HeroLife.DEAD, r.me("m", start + left).life)
    }

    @Test
    fun goingAwayAndBackDuringTheResultsKeepsTheReviveClockPaused() {
        val r = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        val window = b.raid.reviveWindowMs.getValue(Difficulty.EASY)
        r.knockOutForTest("m", 0)
        r.clearRoomForTest(1_000)
        r.setAway("m", true, 2_000)
        r.setAway("m", false, 6_000)
        assertEquals(window - 1_000, r.me("m", 9_000).downMs)
        r.hostContinue(9_000)
        assertTrue(r.tick(9_000))
        assertEquals(window - 1_000, r.me("m", 9_000).downMs)
        // Away when the next room starts: still paused until the phone is back.
        val a = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        a.knockOutForTest("m", 0)
        a.clearRoomForTest(1_000)
        a.setAway("m", true, 2_000)
        a.hostContinue(3_000)
        assertTrue(a.tick(3_000))
        assertEquals(window - 1_000, a.me("m", 20_000).downMs)
        a.setAway("m", false, 20_000)
        assertEquals(window - 1_000, a.me("m", 20_000).downMs)
        assertEquals(window - 2_000, a.me("m", 21_000).downMs)
    }

    @Test
    fun theLastStandingHeroGoingAwayDuringTheResultsDoesntLoseTheClearedRoom() {
        val r = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        r.knockOutForTest("m", 0)
        r.clearRoomForTest(1_000)
        r.drainEvents()
        r.setAway("w", true, 2_000)
        assertFalse(r.tick(2_500))
        assertFalse(r.lost, "the cleared room stays cleared")
        assertTrue(r.drainEvents().none { it is RaidEvent.RaidLost })
        assertNotNull(r.results(2_500))
        // The next room starts by the normal rule (the away hero doesn't block it)...
        r.hostContinue(3_000)
        assertTrue(r.tick(3_000))
        assertFalse(r.lost)
        // ...and the usual check resumes there: nobody who is connected can fight, so it is lost as before.
        r.tick(3_050)
        assertTrue(r.lost)
        assertTrue(r.drainEvents().any { it is RaidEvent.RaidLost })
    }

    @Test
    fun theLastStandingHeroComingBackDuringTheResultsPlaysOn() {
        val r = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        r.knockOutForTest("m", 0)
        r.clearRoomForTest(1_000)
        r.setAway("w", true, 2_000)
        r.tick(2_500)
        r.setAway("w", false, 3_000)
        r.hostContinue(3_000)
        assertTrue(r.tick(3_000))
        r.tick(3_050)
        assertFalse(r.lost)
    }

    @Test
    fun nothingElseTicksDuringTheResults() {
        val r = room("w" to "warrior", "m" to "mage", balance = b) // real monster damage
        assertTrue(r.cast("w", wire("shield_wall"), 500).ok)
        r.clearRoomForTest(1_000)
        r.drainEvents()
        val clock = r.view(1_000).roomMsLeft
        val blockLeft = 500 + b.card("shield_wall").blockMs - 1_000
        var t = 1_000L
        while (t < 1_000 + timeout - 50) {
            t += 50
            r.tick(t)
            assertEquals(clock, r.view(t).roomMsLeft, "the room clock is stopped")
        }
        val events = r.drainEvents()
        assertTrue(events.none { it is RaidEvent.MonsterAttack || it is RaidEvent.AbilityTelegraph || it is RaidEvent.Enraged ||
            it is RaidEvent.PoisonTick || it is RaidEvent.HeroDied }, "$events")
        // A shield up at the clear has the same time left when the next room starts.
        r.hostContinue(t)
        assertTrue(r.tick(t))
        assertTrue(r.me("w", t + blockLeft - 1).blocking)
        assertFalse(r.me("w", t + blockLeft).blocking)
    }

    // ---- no actions during the results (re-review) ----

    @Test
    fun everyActionIsRefusedDuringTheResultsAndNothingIsSpent() {
        val bal = harmless.copy(loot = listOf(b.lootItem("health_potion"), b.lootItem("surge_potion")),
            treasure = b.treasure.copy(lootMin = 4, lootMax = 4))
        // A Treasure room's potions: one taken on its results, the rest left there; then the next room is cleared.
        val r = room("c" to "cleric", "w" to "warrior", "m" to "mage", "r" to "rogue", balance = bal, kind = RoomKind.TREASURE)
        r.clearRoomForTest(5)
        val loot = r.view(5).loot
        assertTrue(r.claimLoot("w", loot[0].lootId, 10))
        r.startRoom(20, RoomKind.NORMAL)
        assertTrue(r.view(20).loot.isEmpty(), "the untaken potions are gone")
        r.setHeroHpForTest("m", 10)
        r.clearRoomForTest(1_000)
        r.drainEvents()
        fun snapshot() = r.view(5_000).players.map { listOf(it.powerMilli, it.hand, it.belt, it.interruptReady, it.hp, it.blocking, it.dodging, it.taunting, it.guardedBy) }
        val before = snapshot()
        val potion = r.me("w", 5_000).belt.single()
        val refused = listOf(
            r.cast("w", wire("cleave"), 5_000, monsterIndex = 0),                 // an attack
            r.cast("w", wire("shield_wall"), 5_000),                              // a self buff
            r.cast("c", wire("heal"), 5_000, targetPlayerId = "m"),               // a heal
            r.cast("c", wire("divine_shield"), 5_000, targetPlayerId = "m"),      // an ally buff
            r.cast("m", wire("mana_gift"), 5_000, targetPlayerId = "c"),          // a power gift
            r.cast("r", wire("shadowstep"), 5_000),                               // a dodge
            r.cast("w", potion, 5_000, targetPlayerId = "m"),                     // a belt potion
            r.cast("w", b.raid.interruptWireId, 5_000),                           // Interrupt
        )
        refused.forEach { assertEquals(CastStatus.NO_TARGET, it.status, "$it") }
        assertFalse(r.claimLoot("r", loot[1].lootId, 5_000), "no loot after an ordinary room's clear")
        assertEquals(before, snapshot(), "no power, card, potion or Interrupt spent; nothing changed")
        assertTrue(r.drainEvents().isEmpty())
        val res = assertNotNull(r.results(5_000))
        assertTrue(res.heroes.all { it.room == RaidStats() })
    }

    @Test
    fun buffsUpAtTheClearKeepExactlyTheirTimeLeftAndShowDuringTheResults() {
        val r = room("w" to "warrior", "r" to "rogue", "c" to "cleric")
        assertTrue(r.cast("w", wire("shield_wall"), 0).ok)              // block until 4 s: over before the clear
        assertTrue(r.cast("w", wire("guard_ally"), 4_000, targetPlayerId = "r").ok) // guard until 8 s
        r.clearRoomForTest(5_000)
        val guardLeft = 4_000 + b.card("guard_ally").guardMs - 5_000
        assertTrue(guardLeft > 0)
        // During the results the screens show what was up at the clear, however long they stay up.
        assertEquals("w", r.me("r", 14_000).guardedBy)
        assertFalse(r.me("w", 14_000).blocking)
        r.hostContinue(14_000)
        assertTrue(r.tick(14_000))
        assertEquals("w", r.me("r", 14_000 + guardLeft - 1).guardedBy)
        assertNull(r.me("r", 14_000 + guardLeft).guardedBy)
        assertFalse(r.me("w", 14_000).blocking, "an effect over before the clear stays over")
    }

    @Test
    fun aHealCatchPendingAtTheClearIsPausedNotMissed() {
        val r = room("c" to "cleric", "m" to "mage")
        r.setHeroHpForTest("m", 10)
        val out = r.cast("c", wire("heal"), 0, targetPlayerId = "m")
        assertTrue(out.ok)
        r.clearRoomForTest(500)
        r.drainEvents()
        r.tick(8_000)
        assertTrue(r.drainEvents().none { it is RaidEvent.Healed }, "not missed while the table reads")
        // The answer still counts during the results (it was in flight at the clear).
        val healed = assertNotNull(r.catchResult("m", out.catchId, success = true, accuracy = 1f, nowMs = 8_000))
        assertEquals(r.me("m", 8_000).maxHp - 10, healed)
        // Unanswered: the window picks up in the next room with the time it had left.
        val r2 = room("c" to "cleric", "m" to "mage", difficulty = Difficulty.EASY)
        r2.setHeroHpForTest("m", 10)
        val o2 = r2.cast("c", wire("heal"), 0, targetPlayerId = "m")
        r2.clearRoomForTest(500)
        val left = b.heal.windowMs + b.heal.graceMs - 500
        r2.hostContinue(8_000)
        assertTrue(r2.tick(8_000))
        r2.drainEvents()
        r2.tick(8_000 + left - 1)
        assertTrue(r2.drainEvents().none { it is RaidEvent.Healed })
        r2.tick(8_000 + left)
        val missed = r2.drainEvents().filterIsInstance<RaidEvent.Healed>().single()
        assertEquals(CatchQuality.MISSED, missed.quality)
        assertEquals(null, r2.catchResult("m", o2.catchId, true, 1f, 8_000 + left + 1))
    }

    @Test
    fun betweenRoomPowerNeverGoesPastTheMax() {
        val r = room("w" to "warrior", "m" to "mage")
        r.clearRoomForTest(20_000)
        assertEquals(b.power.max * 1000, r.me("w", 20_000).powerMilli, "full at the clear")
        r.hostContinue(20_100)
        assertTrue(r.tick(20_100))
        assertEquals(b.power.max * 1000, r.me("w", 20_100).powerMilli)
        assertEquals(b.power.max * 1000, r.me("w", 25_000).powerMilli)
    }
}
