package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** D&D-style death, saves, the potion belt, disconnected heroes, the lost raid and the locked table. */
class RaidDeathTest {
    private val b = scriptedHands
    /** Monsters that never hurt anyone, so only the test decides who falls and when. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    private fun wire(id: String) = b.card(id).wireId
    /** Monster HP for [players] on the default difficulty (Normal). */
    private fun hpFor(baseHp: Int, players: Int): Int {
        val normal = b.difficulties.getValue(Difficulty.NORMAL)
        val pct = normal.hpPct * (normal.partyHpPct[players] ?: 100) / 100
        return Scaling.monsterHp(baseHp, players, b.scaling) * pct / 100
    }
    private val healthPotion = b.lootItem("health_potion").wireId
    private val surgePotion = b.lootItem("surge_potion").wireId
    private fun window(d: Difficulty) = b.raid.reviveWindowMs.getValue(d)
    private val mageHp = b.heroClass("mage").raidHp

    private fun room(vararg players: Pair<String, String>, balance: Balance = harmless, kind: RoomKind = RoomKind.NORMAL,
                     difficulty: Difficulty = Difficulty.NORMAL): RaidRoom =
        RaidRoom(balance, 1).apply {
            this.difficulty = difficulty
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0, kind)
        }

    private fun RaidRoom.me(id: String, now: Long = 0) = view(now).players.first { it.id == id }

    @Test
    fun aFallenHeroIsUnconsciousThenDiesWhenTheWindowRunsOut() {
        val r = room("w" to "warrior", "m" to "mage")
        val w = window(Difficulty.NORMAL)
        r.knockOutForTest("m", 1_000)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", 1_000).life)
        assertEquals(w, r.me("m", 1_000).downMs) // Normal
        assertEquals(w, r.me("m", 1_000).reviveWindowMs)
        assertEquals(CastStatus.KNOCKED_DOWN, r.cast("m", wire("firebolt"), 2_000).status)
        r.drainEvents()
        r.tick(1_000 + w - 1)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", 1_000 + w - 1).life)
        r.tick(1_000 + w)
        assertTrue(r.drainEvents().any { it is RaidEvent.HeroDied && it.id == "m" })
        assertEquals(HeroLife.DEAD, r.me("m", 1_000 + w).life)
        assertEquals(0, r.me("m", 1_000 + w).downMs)
    }

    @Test
    fun difficultySetsTheReviveWindowAndIsFixedOnceStarted() {
        val hard = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.HARD)
        hard.knockOutForTest("m", 0)
        assertEquals(window(Difficulty.HARD), hard.me("m").downMs)
        hard.difficulty = Difficulty.EASY // ignored: the raid has started
        assertEquals(Difficulty.HARD, hard.view(0).difficulty)
        val easy = room("w" to "warrior", "m" to "mage", difficulty = Difficulty.EASY)
        easy.knockOutForTest("m", 0)
        assertEquals(window(Difficulty.EASY), easy.me("m").downMs)
        assertTrue(window(Difficulty.EASY) > window(Difficulty.HARD))
    }

    @Test
    fun anyHealSavesAnUnconsciousHeroWithoutACatch() {
        val r = room("c" to "cleric", "m" to "mage")
        r.knockOutForTest("m", 0)
        r.drainEvents()
        val out = r.cast("c", wire("heal"), 100, targetPlayerId = "m")
        assertTrue(out.ok)
        val events = r.drainEvents()
        assertTrue(events.none { it is RaidEvent.CatchPrompt })
        assertTrue(events.any { it is RaidEvent.HeroUp && it.id == "m" && it.revivedBy == "c" })
        assertEquals(HeroLife.UP, r.me("m", 100).life)
        assertEquals(mageHp * b.heal.catchPct / 100, r.me("m", 100).hp) // the caught amount
    }

    @Test
    fun reviveWorksOnlyOnTheUnconsciousAndNothingWorksOnTheDead() {
        val r = room("c" to "cleric", "m" to "mage")
        // Cleric deck: smite, heal, radiant_mark, divine_shield, holy_nova, revive. Two plays draw Revive.
        assertTrue(r.cast("c", wire("smite"), 0).ok)
        assertTrue(r.cast("c", wire("radiant_mark"), 0).ok)
        assertEquals(CastStatus.NO_TARGET, r.cast("c", wire("revive"), 2_500, targetPlayerId = "m").status) // standing
        r.knockOutForTest("m", 2_600)
        assertTrue(r.cast("c", wire("revive"), 3_000, targetPlayerId = "m").ok)
        assertEquals(mageHp * b.raid.reviveHpPct / 100, r.me("m", 3_000).hp)

        val gone = 4_000 + window(Difficulty.NORMAL)
        r.knockOutForTest("m", 4_000)
        r.tick(gone)
        assertEquals(HeroLife.DEAD, r.me("m", gone).life)
        assertEquals(CastStatus.NO_TARGET, r.cast("c", wire("heal"), gone, targetPlayerId = "m").status)
    }

    @Test
    fun potionsGoIntoTheBeltAndAHealthPotionSavesATeammate() {
        val slots = b.raid.beltSlots
        val bal = harmless.copy(loot = listOf(b.lootItem("health_potion")), treasure = b.treasure.copy(lootMin = slots + 1, lootMax = slots + 1))
        val r = room("w" to "warrior", "m" to "mage", balance = bal, kind = RoomKind.TREASURE)
        r.clearRoomForTest(5) // the potions come with the Treasure room's clear
        val drops = r.view(5).loot
        assertEquals(slots + 1, drops.size)
        for (i in 0 until slots) assertTrue(r.claimLoot("w", drops[i].lootId, 10L + i))
        assertFalse(r.claimLoot("w", drops[slots].lootId, 30)) // belt full: it stays on the floor
        assertEquals(List(slots) { healthPotion }, r.me("w", 30).belt)

        r.knockOutForTest("m", 40)
        assertFalse(r.claimLoot("m", drops[slots].lootId, 50)) // unconscious heroes can't grab loot
        r.startRoom(55, RoomKind.NORMAL) // the next fight, where the belt is used
        r.knockOutForTest("m", 55)
        r.drainEvents()
        val out = r.cast("w", healthPotion, 60, targetPlayerId = "m")
        assertTrue(out.ok)
        assertEquals("m", out.targetPlayerId)
        assertEquals(HeroLife.UP, r.me("m", 60).life)
        assertEquals(maxOf(1, mageHp * b.lootItem("health_potion").healPct / 100), r.me("m", 60).hp)
        assertEquals(List(slots - 1) { healthPotion }, r.me("w", 60).belt)
        assertTrue(r.drainEvents().any { it is RaidEvent.ItemUsed && it.byId == "w" && it.toId == "m" })
        assertEquals(CastStatus.INVALID, r.cast("m", healthPotion, 70).status) // not in m's belt
    }

    @Test
    fun aSurgePotionDoesntSaveTheUnconscious() {
        val bal = harmless.copy(loot = listOf(b.lootItem("surge_potion")), treasure = b.treasure.copy(lootMin = 1, lootMax = 1))
        val r = room("w" to "warrior", "m" to "mage", balance = bal, kind = RoomKind.TREASURE)
        r.clearRoomForTest(5)
        assertTrue(r.claimLoot("w", r.view(5).loot.single().lootId, 10))
        r.startRoom(15, RoomKind.NORMAL)
        r.knockOutForTest("m", 20)
        assertEquals(CastStatus.NO_TARGET, r.cast("w", surgePotion, 30, targetPlayerId = "m").status)
        assertEquals(listOf(surgePotion), r.me("w", 30).belt) // not used up
        assertTrue(r.cast("w", surgePotion, 40).ok) // on yourself
    }

    @Test
    fun awayHeroesKeepTheirClockPausedAndShowTheShieldFor60Seconds() {
        val r = room("w" to "warrior", "m" to "mage")
        val left = window(Difficulty.NORMAL) - 5_000 // knocked out at 0, away at 5 s
        r.knockOutForTest("m", 0)
        r.setAway("m", true, 5_000)
        r.tick(40_000)
        val away = r.me("m", 40_000)
        assertEquals(HeroLife.UNCONSCIOUS, away.life)
        assertTrue(away.away)
        assertEquals(left, away.downMs)
        assertEquals(30_000, r.me("m", 35_000).shieldMs)
        assertEquals(0, r.me("m", 70_000).shieldMs) // the card now reads AWAY
        r.setAway("m", false, 70_000)
        assertEquals(left, r.me("m", 70_000).downMs)
        r.tick(70_000 + left - 1)
        assertEquals(HeroLife.UNCONSCIOUS, r.me("m", 70_000 + left - 1).life)
        r.tick(70_000 + left)
        assertEquals(HeroLife.DEAD, r.me("m", 70_000 + left).life)
    }

    @Test
    fun monstersNeverAttackAnAwayHero() {
        val r = RaidRoom(b, 3).apply { addPlayer("w", "warrior", 0); addPlayer("m", "mage", 0); startRoom(0) }
        r.setAway("m", true, 0)
        var t = 0L
        while (t < 60_000) {
            r.tick(t)
            assertTrue(r.drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().none { it.targetId == "m" })
            t += 50
        }
        assertEquals(mageHp, r.me("m", t).hp)
    }

    @Test
    fun theRoomRescalesWhileAHeroIsAwayKeepingEachMonstersHpShare() {
        val r = room("w" to "warrior", "m" to "mage", "c" to "cleric")
        r.cast("w", wire("cleave"), 0, monsterIndex = 0)
        val before = r.view(0).monsters
        r.setAway("c", true, 100)
        val during = r.view(100).monsters
        during.forEachIndexed { i, m ->
            val def = b.monsters.first { it.wireId == m.wireId }
            assertEquals(hpFor(def.hp, 2), m.maxHp)
            assertTrue(kotlin.math.abs(m.hpPercent - before[i].hpPercent) <= 1, "share kept: ${before[i].hpPercent} → ${m.hpPercent}")
        }
        r.setAway("c", false, 200)
        r.view(200).monsters.forEach { m ->
            assertEquals(hpFor(b.monsters.first { it.wireId == m.wireId }.hp, 3), m.maxHp)
        }
    }

    @Test
    fun deadHeroesDontCountWhenTheNextRoomIsSized() {
        val r = room("w" to "warrior", "m" to "mage")
        val w = window(Difficulty.NORMAL)
        r.knockOutForTest("m", 0)
        r.tick(w)
        assertEquals(HeroLife.DEAD, r.me("m", w).life)
        r.startRoom(w, RoomKind.NORMAL)
        r.view(w).monsters.forEach { m ->
            assertEquals(hpFor(b.monsters.first { it.wireId == m.wireId }.hp, 1), m.maxHp)
        }
    }

    @Test
    fun theRaidIsLostWhenNoConnectedHeroIsUp() {
        val r = room("w" to "warrior", "m" to "mage")
        r.knockOutForTest("m", 0)
        r.tick(50)
        assertFalse(r.view(50).lost)
        r.knockOutForTest("w", 100)
        assertFalse(r.tick(100))
        assertTrue(r.drainEvents().any { it is RaidEvent.RaidLost })
        assertTrue(r.view(100).lost)
        assertEquals(CastStatus.INVALID, r.cast("w", wire("cleave"), 200).status)

        // An away hero who is up doesn't keep the raid going; everyone away doesn't lose it.
        val r2 = room("w" to "warrior", "m" to "mage")
        r2.setAway("w", true, 0)
        r2.knockOutForTest("m", 0)
        r2.tick(50)
        assertTrue(r2.view(50).lost)
        val r3 = room("w" to "warrior", "m" to "mage")
        r3.setAway("w", true, 0)
        r3.setAway("m", true, 0)
        r3.tick(50)
        assertFalse(r3.view(50).lost)
    }

    @Test
    fun theTableLocksOnceStartedButSeatedPlayersKeepTheirHero() {
        val r = room("w" to "warrior")
        assertFalse(r.addPlayer("x", "mage", 10))
        assertTrue(r.addPlayer("w", "mage", 10)) // back with another hero picked: still the warrior
        assertEquals("warrior", r.me("w", 10).classId)
        assertEquals(1, r.playerCount)
    }

    @Test
    fun resetBringsEveryoneBackForTheNextRaid() {
        val r = room("w" to "warrior", "m" to "mage")
        r.knockOutForTest("m", 0)
        r.knockOutForTest("w", 0)
        r.tick(50)
        assertTrue(r.view(50).lost)
        r.reset(100)
        assertFalse(r.started)
        assertFalse(r.view(100).lost)
        assertEquals(0, r.score)
        r.view(100).players.forEach {
            assertEquals(HeroLife.UP, it.life)
            assertEquals(it.maxHp, it.hp)
            assertTrue(it.belt.isEmpty())
        }
        assertTrue(r.addPlayer("x", "rogue", 100)) // the table is open again
    }

    @Test
    fun playersVoteOnTheDifficultyAndTheMajorityWins() {
        assertEquals(Difficulty.NORMAL, Difficulty.tally(emptyList()))
        assertEquals(Difficulty.HARD, Difficulty.tally(listOf(Difficulty.HARD, Difficulty.HARD, Difficulty.EASY)))
        assertEquals(Difficulty.EASY, Difficulty.tally(listOf(Difficulty.HARD, Difficulty.EASY, null))) // tie: the easier
        val r = RaidRoom(harmless, 1).apply { addPlayer("w", "warrior", 0); addPlayer("m", "mage", 0); addPlayer("c", "cleric", 0) }
        r.vote("w", Difficulty.HARD)
        assertEquals(Difficulty.HARD, r.difficulty)
        r.vote("m", Difficulty.EASY)
        assertEquals(Difficulty.EASY, r.difficulty) // 1 – 1: the easier
        r.vote("c", Difficulty.HARD)
        assertEquals(Difficulty.HARD, r.difficulty)
        assertEquals(Difficulty.EASY, r.me("m").vote)
        r.removePlayer("c")
        assertEquals(Difficulty.EASY, r.difficulty)
        r.startRoom(0)
        r.vote("w", Difficulty.HARD) // too late: fixed at the start
        r.vote("m", Difficulty.HARD)
        assertEquals(Difficulty.EASY, r.view(0).difficulty)
        r.reset(100)
        assertEquals(Difficulty.EASY, r.me("m", 100).vote) // votes carry over to the next lobby
    }
}
