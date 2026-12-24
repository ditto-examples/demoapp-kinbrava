package com.ditto.runeraid.rules

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A run per difficulty: its rooms, then the boss; resistances, the room clock, enrage and victory. */
class RunTest {
    private val b = Balance.default
    /** Monsters that never hurt anyone, so only the test decides who falls and when. */
    private val harmless = b.copy(monsters = b.monsters.map { it.copy(damage = 0) })
    /** Heroes that never fall, so a test can watch monsters attack for a long time. */
    private val sturdy = b.copy(classes = b.classes.map { it.copy(raidHp = 100_000) })
    private fun wire(id: String) = b.card(id).wireId

    private fun room(difficulty: Difficulty, vararg players: Pair<String, String>, balance: Balance = harmless, seed: Long = 1): RaidRoom =
        RaidRoom(balance, seed).apply {
            this.difficulty = difficulty
            players.forEach { (id, cls) -> addPlayer(id, cls, 0) }
            startRoom(0)
        }

    /** Clears the room now and starts the next one after the pause. Returns the new room's start time. */
    private fun RaidRoom.nextRoom(nowMs: Long): Long {
        clearRoomForTest(nowMs)
        val start = nowMs + b.raid.resultsTimeoutMs
        assertTrue(tick(start), "the next room starts after the pause")
        return start
    }

    /** Walks a run to its boss room; returns the (wing, kind) of every room, the boss room's start time. */
    private fun RaidRoom.walkToBoss(): Pair<List<Pair<String, RoomKind>>, Long> {
        val seen = mutableListOf<Pair<String, RoomKind>>()
        var now = 0L
        while (true) {
            val v = view(now)
            seen += v.wing to v.kind
            if (v.kind == RoomKind.BOSS) return seen to now
            now = nextRoom(now + 1_000)
        }
    }

    /** The grunts are already gone; [id] lands the killing blow on the boss (monster 0). */
    private fun RaidRoom.killBossWith(id: String, nowMs: Long): CastOutcome {
        (1 until view(nowMs).monsters.size).forEach { setMonsterHpForTest(it, 0) }
        setMonsterHpForTest(0, 1)
        val out = cast(id, wire("cleave"), nowMs, monsterIndex = 0)
        assertTrue(out.killed, "the boss dies: $out")
        return out
    }

    @Test
    fun easyIsTwoCastleRoomsThenTheThroneRoomBoss() {
        val r = room(Difficulty.EASY, "w" to "warrior", "m" to "mage", "c" to "cleric", "r" to "rogue")
        assertEquals(3, r.roomCount)
        assertEquals(3, r.view(0).roomCount)
        val (rooms, at) = r.walkToBoss()
        assertEquals(listOf("castle_great_hall" to RoomKind.NORMAL, "castle_chapel_crypt" to RoomKind.ELITE, "castle_throne_room" to RoomKind.BOSS), rooms)
        val v = r.view(at)
        assertEquals(2, v.roomIndex)
        val boss = v.monsters.first()
        assertEquals(b.monster("castle_count").wireId, boss.wireId)
        assertTrue(boss.boss)
        assertEquals(MonsterTier.BOSS, boss.tier)
        // HP scales like any monster: Count Vharos's HP × the 4-player scale × Easy's hpPct.
        assertEquals(Scaling.monsterHp(b.monster("castle_count").hp, 4, b.scaling) * b.difficulties.getValue(Difficulty.EASY).let { it.hpPct * (it.partyHpPct[4] ?: 100) / 100 } / 100, boss.maxHp)
        // Grunts: the bracket's count minus one.
        val bracket = b.scaling.bracket(4)
        val grunts = v.monsters.drop(1)
        assertTrue(grunts.size in (bracket.monstersMin - 1)..(bracket.monstersMax - 1), "grunts: ${grunts.size}")
        assertTrue(grunts.all { !it.boss && it.tier == MonsterTier.GRUNT && b.monsters.first { m -> m.wireId == it.wireId }.group == "castle" })
    }

    @Test
    fun hardWalksAllFourWings() {
        val r = room(Difficulty.HARD, "m" to "mage")
        assertEquals(5, r.roomCount)
        val (rooms, at) = r.walkToBoss()
        assertEquals(
            listOf(
                "fungal_cavern" to RoomKind.NORMAL, "crypt" to RoomKind.TREASURE, "frozen_library" to RoomKind.ELITE,
                "lava_forge" to RoomKind.ELITE, "lava_throne" to RoomKind.BOSS,
            ),
            rooms,
        )
        // Solo: the bracket's one monster, so the boss alone.
        val monsters = r.view(at).monsters
        assertEquals(listOf(335), monsters.map { it.wireId })
        assertTrue(monsters.single().boss)
    }

    @Test
    fun theLobbyShowsTheFirstRoomsWing() {
        val r = RaidRoom(b, 1)
        r.difficulty = Difficulty.EASY
        assertEquals("castle_great_hall", r.wing)
        assertEquals(3, r.roomCount)
        r.difficulty = Difficulty.HARD
        assertEquals(5, r.roomCount)
    }

    @Test
    fun killingTheBossWinsTheRaid() {
        val r = room(Difficulty.EASY, "w" to "warrior", "m" to "mage")
        val (_, at) = r.walkToBoss()
        r.drainEvents()
        val before = r.score
        // 12.5 s into the boss room: 1,000 − 10 × 12 = 880. Cleave is physical: Count Vharos is never weak to it.
        val out = r.killBossWith("w", at + 12_500)
        assertFalse(out.weaknessHit)
        val v = r.view(at + 12_500)
        assertTrue(v.won)
        assertTrue(r.won)
        assertTrue(v.cleared)
        // Boss bonus + clean room + full clear (nobody died).
        assertEquals(before + 880 + b.scoring.cleanRoom + b.scoring.fullClear, r.score)
        // The sound events (CastLanded follows the cast's own events) don't count here.
        val events = r.drainEvents().filterNot { it is RaidEvent.RoomStarted || it is RaidEvent.MonsterDied || it is RaidEvent.CastLanded }
        assertEquals(RaidEvent.RaidWon(r.score), events.last())
        assertTrue(events.any { it is RaidEvent.RoomCleared && it.roomIndex == 2 })
        // The run is over: no room after the boss.
        assertFalse(r.tick(at + 60_000))
        assertEquals(2, r.view(at + 60_000).roomIndex)
    }

    @Test
    fun theBossBonusShrinksWithTimeDownToItsFloor() {
        fun bonusAt(ms: Long): Int {
            val r = room(Difficulty.EASY, "w" to "warrior", "m" to "mage")
            val (_, at) = r.walkToBoss()
            val before = r.score
            r.killBossWith("w", at + ms)
            return r.score - before - b.scoring.cleanRoom - b.scoring.fullClear
        }
        assertEquals(1_000, bonusAt(999))
        assertEquals(700, bonusAt(30_000))
        assertEquals(200, bonusAt(80_000)) // 1,000 − 800 = 200
        assertEquals(200, bonusAt(95_000)) // floor
    }

    @Test
    fun noFullClearBonusWhenAHeroDied() {
        val r = room(Difficulty.EASY, "w" to "warrior", "m" to "mage")
        // The mage falls in the first room and nobody saves them.
        r.knockOutForTest("m", 0)
        r.tick(b.raid.reviveWindowMs.getValue(Difficulty.EASY))
        assertEquals(HeroLife.DEAD, r.view(40_000).players.first { it.id == "m" }.life)
        var now = r.nextRoom(40_000)
        now = r.nextRoom(now + 1_000)
        assertEquals(RoomKind.BOSS, r.view(now).kind)
        val before = r.score
        r.killBossWith("w", now + 5_000)
        assertTrue(r.won)
        assertEquals(before + 950 + b.scoring.cleanRoom, r.score) // no full clear
    }

    @Test
    fun resetAfterAWinStartsOver() {
        val r = room(Difficulty.EASY, "w" to "warrior")
        val (_, at) = r.walkToBoss()
        r.killBossWith("w", at + 1_000)
        assertTrue(r.won)
        r.reset(at + 2_000)
        val v = r.view(at + 2_000)
        assertFalse(v.won)
        assertFalse(v.enraged)
        assertFalse(r.started)
        assertEquals(0, v.roomIndex)
        assertEquals("castle_great_hall", v.wing)
        r.startRoom(at + 3_000)
        assertEquals(RoomKind.NORMAL, r.view(at + 3_000).kind)
    }

    @Test
    fun nothingHappensAfterTheRaidIsWon() {
        val r = room(Difficulty.EASY, "w" to "warrior", "c" to "cleric")
        val (_, at) = r.walkToBoss()
        r.killBossWith("w", at + 1_000)
        r.drainEvents()
        val score = r.score
        val left = r.view(at + 1_000).roomMsLeft
        // A hero falling after the win (as a late hit would) never dies: the room has stopped.
        r.knockOutForTest("c", at + 1_000)
        r.drainEvents()
        assertFalse(r.tick(at + 100_000))
        assertEquals(emptyList(), r.drainEvents())
        assertEquals(HeroLife.UNCONSCIOUS, r.view(at + 100_000).players.first { it.id == "c" }.life)
        assertEquals(CastStatus.INVALID, r.cast("w", wire("shield_wall"), at + 100_000).status)
        assertEquals(score, r.score)
        assertEquals(left, r.view(at + 100_000).roomMsLeft)
        assertFalse(r.view(at + 100_000).enraged)
    }

    @Test
    fun aNonWeaknessHitDealsHalf() {
        val toad = MonsterState.spawn(b.monster("spore_toad"), players = 1, nowMs = 0, balance = b)
        // Fire glows 0–2 s, Ice 3.5–5.5 s. Cleave is physical (never weak here): 12 × 50 % = 6.
        assertEquals(6, Combat.resolveHit(toad, Hit("a", "cleave", 500), b).damage)
        // Firebolt while Ice glows: 14 × 50 % = 7.
        val off = Combat.resolveHit(toad, Hit("a", "firebolt", 4_000), b)
        assertFalse(off.weaknessHit)
        assertEquals(7, off.damage)
        // The Raid's player damage multiplier applies first: 14 × 200 % × 50 % = 14.
        assertEquals(14, Combat.resolveHit(toad, Hit("a", "firebolt", 4_000), b, damagePct = 200).damage)
        // A hit for no damage stays at no damage (Divine Shield, support).
        assertEquals(0, Combat.resolveHit(toad, Hit("a", "radiant_mark", 4_000), b.copy(cards = b.cards.map { if (it.id == "radiant_mark") it.copy(damage = 0) else it })).damage)
    }

    @Test
    fun weaknessAndExploitAreNotResisted() {
        val toad = MonsterState.spawn(b.monster("spore_toad"), players = 1, nowMs = 0, balance = b)
        assertEquals(42, Combat.resolveHit(toad, Hit("a", "firebolt", 500), b).damage) // 14 × 3
        assertEquals(36, Combat.resolveHit(toad, Hit("a", "frost_lance", 4_000), b).damage) // 12 × 3
        // Exploit always counts as weak, glowing or not.
        assertEquals(30, Combat.resolveHit(toad, Hit("a", "exploit", 2_500), b).damage) // 10 × 3
        assertEquals(84, Combat.resolveHit(toad, Hit("a", "firebolt", 500), b, damagePct = 200).damage) // 14 × 200 % × 3
    }

    @Test
    fun theRoomClockEnragesTheMonsters() {
        val r = room(Difficulty.EASY, "w" to "warrior", balance = sturdy)
        val clock = b.difficulties.getValue(Difficulty.EASY).roomClockMs
        assertEquals(clock, r.view(0).roomMsLeft)
        assertEquals(clock - 10_000, r.view(10_000).roomMsLeft)
        val attacks = mutableListOf<Pair<Long, RaidEvent.MonsterAttack>>()
        var enragedAt = -1L
        var now = 0L
        val solo = b.scaling.bracket(1)
        val easy = b.difficulties.getValue(Difficulty.EASY)
        while (now <= clock + 6 * solo.attackEveryMaxMs * easy.enrageAttackPct / 100) {
            r.tick(now)
            r.drainEvents().forEach { e ->
                if (e is RaidEvent.MonsterAttack) attacks += now to e
                if (e is RaidEvent.Enraged) { assertEquals(0, e.roomIndex); assertEquals(-1L, enragedAt); enragedAt = now }
            }
            now += 50
        }
        assertEquals(clock, enragedAt)
        assertTrue(r.view(now).enraged)
        assertEquals(0, r.view(now).roomMsLeft)
        val calm = attacks.filter { it.first < clock }
        val angry = attacks.filter { it.first > clock }
        // A grunt's damage × Easy's damage %; enraged, × the enrage % on top.
        val gruntDamage = b.monster("spore_toad").damage
        val calmHit = gruntDamage * easy.damagePct / 100
        val angryHit = (gruntDamage.toLong() * easy.damagePct * easy.enrageDamagePct / 10_000).toInt()
        assertTrue(angryHit > calmHit)
        assertTrue(calm.isNotEmpty() && calm.all { it.second.damage == calmHit }, "calm: $calm")
        assertTrue(angry.size >= 5 && angry.all { it.second.damage == angryHit }, "angry: $angry")
        // Solo attack gaps come from the bracket; enraged, × the enrage attack % (ticks are 50 ms apart).
        val calmGaps = calm.zipWithNext { a, c -> c.first - a.first }
        val angryGaps = angry.zipWithNext { a, c -> c.first - a.first }
        assertTrue(calmGaps.all { it in solo.attackEveryMinMs..(solo.attackEveryMaxMs + 50) }, "calm gaps: $calmGaps")
        val angryMin = solo.attackEveryMinMs * easy.enrageAttackPct / 100
        val angryMax = solo.attackEveryMaxMs * easy.enrageAttackPct / 100
        assertTrue(angryGaps.all { it in angryMin..(angryMax + 50) }, "angry gaps: $angryGaps")
    }

    @Test
    fun theBossRoomHasTheLongerClock() {
        val r = room(Difficulty.NORMAL, "w" to "warrior")
        val (_, at) = r.walkToBoss()
        assertEquals(b.difficulties.getValue(Difficulty.NORMAL).bossClockMs, r.view(at).roomMsLeft)
        assertFalse(r.view(at).enraged)
    }

    @Test
    fun clearingARoomStopsItsClock() {
        val r = room(Difficulty.EASY, "w" to "warrior")
        r.clearRoomForTest(10_000)
        assertEquals(b.difficulties.getValue(Difficulty.EASY).roomClockMs - 10_000, r.view(12_000).roomMsLeft)
        r.tick(12_000)
        assertFalse(r.view(12_000).enraged)
    }

    @Test
    fun monstersScaleWithTheDifficulty() {
        /** The solo first room's grunt, its HP and its first hit, and the grunt's (HP, damage) in balance.json. */
        fun firstRoom(d: Difficulty, seed: Long = 1): Pair<Pair<Int, Int>, Pair<Int, Int>> {
            val r = room(d, "w" to "warrior", balance = sturdy, seed = seed)
            val m = r.view(0).monsters.single()
            val def = b.monsters.first { it.wireId == m.wireId }
            val hp = m.maxHp
            var now = 0L
            while (now < 2 * b.scaling.bracket(1).attackEveryMaxMs) {
                r.tick(now)
                r.drainEvents().filterIsInstance<RaidEvent.MonsterAttack>().firstOrNull()?.let { return (hp to it.damage) to (def.hp to def.damage) }
                now += 50
            }
            error("no attack")
        }
        // A solo grunt's HP and damage, × the difficulty's (hpPct, damagePct), whichever grunt the run drew.
        for (d in Difficulty.entries) for (seed in 1L..5L) {
            val p = b.difficulties.getValue(d)
            val (seen, grunt) = firstRoom(d, seed)
            assertEquals(Scaling.monsterHp(grunt.first, 1, b.scaling) * p.hpPct / 100 to grunt.second * p.damagePct / 100, seen, "$d seed $seed")
        }
        // The same grunt is weaker on an easier difficulty.
        val grunt = b.monster("spore_toad")
        val hps = Difficulty.entries.map { Scaling.monsterHp(grunt.hp, 1, b.scaling) * b.difficulties.getValue(it).hpPct / 100 }
        assertTrue(hps[0] < hps[1] && hps[1] < hps[2], "HP must rise Easy < Normal < Hard: $hps")
        // Monster damage rises with the difficulty, and an ordinary grunt hit is no weaker than before the
        // challenge-engine tuning (8 × 125 / 150 / 180 % = 10 / 12 / 14).
        val pct = Difficulty.entries.map { b.difficulties.getValue(it).damagePct }
        assertTrue(pct[0] < pct[1] && pct[1] < pct[2], "damagePct must rise Easy < Normal < Hard: $pct")
        // Actual grunt hits rise too, over each difficulty's own group: Easy's hardest-hitting grunt hits
        // softer than Normal's softest, and Normal's hardest no harder than Hard's softest.
        fun gruntHits(d: Difficulty): List<Int> {
            val p = b.difficulties.getValue(d)
            return b.monsters.filter { it.group == p.group && it.tier == MonsterTier.GRUNT }.map { Combat.attackDamage(it, p, enraged = false) }
        }
        val (easyHits, normalHits, hardHits) = Difficulty.entries.map { gruntHits(it) }
        assertTrue(easyHits.max() < normalHits.min(), "Easy grunt hits $easyHits must stay below Normal's $normalHits")
        assertTrue(normalHits.max() <= hardHits.min(), "Normal grunt hits $normalHits must not top Hard's $hardHits")
        val before = mapOf(Difficulty.EASY to 10, Difficulty.NORMAL to 12, Difficulty.HARD to 14)
        for (d in Difficulty.entries) for (m in b.monsters.filter { it.tier == MonsterTier.GRUNT }) {
            assertTrue(m.damage * b.difficulties.getValue(d).damagePct / 100 >= before.getValue(d), "$d ${m.id} hits softer than before")
        }
    }

    @Test
    fun treasureRoomsUseTheTreasureHpOnTopOfTheDifficulty() {
        val r = room(Difficulty.NORMAL, "w" to "warrior")
        val at = r.nextRoom(1_000)
        val v = r.view(at)
        assertEquals(RoomKind.TREASURE, v.kind)
        assertEquals("jungle_ruin_crossing", v.wing)
        val normalHp = b.difficulties.getValue(Difficulty.NORMAL).hpPct
        val drawn = b.monsters.first { it.wireId == v.monsters.single().wireId }
        val full = Scaling.monsterHp(drawn.hp, 1, b.scaling) * normalHp / 100
        val treasure = Scaling.monsterHp(drawn.hp, 1, b.scaling) * (b.treasure.hpPct * normalHp / 100) / 100
        assertTrue(b.treasure.hpPct <= 100 && treasure <= full)
        assertEquals(listOf(treasure), v.monsters.map { it.maxHp }) // treasure hpPct on top of Normal's
    }

    @Test
    fun aVoteAfterTheStartChangesNothing() {
        val r = RaidRoom(harmless, 1)
        r.addPlayer("w", "warrior", 0)
        r.addPlayer("m", "mage", 0)
        r.vote("w", Difficulty.EASY)
        r.vote("m", Difficulty.EASY)
        r.startRoom(0)
        r.vote("w", Difficulty.HARD)
        r.vote("m", Difficulty.HARD)
        r.difficulty = Difficulty.HARD
        assertEquals(Difficulty.EASY, r.difficulty)
        assertEquals(3, r.roomCount)
        val (rooms, at) = r.walkToBoss()
        assertEquals(listOf("castle_great_hall" to RoomKind.NORMAL, "castle_chapel_crypt" to RoomKind.ELITE, "castle_throne_room" to RoomKind.BOSS), rooms)
        // A phone rejoining mid-boss keeps the run as it is.
        r.setAway("m", true, at + 1_000)
        assertTrue(r.addPlayer("m", "mage", at + 2_000))
        r.setAway("m", false, at + 2_000)
        r.vote("m", Difficulty.HARD)
        val v = r.view(at + 2_000)
        assertEquals(Difficulty.EASY, v.difficulty)
        assertEquals(3, v.roomCount)
        assertEquals(RoomKind.BOSS, v.kind)
        assertEquals(b.monster("castle_count").wireId, v.monsters.first().wireId)
    }

    @Test
    fun votesAndLeaversRecountTheDifficulty() {
        // Normal play: the majority of the votes (nobody voted = Normal); a seat leaving the lobby recounts.
        val r = RaidRoom(harmless, 1)
        r.addPlayer("w", "warrior", 0)
        r.addPlayer("m", "mage", 0)
        r.difficulty = Difficulty.HARD
        r.vote("w", Difficulty.EASY)
        assertEquals(Difficulty.EASY, r.difficulty)
        r.removePlayer("w")
        assertEquals(Difficulty.NORMAL, r.difficulty, "nobody left has voted")
    }

    @Test
    fun aLockedDifficultyIgnoresVotesAndLeavers() {
        // The host's RR_DIFFICULTY test switch: sticky for the session, whatever the phones vote.
        val r = RaidRoom(harmless, 1)
        r.addPlayer("w", "warrior", 0)
        r.addPlayer("m", "mage", 0)
        r.lockDifficulty(Difficulty.HARD)
        assertEquals(Difficulty.HARD, r.difficulty)
        r.vote("w", Difficulty.EASY)
        r.vote("m", Difficulty.EASY)
        assertEquals(Difficulty.HARD, r.difficulty, "votes don't change it")
        r.removePlayer("w")
        assertEquals(Difficulty.HARD, r.difficulty, "a seat leaving the lobby doesn't recount it")
        r.difficulty = Difficulty.EASY
        assertEquals(Difficulty.HARD, r.difficulty, "nor does setting it")
        r.startRoom(0)
        assertEquals(5, r.roomCount, "Hard's four rooms, then the boss")
        r.reset(1_000)
        r.vote("m", Difficulty.EASY)
        assertEquals(Difficulty.HARD, r.difficulty, "still locked after a reset")
        r.addPlayer("c", "cleric", 1_000)
        r.vote("c", Difficulty.EASY)
        assertEquals(Difficulty.HARD, r.difficulty)
    }

    @Test
    fun aHostPickDuringARunAppliesFromTheNextRun() {
        // System Configuration: the host's difficulty never changes the run in progress.
        val r = RaidRoom(harmless, 1)
        r.addPlayer("w", "warrior", 0)
        r.addPlayer("m", "mage", 0)
        r.vote("w", Difficulty.EASY)
        r.vote("m", Difficulty.EASY)
        r.startRoom(0)
        assertEquals(Difficulty.EASY, r.difficulty)
        val rooms = r.roomCount
        r.setHostDifficulty(Difficulty.HARD)
        assertEquals(Difficulty.EASY, r.difficulty, "not mid-run")
        assertEquals(rooms, r.roomCount, "the run keeps its rooms")
        assertEquals(Difficulty.HARD, r.pendingHostDifficulty?.pick)
        r.reset(1_000)
        assertEquals(Difficulty.HARD, r.difficulty, "the next run is Hard")
        assertEquals(Difficulty.HARD, r.lockedDifficulty)
        assertEquals(null, r.pendingHostDifficulty)
        r.vote("m", Difficulty.NORMAL)
        assertEquals(Difficulty.HARD, r.difficulty, "votes don't count while the host picks")
    }

    @Test
    fun aNewPlayerIdCantTakeASeatOnceTheRaidStarted() {
        // CLEAR PLAYERS FROM DEVICE gives the phone a fresh player id: mid-raid it can't reclaim the old seat.
        val r = RaidRoom(harmless, 1)
        r.addPlayer("old", "warrior", 0)
        r.startRoom(0)
        assertEquals(false, r.addPlayer("fresh", "mage", 1_000), "a new id is refused once started")
        assertEquals(1, r.playerCount)
    }

    @Test
    fun playersVoteHandsTheDifficultyBack() {
        val r = RaidRoom(harmless, 1)
        r.addPlayer("w", "warrior", 0)
        r.vote("w", Difficulty.EASY)
        r.setHostDifficulty(Difficulty.HARD)
        assertEquals(Difficulty.HARD, r.difficulty, "in the lobby it applies at once")
        r.startRoom(0)
        r.setHostDifficulty(null)
        assertEquals(Difficulty.HARD, r.difficulty, "still Hard for this run")
        r.setHostDifficulty(Difficulty.HARD)
        assertEquals(null, r.pendingHostDifficulty, "picking the current choice again cancels the change")
        r.setHostDifficulty(null)
        r.reset(1_000)
        assertEquals(null, r.lockedDifficulty)
        assertEquals(Difficulty.EASY, r.difficulty, "back to the players' vote")
        r.setHostDifficulty(Difficulty.NORMAL)
        r.setHostDifficulty(null)
        assertEquals(Difficulty.EASY, r.difficulty, "in the lobby the vote is recounted at once")
    }
}
