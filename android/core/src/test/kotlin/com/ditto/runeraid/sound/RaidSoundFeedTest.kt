package com.ditto.runeraid.sound

import com.ditto.runeraid.proto.CastOutcome
import com.ditto.runeraid.proto.CastResult
import com.ditto.runeraid.proto.Element
import com.ditto.runeraid.proto.Healed
import com.ditto.runeraid.proto.HeroLife
import com.ditto.runeraid.proto.HeroState
import com.ditto.runeraid.proto.Hurt
import com.ditto.runeraid.proto.MonsterState
import com.ditto.runeraid.proto.Phase
import com.ditto.runeraid.proto.PhaseChange
import com.ditto.runeraid.proto.RaidOutcome
import com.ditto.runeraid.proto.RoomKind
import com.ditto.runeraid.proto.RoomResults
import com.ditto.runeraid.proto.State
import com.ditto.runeraid.sound.RaidSoundKind.BOSS_ENTER
import com.ditto.runeraid.sound.RaidSoundKind.CAST_BLOCKED
import com.ditto.runeraid.sound.RaidSoundKind.CAST_HEAL
import com.ditto.runeraid.sound.RaidSoundKind.CAST_HIT
import com.ditto.runeraid.sound.RaidSoundKind.CAST_KILL
import com.ditto.runeraid.sound.RaidSoundKind.CAST_NO_POWER
import com.ditto.runeraid.sound.RaidSoundKind.ENRAGE
import com.ditto.runeraid.sound.RaidSoundKind.HIT_ON_ME
import com.ditto.runeraid.sound.RaidSoundKind.KNOCKED_OUT
import com.ditto.runeraid.sound.RaidSoundKind.LOOT_PICKUP
import com.ditto.runeraid.sound.RaidSoundKind.MONSTER_DEATH
import com.ditto.runeraid.sound.RaidSoundKind.ROOM_CLEARED
import com.ditto.runeraid.sound.RaidSoundKind.RUN_LOST
import com.ditto.runeraid.sound.RaidSoundKind.RUN_START
import com.ditto.runeraid.sound.RaidSoundKind.RUN_WON
import com.ditto.runeraid.sound.RaidSoundKind.TARGETED
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The phone's Raid moments through the shared C++ detector (JNI). The vectors are the same as
 * cpp/sfx/tests/RaidPhoneTests.cpp and Swift's RaidSoundFeedTests, built from Wire messages.
 */
class RaidSoundFeedTest {
    private val fire = Element.ELEMENT_FIRE.value
    private val ice = Element.ELEMENT_ICE.value
    private val feeds = mutableListOf<RaidSoundFeed>()
    private fun feed() = RaidSoundFeed().also { feeds += it }
    @AfterTest fun close() { feeds.forEach { it.close() } }

    private fun m(kind: Int, element: Int = 0, weakness: Boolean = false) = RaidMoment(kind, element, weakness)

    private fun state(f: RaidSoundFeed, enraged: Boolean = false, life: HeroLife = HeroLife.HERO_LIFE_UP, hp: List<Int>,
                      slot: Int = 0, now: Long = 0): List<RaidMoment> {
        val s = State(enraged = enraged, monsters = hp.map { MonsterState(hp_pct = it) }, heroes = listOf(HeroState(slot = slot, life = life)))
        return f.state(s, mySlot = slot, nowMs = now)
    }

    private fun cast(f: RaidSoundFeed, outcome: CastOutcome, element: Int? = Element.ELEMENT_FIRE.value, weakness: Boolean = false,
                     damage: Int = 0, kills: Int = 0, now: Long = 0): List<RaidMoment> =
        f.castResult(CastResult(outcome = outcome, weakness = weakness, damage = damage, kills = kills), cardElement = element, nowMs = now)

    private fun phase(f: RaidSoundFeed, p: Phase, index: Int = 0, kind: RoomKind = RoomKind.ROOM_KIND_NORMAL,
                      outcome: RaidOutcome = RaidOutcome.RAID_OUTCOME_UNSPECIFIED): List<RaidMoment> =
        f.phase(PhaseChange(phase = p, room_index = index, room_kind = kind, outcome = outcome))

    private fun results(f: RaidSoundFeed, index: Int) = f.roomResults(RoomResults(room_index = index))

    @Test fun protoNumbersMatchTheCHeader() {
        assertContentEquals(intArrayOf(
            CastOutcome.CAST_OUTCOME_OK.value, CastOutcome.CAST_OUTCOME_NO_POWER.value,
            Phase.PHASE_LOBBY.value, Phase.PHASE_ROOM.value, Phase.PHASE_DOORS.value, Phase.PHASE_BOSS.value, Phase.PHASE_RESULTS.value,
            RoomKind.ROOM_KIND_BOSS.value,
            RaidOutcome.RAID_OUTCOME_DEFEAT.value, RaidOutcome.RAID_OUTCOME_ENDED.value, RaidOutcome.RAID_OUTCOME_VICTORY.value,
            HeroLife.HERO_LIFE_UP.value, HeroLife.HERO_LIFE_UNCONSCIOUS.value, HeroLife.HERO_LIFE_DEAD.value,
        ), NativeSfx.protoNumbers())
        // The Wire Element numbers are the effects module's RRFX_ELEMENT_* (what the detector takes).
        assertEquals(1, Element.ELEMENT_PHYSICAL.value)
        assertEquals(2, Element.ELEMENT_FIRE.value)
        assertEquals(3, Element.ELEMENT_ICE.value)
        assertEquals(4, Element.ELEMENT_HOLY.value)
        assertEquals(5, Element.ELEMENT_POISON.value)
        for (e in listOf(Element.ELEMENT_PHYSICAL, Element.ELEMENT_FIRE, Element.ELEMENT_ICE, Element.ELEMENT_HOLY, Element.ELEMENT_POISON))
            assertEquals(e.value, NativeSfx.elementFrom(e.name.removePrefix("ELEMENT_").lowercase()))
        assertEquals(0, NativeSfx.elementFrom("none"))
        assertEquals(0, RaidSoundFeed.element(null))
        assertEquals(fire, RaidSoundFeed.element(com.ditto.runeraid.rules.Element.FIRE))
        // The kinds are the header's RRSFX_RAID_* (OWN_CAST 0 … RUN_LOST 17).
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17), listOf(
            RaidSoundKind.OWN_CAST, CAST_HIT, CAST_HEAL, CAST_BLOCKED, CAST_NO_POWER, CAST_KILL, TARGETED, HIT_ON_ME,
            RaidSoundKind.MONSTER_ABILITY, MONSTER_DEATH, BOSS_ENTER, ROOM_CLEARED, ENRAGE, LOOT_PICKUP, KNOCKED_OUT, RUN_START,
            RUN_WON, RUN_LOST))
    }

    @Test fun firstStatePrimesEdges() {
        val f = feed()
        f.reset()
        assertEquals(emptyList(), state(f, enraged = true, life = HeroLife.HERO_LIFE_UNCONSCIOUS, hp = listOf(0, 50)))
        assertEquals(emptyList(), state(f, enraged = true, life = HeroLife.HERO_LIFE_UNCONSCIOUS, hp = listOf(0, 50)))
    }

    @Test fun stateEdgesPlayOnce() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(100, 100)))
        val got = state(f, enraged = true, life = HeroLife.HERO_LIFE_UNCONSCIOUS, hp = listOf(0, 100))
        assertEquals(listOf(ENRAGE, KNOCKED_OUT, MONSTER_DEATH), got.map { it.kind })
        assertEquals(emptyList(), state(f, enraged = true, life = HeroLife.HERO_LIFE_UNCONSCIOUS, hp = listOf(0, 100)))
    }

    @Test fun myCastKillCreditsTheDeath() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(100, 100), now = 0))
        assertEquals(listOf(m(CAST_KILL, fire)), cast(f, CastOutcome.CAST_OUTCOME_OK, damage = 40, kills = 1, now = 10))
        assertEquals(emptyList(), state(f, hp = listOf(0, 100), now = 100))
    }

    @Test fun deathBeforeCastResultPlaysTheHitOnly() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(100, 100), now = 0))
        assertEquals(listOf(m(MONSTER_DEATH)), state(f, hp = listOf(0, 100), now = 0))
        assertEquals(listOf(m(CAST_HIT, ice)), cast(f, CastOutcome.CAST_OUTCOME_OK, element = ice, damage = 30, kills = 1, now = 200))
        f.reset()
        assertEquals(emptyList(), state(f, hp = listOf(100, 100), now = 0))
        assertEquals(listOf(m(MONSTER_DEATH)), state(f, hp = listOf(0, 100), now = 0))
        assertEquals(listOf(m(CAST_KILL, ice)), cast(f, CastOutcome.CAST_OUTCOME_OK, element = ice, damage = 30, kills = 1, now = 600))
    }

    @Test fun castOutcomes() {
        val f = feed()
        assertEquals(listOf(m(CAST_HIT, fire, true)), cast(f, CastOutcome.CAST_OUTCOME_OK, weakness = true, damage = 12))
        assertEquals(listOf(m(CAST_NO_POWER)), cast(f, CastOutcome.CAST_OUTCOME_NO_POWER))
        assertEquals(emptyList(), cast(f, CastOutcome.CAST_OUTCOME_OK, damage = 0))
        assertEquals(emptyList(), cast(f, CastOutcome.CAST_OUTCOME_NO_TARGET, damage = 12))
        assertEquals(emptyList(), cast(f, CastOutcome.CAST_OUTCOME_OK, element = null, damage = 12)) // an interrupt or a potion
    }

    @Test fun hurtAndTargeted() {
        val f = feed()
        assertEquals(listOf(m(HIT_ON_ME)), f.hurt(Hurt(damage = 20), mySlot = 0))
        assertEquals(listOf(m(CAST_BLOCKED)), f.hurt(Hurt(blocked = true), mySlot = 0))
        assertEquals(listOf(m(CAST_BLOCKED)), f.hurt(Hurt(dodged = true, damage = 5), mySlot = 0))
        assertEquals(emptyList(), f.hurt(Hurt(), mySlot = 0))
        assertEquals(listOf(m(CAST_BLOCKED)), f.hurt(Hurt(damage = 20, guard_slot = 2), mySlot = 0)) // slot 1 guarded me
        assertEquals(listOf(m(HIT_ON_ME)), f.hurt(Hurt(damage = 20, guard_slot = 1), mySlot = 0)) // I am the guard
        assertEquals(listOf(m(TARGETED)), f.targeted())
    }

    @Test fun healAndLoot() {
        val f = feed()
        assertEquals(listOf(m(CAST_HEAL)), f.healed(Healed(from_slot = 0, to_slot = 1, amount = 10), mySlot = 0))
        assertEquals(listOf(m(CAST_HEAL)), f.healed(Healed(from_slot = 1, to_slot = 0, amount = 10), mySlot = 0))
        assertEquals(emptyList(), f.healed(Healed(from_slot = 1, to_slot = 0, amount = 0), mySlot = 0))
        assertEquals(emptyList(), f.healed(Healed(from_slot = 1, to_slot = 2, amount = 10), mySlot = 0))
        assertEquals(listOf(m(LOOT_PICKUP)), f.itemAwarded(mine = true))
        assertEquals(emptyList(), f.itemAwarded(mine = false))
    }

    @Test fun phaseRunStartAndBoss() {
        val f = feed()
        f.reset()
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(listOf(m(BOSS_ENTER)), phase(f, Phase.PHASE_BOSS, 3, kind = RoomKind.ROOM_KIND_BOSS))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 0))
    }

    @Test fun lateJoinPlaysNoStaleRoom() {
        val f = feed()
        f.reset()
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 2, kind = RoomKind.ROOM_KIND_BOSS))
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 3))
    }

    @Test fun reconnectStateBeforePhase() {
        val f = feed()
        f.reset()
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_BOSS, 4, kind = RoomKind.ROOM_KIND_BOSS))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 5))
        assertEquals(listOf(m(BOSS_ENTER)), phase(f, Phase.PHASE_BOSS, 6, kind = RoomKind.ROOM_KIND_BOSS))
    }

    @Test fun resultsOncePerRoom() {
        val f = feed()
        f.reset()
        assertEquals(emptyList(), results(f, 0)) // no room seen start in this connection
        assertEquals(emptyList(), phase(f, Phase.PHASE_LOBBY))
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 1))
        assertEquals(emptyList(), results(f, 1))
    }

    @Test fun normalRunPlaysEveryResult() {
        val f = feed()
        f.reset()
        assertEquals(emptyList(), phase(f, Phase.PHASE_LOBBY))
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 0)) // the first room's clear
        assertEquals(emptyList(), results(f, 0)) // sent again (someone continued)
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 1))
        assertEquals(listOf(m(BOSS_ENTER)), phase(f, Phase.PHASE_BOSS, 2, kind = RoomKind.ROOM_KIND_BOSS))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 2))
        assertEquals(listOf(m(RUN_WON)),
            phase(f, Phase.PHASE_RESULTS, 2, kind = RoomKind.ROOM_KIND_BOSS, outcome = RaidOutcome.RAID_OUTCOME_VICTORY))
        // A fast run: room 0 clears and the party falls in room 1 before any State has arrived.
        f.reset()
        assertEquals(emptyList(), phase(f, Phase.PHASE_LOBBY))
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 0))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(RUN_LOST)), phase(f, Phase.PHASE_RESULTS, 1, outcome = RaidOutcome.RAID_OUTCOME_DEFEAT))
    }

    @Test fun hostOrderWithoutLobby() { // a MonoGame host: Welcome then ROOM 0, no LOBBY (R21)
        val f = feed()
        f.reset()
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 0))
    }

    @Test fun reconnectReplaysNoResults() {
        val f = feed()
        f.reset() // reconnect while room 2's results are open
        assertEquals(emptyList(), state(f, hp = listOf(0))) // State lands before the replay
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 2)) // the replayed PhaseChange
        assertEquals(emptyList(), results(f, 2)) // the replayed RoomResults
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 3))
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 3)) // a room this connection saw start
        f.reset() // reconnect while room 0's results are open
        assertEquals(emptyList(), state(f, hp = listOf(0)))
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0)) // replays (accepted, ruling R10)
        assertEquals(listOf(m(ROOM_CLEARED)), results(f, 0)) // replays too (accepted, ruling R21)
        f.reset() // reconnect into the run's results
        assertEquals(emptyList(), state(f, hp = listOf(0)))
        assertEquals(emptyList(),
            phase(f, Phase.PHASE_RESULTS, 4, kind = RoomKind.ROOM_KIND_BOSS, outcome = RaidOutcome.RAID_OUTCOME_VICTORY))
        assertEquals(emptyList(), results(f, 4))
        f.reset() // reconnect mid-room, then the party really falls
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 2))
        assertEquals(listOf(m(RUN_LOST)), phase(f, Phase.PHASE_RESULTS, 2, outcome = RaidOutcome.RAID_OUTCOME_DEFEAT))
    }

    @Test fun runEnd() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(RUN_WON)), phase(f, Phase.PHASE_RESULTS, outcome = RaidOutcome.RAID_OUTCOME_VICTORY))
        assertEquals(emptyList(), phase(f, Phase.PHASE_RESULTS, outcome = RaidOutcome.RAID_OUTCOME_VICTORY))
        f.reset()
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(RUN_LOST)), phase(f, Phase.PHASE_RESULTS, outcome = RaidOutcome.RAID_OUTCOME_DEFEAT))
        f.reset()
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(emptyList(), phase(f, Phase.PHASE_RESULTS, outcome = RaidOutcome.RAID_OUTCOME_ENDED))
    }

    @Test fun lobbyResets() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(listOf(m(RUN_WON)), phase(f, Phase.PHASE_RESULTS, outcome = RaidOutcome.RAID_OUTCOME_VICTORY))
        assertEquals(emptyList(), phase(f, Phase.PHASE_LOBBY))
        assertEquals(listOf(m(RUN_START)), phase(f, Phase.PHASE_ROOM, 0))
    }

    @Test fun newRoomRebaselinesMonsters() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = listOf(0)))
        assertEquals(emptyList(), phase(f, Phase.PHASE_ROOM, 1))
        assertEquals(emptyList(), state(f, hp = listOf(100, 100)))
        assertEquals(listOf(m(MONSTER_DEATH)), state(f, hp = listOf(0, 100)))
    }

    @Test fun tooManyMonstersIsSafe() {
        val f = feed()
        assertEquals(emptyList(), state(f, hp = List(40) { 100 }))
        val got = state(f, enraged = true, life = HeroLife.HERO_LIFE_UNCONSCIOUS, hp = List(40) { 0 }, now = 10)
        assertTrue(got.isNotEmpty() && got.size <= RaidSoundFeed.MAX_CUES)
    }

    @Test fun absentHeroLifeIsNotAKnockOut() {
        val f = feed()
        val s = State(monsters = listOf(MonsterState()))
        assertEquals(emptyList(), f.state(s, mySlot = 3, nowMs = 0))
        assertEquals(emptyList(), f.state(s, mySlot = 3, nowMs = 10))
    }

    /** close() frees the detector once; a closed feed is silent (never a crash), and a second close is harmless. */
    @Test fun nullTriplesAreNoMoment() {
        assertEquals(emptyList(), RaidSoundFeed.moments(null))
        assertEquals(listOf(m(ROOM_CLEARED)), RaidSoundFeed.moments(intArrayOf(ROOM_CLEARED, 0, 0)))
    }

    @Test fun closedFeedIsSilent() {
        val f = RaidSoundFeed()
        f.close()
        f.close()
        assertEquals(emptyList(), f.targeted())
        assertEquals(emptyList(), state(f, hp = listOf(100)))
        f.reset()
    }
}
