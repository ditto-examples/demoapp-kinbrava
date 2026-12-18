// The phone's Raid moments (PhoneRaid). These vectors are copied exactly into the Swift (RaidSoundFeedTests) and
// Kotlin (RaidSoundFeedTest) feeds.
#include "TestMain.h"
#include "rrsfx/Raid.h"

using namespace rrsfx;

namespace {
const int kFire = 2, kIce = 3; // RRFX_ELEMENT_*
const int kNormal = 1;         // ROOM_KIND_NORMAL

bool none(const RaidMoments& m) { return m.count == 0; }
bool one(const RaidMoments& m, RaidKind k, int element = 0, bool weakness = false) {
    return m.count == 1 && m.items[0].kind == static_cast<int>(k) && m.items[0].element == element &&
           m.items[0].weakness == weakness;
}
RaidMoments state(PhoneRaid& p, bool enraged, int life, std::initializer_list<int> hp, int64_t now = 0) {
    return p.state(enraged, life, hp.begin(), static_cast<int>(hp.size()), now);
}
} // namespace

TEST(protoNumbersMatchMessagesProto) {
    CHECK(kCastOk == 1 && kCastNoPower == 2);
    CHECK(kPhaseLobby == 1 && kPhaseRoom == 2 && kPhaseDoors == 3 && kPhaseBoss == 4 && kPhaseResults == 5);
    CHECK(kRoomKindBoss == 4);
    CHECK(kOutcomeDefeat == 1 && kOutcomeEnded == 2 && kOutcomeVictory == 3);
    CHECK(kLifeUp == 1 && kLifeUnconscious == 2 && kLifeDead == 3);
    CHECK(kKillMatchMs == 500 && kMaxMonsters == 16);
}

TEST(firstStatePrimesEdges) {
    PhoneRaid p;
    p.reset();
    CHECK(none(state(p, true, kLifeUnconscious, {0, 50})));
    CHECK(none(state(p, true, kLifeUnconscious, {0, 50})));
}

TEST(stateEdgesPlayOnce) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {100, 100})));
    const RaidMoments m = state(p, true, kLifeUnconscious, {0, 100});
    CHECK(m.count == 3);
    CHECK(m.items[0].kind == static_cast<int>(RaidKind::Enrage));
    CHECK(m.items[1].kind == static_cast<int>(RaidKind::KnockedOut));
    CHECK(m.items[2].kind == static_cast<int>(RaidKind::MonsterDeath));
    CHECK(none(state(p, true, kLifeUnconscious, {0, 100})));
}

TEST(myCastKillCreditsTheDeath) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {100, 100}, 0)));
    CHECK(one(p.cast(kCastOk, kFire, false, 40, 1, 10), RaidKind::CastKill, kFire));
    CHECK(none(state(p, false, kLifeUp, {0, 100}, 100)));
}

TEST(deathBeforeCastResultPlaysTheHitOnly) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {100, 100}, 0)));
    CHECK(one(state(p, false, kLifeUp, {0, 100}, 0), RaidKind::MonsterDeath));
    CHECK(one(p.cast(kCastOk, kIce, false, 30, 1, 200), RaidKind::CastHit, kIce));
    // The same at t=600 (another reset run): too late to be that death, so the kill plays.
    p.reset();
    CHECK(none(state(p, false, kLifeUp, {100, 100}, 0)));
    CHECK(one(state(p, false, kLifeUp, {0, 100}, 0), RaidKind::MonsterDeath));
    CHECK(one(p.cast(kCastOk, kIce, false, 30, 1, 600), RaidKind::CastKill, kIce));
}

TEST(castOutcomes) {
    PhoneRaid p;
    CHECK(one(p.cast(kCastOk, kFire, true, 12, 0, 0), RaidKind::CastHit, kFire, true));
    CHECK(one(p.cast(kCastNoPower, kFire, false, 0, 0, 0), RaidKind::CastNoPower));
    CHECK(none(p.cast(kCastOk, kFire, false, 0, 0, 0)));
    CHECK(none(p.cast(4, kFire, false, 12, 0, 0))); // NO_TARGET
}

TEST(hurtAndTargeted) {
    PhoneRaid p;
    CHECK(one(p.hurt(20, false), RaidKind::HitOnMe));
    CHECK(one(p.hurt(0, true), RaidKind::CastBlocked));
    CHECK(none(p.hurt(0, false)));
    CHECK(one(p.targeted(), RaidKind::Targeted));
}

TEST(healAndLoot) {
    PhoneRaid p;
    CHECK(one(p.healed(true, 10), RaidKind::CastHeal));
    CHECK(none(p.healed(true, 0)));
    CHECK(none(p.healed(false, 10)));
    CHECK(one(p.item(true), RaidKind::LootPickup));
    CHECK(none(p.item(false)));
}

TEST(phaseRunStartAndBoss) {
    PhoneRaid p;
    p.reset();
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
    CHECK(none(p.phase(kPhaseRoom, 0, kNormal, 0)));
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(one(p.phase(kPhaseBoss, 3, kRoomKindBoss, 0), RaidKind::BossEnter));
    CHECK(none(p.phase(kPhaseRoom, 0, kNormal, 0))); // an older index
}

TEST(lateJoinPlaysNoStaleRoom) {
    PhoneRaid p;
    p.reset();
    CHECK(none(p.phase(kPhaseRoom, 2, kRoomKindBoss, 0)));
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 3, kNormal, 0)));
}

TEST(reconnectStateBeforePhase) {
    PhoneRaid p;
    p.reset();
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseBoss, 4, kRoomKindBoss, 0)));
    CHECK(none(p.phase(kPhaseRoom, 5, kNormal, 0)));
    CHECK(one(p.phase(kPhaseBoss, 6, kRoomKindBoss, 0), RaidKind::BossEnter));
}

TEST(resultsOncePerRoom) {
    PhoneRaid p;
    p.reset();
    CHECK(none(p.results(0))); // no room seen start in this connection
    CHECK(none(p.phase(kPhaseLobby, 0, 0, 0)));
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.results(1), RaidKind::RoomCleared));
    CHECK(none(p.results(1)));
}

// A normal run plays every clear and the sting, the first room's clear included, State or not.
TEST(normalRunPlaysEveryResult) {
    PhoneRaid p;
    p.reset();
    CHECK(none(p.phase(kPhaseLobby, 0, 0, 0)));
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
    CHECK(one(p.results(0), RaidKind::RoomCleared)); // the first room's clear
    CHECK(none(p.results(0)));                       // sent again (someone continued)
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.results(1), RaidKind::RoomCleared));
    CHECK(one(p.phase(kPhaseBoss, 2, kRoomKindBoss, 0), RaidKind::BossEnter));
    CHECK(one(p.results(2), RaidKind::RoomCleared));
    CHECK(one(p.phase(kPhaseResults, 2, kRoomKindBoss, kOutcomeVictory), RaidKind::RunWon));
    // A fast run: room 0 clears and the party falls in room 1 before any State has arrived.
    p.reset();
    CHECK(none(p.phase(kPhaseLobby, 0, 0, 0)));
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
    CHECK(one(p.results(0), RaidKind::RoomCleared));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.phase(kPhaseResults, 1, kNormal, kOutcomeDefeat), RaidKind::RunLost));
}

// A MonoGame host (RaidSession) sends Welcome then ROOM 0 with no LOBBY: room 0 still counts as a start seen (R21).
TEST(hostOrderWithoutLobby) {
    PhoneRaid p;
    p.reset(); // the Welcome
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
    CHECK(one(p.results(0), RaidKind::RoomCleared));
}

// A re-Welcome resets; the host replays PhaseChange and the open RoomResults on rr_ctrl while State comes on rr_live,
// so a State can prime the detector first. A replayed result is stale: it plays nothing.
TEST(reconnectReplaysNoResults) {
    PhoneRaid p;
    p.reset();                                       // reconnect while room 2's results are open
    CHECK(none(state(p, false, kLifeUp, {0})));      // State lands before the replay
    CHECK(none(p.phase(kPhaseRoom, 2, kNormal, 0))); // the replayed PhaseChange
    CHECK(none(p.results(2)));                       // the replayed RoomResults
    CHECK(none(p.phase(kPhaseRoom, 3, kNormal, 0)));
    CHECK(one(p.results(3), RaidKind::RoomCleared)); // a room this connection saw start
    p.reset();                                       // reconnect while room 0's results are open
    CHECK(none(state(p, false, kLifeUp, {0})));
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart)); // replays (accepted, ruling R10)
    CHECK(one(p.results(0), RaidKind::RoomCleared));                     // replays too (accepted, ruling R21)
    p.reset();                                       // reconnect into the run's results
    CHECK(none(state(p, false, kLifeUp, {0})));
    CHECK(none(p.phase(kPhaseResults, 4, kRoomKindBoss, kOutcomeVictory)));
    CHECK(none(p.results(4)));
    p.reset();                                       // reconnect mid-room, then the party really falls
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 2, kNormal, 0)));
    CHECK(one(p.phase(kPhaseResults, 2, kNormal, kOutcomeDefeat), RaidKind::RunLost));
}

TEST(runEnd) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.phase(kPhaseResults, 0, 0, kOutcomeVictory), RaidKind::RunWon));
    CHECK(none(p.phase(kPhaseResults, 0, 0, kOutcomeVictory)));
    p.reset();
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.phase(kPhaseResults, 0, 0, kOutcomeDefeat), RaidKind::RunLost));
    p.reset();
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(none(p.phase(kPhaseResults, 0, 0, kOutcomeEnded)));
}

TEST(lobbyResets) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {100})));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(one(p.phase(kPhaseResults, 0, 0, kOutcomeVictory), RaidKind::RunWon));
    CHECK(none(p.phase(kPhaseLobby, 0, 0, 0)));
    CHECK(one(p.phase(kPhaseRoom, 0, kNormal, 0), RaidKind::RunStart));
}

TEST(newRoomRebaselinesMonsters) {
    PhoneRaid p;
    CHECK(none(state(p, false, kLifeUp, {0})));
    CHECK(none(p.phase(kPhaseRoom, 1, kNormal, 0)));
    CHECK(none(state(p, false, kLifeUp, {100, 100})));
    CHECK(one(state(p, false, kLifeUp, {0, 100}), RaidKind::MonsterDeath));
}

TEST(tooManyMonstersIsSafe) {
    PhoneRaid p;
    int hp[40];
    for (int& h : hp) h = 100;
    CHECK(none(p.state(false, kLifeUp, hp, 40, 0)));
    for (int& h : hp) h = 0;
    const RaidMoments m = p.state(true, kLifeUnconscious, hp, 40, 10);
    CHECK(m.count > 0 && m.count <= kMaxRaidCues);
    CHECK(none(p.state(false, kLifeUp, nullptr, 3, 20))); // NULL with a count: no monsters
}

// A CastResult's kills come from the network: a huge count can't spin the loop or silence the room's later deaths.
TEST(hugeKillCountIsClamped) {
    PhoneRaid p;
    int hp[kMaxMonsters];
    for (int& h : hp) h = 100;
    CHECK(none(p.state(false, kLifeUp, hp, kMaxMonsters, 0)));
    CHECK(one(p.cast(kCastOk, kFire, false, 40, 2147483647, 10), RaidKind::CastKill, kFire));
    CHECK(one(p.cast(kCastOk, kFire, false, 40, 2147483647, 20), RaidKind::CastKill, kFire));
    for (int& h : hp) h = 0;
    CHECK(none(p.state(false, kLifeUp, hp, kMaxMonsters, 100))); // every death on the board was credited
    for (int& h : hp) h = 100;
    CHECK(none(p.state(false, kLifeUp, hp, kMaxMonsters, 200)));
    hp[0] = 0;
    CHECK(one(p.state(false, kLifeUp, hp, kMaxMonsters, 300), RaidKind::MonsterDeath)); // no credit left over
}
