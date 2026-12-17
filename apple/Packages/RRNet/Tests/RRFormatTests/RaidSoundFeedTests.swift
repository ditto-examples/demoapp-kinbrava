import RRFx
import RRProto
import RRSfx
import Testing

@testable import RRFormat

/// The phone's Raid moments through the shared C++ detector. The vectors are the same as cpp/sfx/tests/RaidPhoneTests.cpp
/// and Kotlin's RaidSoundFeedTest.
struct RaidSoundFeedTests {
    private let fire = RRFX_ELEMENT_FIRE
    private let ice = RRFX_ELEMENT_ICE
    private func moment(_ k: Int32, _ e: Int32 = 0, _ w: Bool = false) -> RaidMoment { RaidMoment(kind: k, element: e, weakness: w) }

    private func state(_ f: RaidSoundFeed, enraged: Bool = false, life: RRHeroLife = .up, hp: [UInt32], slot: Int = 0,
                       now: Int64 = 0) -> [RaidMoment] {
        var s = RRState()
        s.enraged = enraged
        s.monsters = hp.map { var m = RRMonsterState(); m.hpPct = $0; return m }
        var h = RRHeroState()
        h.slot = UInt32(slot)
        h.life = life
        s.heroes = [h]
        return f.state(s, mySlot: slot, nowMs: now)
    }

    private func cast(_ f: RaidSoundFeed, _ outcome: RRCastOutcome, element: Int32? = RRFX_ELEMENT_FIRE, weakness: Bool = false,
                      damage: UInt32 = 0, kills: UInt32 = 0, now: Int64 = 0) -> [RaidMoment] {
        var r = RRCastResult()
        r.outcome = outcome; r.weakness = weakness; r.damage = damage; r.kills = kills
        return f.castResult(r, cardElement: element, nowMs: now)
    }

    private func phase(_ f: RaidSoundFeed, _ p: RRPhase, _ index: UInt32 = 0, kind: RRRoomKind = .normal,
                       outcome: RRRaidOutcome = .unspecified) -> [RaidMoment] {
        var c = RRPhaseChange()
        c.phase = p; c.roomIndex = index; c.roomKind = kind; c.outcome = outcome
        return f.phase(c)
    }

    private func results(_ f: RaidSoundFeed, _ index: UInt32) -> [RaidMoment] {
        var r = RRRoomResults(); r.roomIndex = index
        return f.roomResults(r)
    }

    @Test func protoNumbersMatchTheCHeader() {
        #expect(Int32(RRCastOutcome.ok.rawValue) == RRSFX_PROTO_CAST_OK)
        #expect(Int32(RRCastOutcome.noPower.rawValue) == RRSFX_PROTO_CAST_NO_POWER)
        #expect(Int32(RRPhase.lobby.rawValue) == RRSFX_PROTO_PHASE_LOBBY)
        #expect(Int32(RRPhase.room.rawValue) == RRSFX_PROTO_PHASE_ROOM)
        #expect(Int32(RRPhase.doors.rawValue) == RRSFX_PROTO_PHASE_DOORS)
        #expect(Int32(RRPhase.boss.rawValue) == RRSFX_PROTO_PHASE_BOSS)
        #expect(Int32(RRPhase.results.rawValue) == RRSFX_PROTO_PHASE_RESULTS)
        #expect(Int32(RRRoomKind.boss.rawValue) == RRSFX_PROTO_ROOM_KIND_BOSS)
        #expect(Int32(RRRaidOutcome.defeat.rawValue) == RRSFX_PROTO_OUTCOME_DEFEAT)
        #expect(Int32(RRRaidOutcome.ended.rawValue) == RRSFX_PROTO_OUTCOME_ENDED)
        #expect(Int32(RRRaidOutcome.victory.rawValue) == RRSFX_PROTO_OUTCOME_VICTORY)
        #expect(Int32(RRHeroLife.up.rawValue) == RRSFX_PROTO_LIFE_UP)
        #expect(Int32(RRHeroLife.unconscious.rawValue) == RRSFX_PROTO_LIFE_UNCONSCIOUS)
        #expect(Int32(RRHeroLife.dead.rawValue) == RRSFX_PROTO_LIFE_DEAD)
        #expect(Int32(RRElement.physical.rawValue) == RRFX_ELEMENT_PHYSICAL)
        #expect(Int32(RRElement.fire.rawValue) == RRFX_ELEMENT_FIRE)
        #expect(Int32(RRElement.ice.rawValue) == RRFX_ELEMENT_ICE)
        #expect(Int32(RRElement.holy.rawValue) == RRFX_ELEMENT_HOLY)
        #expect(Int32(RRElement.poison.rawValue) == RRFX_ELEMENT_POISON)
        #expect(RaidHostSound.element("none") == RRFX_ELEMENT_NONE)
        #expect(RaidHostSound.element("fire") == RRFX_ELEMENT_FIRE)
    }

    @Test func firstStatePrimesEdges() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(state(f, enraged: true, life: .unconscious, hp: [0, 50]).isEmpty)
        #expect(state(f, enraged: true, life: .unconscious, hp: [0, 50]).isEmpty)
    }

    @Test func stateEdgesPlayOnce() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [100, 100]).isEmpty)
        let m = state(f, enraged: true, life: .unconscious, hp: [0, 100])
        #expect(m.map(\.kind) == [RRSFX_RAID_ENRAGE, RRSFX_RAID_KNOCKED_OUT, RRSFX_RAID_MONSTER_DEATH])
        #expect(state(f, enraged: true, life: .unconscious, hp: [0, 100]).isEmpty)
    }

    @Test func myCastKillCreditsTheDeath() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [100, 100], now: 0).isEmpty)
        #expect(cast(f, .ok, damage: 40, kills: 1, now: 10) == [moment(RRSFX_RAID_CAST_KILL, fire)])
        #expect(state(f, hp: [0, 100], now: 100).isEmpty)
    }

    @Test func deathBeforeCastResultPlaysTheHitOnly() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [100, 100], now: 0).isEmpty)
        #expect(state(f, hp: [0, 100], now: 0) == [moment(RRSFX_RAID_MONSTER_DEATH)])
        #expect(cast(f, .ok, element: ice, damage: 30, kills: 1, now: 200) == [moment(RRSFX_RAID_CAST_HIT, ice)])
        f.reset()
        #expect(state(f, hp: [100, 100], now: 0).isEmpty)
        #expect(state(f, hp: [0, 100], now: 0) == [moment(RRSFX_RAID_MONSTER_DEATH)])
        #expect(cast(f, .ok, element: ice, damage: 30, kills: 1, now: 600) == [moment(RRSFX_RAID_CAST_KILL, ice)])
    }

    @Test func castOutcomes() {
        let f = RaidSoundFeed()
        #expect(cast(f, .ok, weakness: true, damage: 12) == [moment(RRSFX_RAID_CAST_HIT, fire, true)])
        #expect(cast(f, .noPower, weakness: false) == [moment(RRSFX_RAID_CAST_NO_POWER)])
        #expect(cast(f, .ok, damage: 0).isEmpty)
        #expect(cast(f, .noTarget, damage: 12).isEmpty)
        #expect(cast(f, .ok, element: nil, damage: 12).isEmpty) // an interrupt or a potion
    }

    @Test func hurtAndTargeted() {
        let f = RaidSoundFeed()
        var h = RRHurt(); h.damage = 20
        #expect(f.hurt(h, mySlot: 0) == [moment(RRSFX_RAID_HIT_ON_ME)])
        var b = RRHurt(); b.blocked = true
        #expect(f.hurt(b, mySlot: 0) == [moment(RRSFX_RAID_CAST_BLOCKED)])
        var d = RRHurt(); d.dodged = true; d.damage = 5
        #expect(f.hurt(d, mySlot: 0) == [moment(RRSFX_RAID_CAST_BLOCKED)])
        #expect(f.hurt(RRHurt(), mySlot: 0).isEmpty)
        var g = RRHurt(); g.damage = 20; g.guardSlot = 2 // slot 1 guarded me
        #expect(f.hurt(g, mySlot: 0) == [moment(RRSFX_RAID_CAST_BLOCKED)])
        g.guardSlot = 1 // I am the guard
        #expect(f.hurt(g, mySlot: 0) == [moment(RRSFX_RAID_HIT_ON_ME)])
        #expect(f.targeted() == [moment(RRSFX_RAID_TARGETED)])
    }

    @Test func healAndLoot() {
        let f = RaidSoundFeed()
        var h = RRHealed(); h.fromSlot = 0; h.toSlot = 1; h.amount = 10
        #expect(f.healed(h, mySlot: 0) == [moment(RRSFX_RAID_CAST_HEAL)])
        h.fromSlot = 1; h.toSlot = 0
        #expect(f.healed(h, mySlot: 0) == [moment(RRSFX_RAID_CAST_HEAL)])
        h.amount = 0
        #expect(f.healed(h, mySlot: 0).isEmpty)
        h.amount = 10; h.fromSlot = 1; h.toSlot = 2
        #expect(f.healed(h, mySlot: 0).isEmpty)
        #expect(f.itemAwarded(mine: true) == [moment(RRSFX_RAID_LOOT_PICKUP)])
        #expect(f.itemAwarded(mine: false).isEmpty)
    }

    @Test func phaseRunStartAndBoss() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
        #expect(phase(f, .room, 0).isEmpty)
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .boss, 3, kind: .boss) == [moment(RRSFX_RAID_BOSS_ENTER)])
        #expect(phase(f, .room, 0).isEmpty)
    }

    @Test func lateJoinPlaysNoStaleRoom() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(phase(f, .room, 2, kind: .boss).isEmpty)
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 3).isEmpty)
    }

    @Test func reconnectStateBeforePhase() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .boss, 4, kind: .boss).isEmpty)
        #expect(phase(f, .room, 5).isEmpty)
        #expect(phase(f, .boss, 6, kind: .boss) == [moment(RRSFX_RAID_BOSS_ENTER)])
    }

    @Test func resultsOncePerRoom() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(results(f, 0).isEmpty) // no room seen start in this connection
        #expect(phase(f, .lobby).isEmpty)
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
        #expect(phase(f, .room, 1).isEmpty)
        #expect(results(f, 1) == [moment(RRSFX_RAID_ROOM_CLEARED)])
        #expect(results(f, 1).isEmpty)
    }

    @Test func normalRunPlaysEveryResult() {
        let f = RaidSoundFeed()
        f.reset()
        #expect(phase(f, .lobby).isEmpty)
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
        #expect(results(f, 0) == [moment(RRSFX_RAID_ROOM_CLEARED)]) // the first room's clear
        #expect(results(f, 0).isEmpty) // sent again (someone continued)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(results(f, 1) == [moment(RRSFX_RAID_ROOM_CLEARED)])
        #expect(phase(f, .boss, 2, kind: .boss) == [moment(RRSFX_RAID_BOSS_ENTER)])
        #expect(results(f, 2) == [moment(RRSFX_RAID_ROOM_CLEARED)])
        #expect(phase(f, .results, 2, kind: .boss, outcome: .victory) == [moment(RRSFX_RAID_RUN_WON)])
        // A fast run: room 0 clears and the party falls in room 1 before any State has arrived.
        f.reset()
        #expect(phase(f, .lobby).isEmpty)
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
        #expect(results(f, 0) == [moment(RRSFX_RAID_ROOM_CLEARED)])
        #expect(phase(f, .room, 1).isEmpty)
        #expect(phase(f, .results, 1, outcome: .defeat) == [moment(RRSFX_RAID_RUN_LOST)])
    }

    @Test func hostOrderWithoutLobby() { // a MonoGame host: Welcome then ROOM 0, no LOBBY (R21)
        let f = RaidSoundFeed()
        f.reset()
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
        #expect(results(f, 0) == [moment(RRSFX_RAID_ROOM_CLEARED)])
    }

    @Test func reconnectReplaysNoResults() {
        let f = RaidSoundFeed()
        f.reset() // reconnect while room 2's results are open
        #expect(state(f, hp: [0]).isEmpty) // State lands before the replay
        #expect(phase(f, .room, 2).isEmpty) // the replayed PhaseChange
        #expect(results(f, 2).isEmpty) // the replayed RoomResults
        #expect(phase(f, .room, 3).isEmpty)
        #expect(results(f, 3) == [moment(RRSFX_RAID_ROOM_CLEARED)]) // a room this connection saw start
        f.reset() // reconnect while room 0's results are open
        #expect(state(f, hp: [0]).isEmpty)
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)]) // replays (accepted, ruling R10)
        #expect(results(f, 0) == [moment(RRSFX_RAID_ROOM_CLEARED)]) // replays too (accepted, ruling R21)
        f.reset() // reconnect into the run's results
        #expect(state(f, hp: [0]).isEmpty)
        #expect(phase(f, .results, 4, kind: .boss, outcome: .victory).isEmpty)
        #expect(results(f, 4).isEmpty)
        f.reset() // reconnect mid-room, then the party really falls
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 2).isEmpty)
        #expect(phase(f, .results, 2, outcome: .defeat) == [moment(RRSFX_RAID_RUN_LOST)])
    }

    @Test func runEnd() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(phase(f, .results, outcome: .victory) == [moment(RRSFX_RAID_RUN_WON)])
        #expect(phase(f, .results, outcome: .victory).isEmpty)
        f.reset()
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(phase(f, .results, outcome: .defeat) == [moment(RRSFX_RAID_RUN_LOST)])
        f.reset()
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(phase(f, .results, outcome: .ended).isEmpty)
    }

    @Test func lobbyResets() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [100]).isEmpty)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(phase(f, .results, outcome: .victory) == [moment(RRSFX_RAID_RUN_WON)])
        #expect(phase(f, .lobby).isEmpty)
        #expect(phase(f, .room, 0) == [moment(RRSFX_RAID_RUN_START)])
    }

    @Test func newRoomRebaselinesMonsters() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: [0]).isEmpty)
        #expect(phase(f, .room, 1).isEmpty)
        #expect(state(f, hp: [100, 100]).isEmpty)
        #expect(state(f, hp: [0, 100]) == [moment(RRSFX_RAID_MONSTER_DEATH)])
    }

    @Test func tooManyMonstersIsSafe() {
        let f = RaidSoundFeed()
        #expect(state(f, hp: Array(repeating: 100, count: 40)).isEmpty)
        let m = state(f, enraged: true, life: .unconscious, hp: Array(repeating: 0, count: 40), now: 10)
        #expect(!m.isEmpty && m.count <= Int(RRSFX_RAID_MAX_CUES))
    }

    @Test func absentHeroLifeIsNotAKnockOut() {
        let f = RaidSoundFeed()
        var s = RRState()
        s.monsters = [RRMonsterState()]
        #expect(f.state(s, mySlot: 3, nowMs: 0).isEmpty)
        #expect(f.state(s, mySlot: 3, nowMs: 10).isEmpty)
    }

    @Test func hostSplashDeathAndHeal() {
        var died = rrsfx_host_event()
        died.type = RaidHostSound.type("MonsterDied")
        died.cause_cast = true // TableHost: every cause but "poison" is in the cast's kills
        #expect(RaidHostSound.moments(died).isEmpty)
        var landed = rrsfx_host_event()
        landed.type = RaidHostSound.type("AbilityLanded")
        #expect(RaidHostSound.moments(landed).isEmpty) // a monster's heal: no hero struck
        landed.hits = 1
        #expect(RaidHostSound.moments(landed) == [moment(RRSFX_RAID_MONSTER_ABILITY)])
    }

    @Test func hostCastLandedFireWeakness() {
        var e = rrsfx_host_event()
        e.type = RaidHostSound.type("CastLanded")
        e.element = RaidHostSound.element("fire")
        e.attack = true
        e.weakness = true
        #expect(RaidHostSound.moments(e) == [moment(RRSFX_RAID_CAST_HIT, fire, true)])
        #expect(RaidHostSound.type("Splash") == -1)
    }

    @Test func directorRaidStartsTheCue() {
        let d = SoundDirector()
        d.raid(moment(RRSFX_RAID_RUN_START), now: 0)
        let cmds = d.drain().filter { $0.op == .start }
        #expect(cmds.contains { $0.cueID == "sting.run_start" })
    }
}
