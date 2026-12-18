// The Raid moments the Director plays (RaidCue), from two detectors:
// - the host's: one Raid rules event (cpp/rules drainEvents) -> cues. Stateless and pure; every event of the room
//   counts, host bots included. The hosts parse the rules' JSON and hand over a HostEvent, so rrsfx never links the rules.
// - the phone's (PhoneRaid): one phone's feedback messages and State edges -> cues for its own hero.
#pragma once
#include "rrsfx/Sfx.h"

#include <cstdint>
#include <string_view>

namespace rrsfx {

constexpr int kMaxRaidCues = 8;
struct RaidMoments {
    RaidCue items[kMaxRaidCues];
    int count = 0;
};

enum class HostType {
    RoomStarted, CastLanded, MonsterDied, MonsterAttack, AbilityTelegraph, AbilityLanded, AbilityInterrupted, Healed,
    HeroDown, ItemUsed, LootClaimed, RoomCleared, Enraged, PhaseTwo, MonsterRecovered, RaidWon, RaidLost
};

// The HostType number for the rules' "type" string; -1 for any other (Splash, PoisonTick, ...: no moment).
int hostType(std::string_view rulesEventType);

// The fields each type reads: RoomStarted (runStart, boss = kind "boss"); CastLanded (element, weakness, kills, attack,
// heal); MonsterDied (causeCast = a death the cast's CastLanded kills already count: the hosts set it for every cause
// but "poison", since a card kill and a Steam Burst splash kill are both in the cast's kills); MonsterAttack (damage,
// protectedHit = blocked, dodged or a guard took it); AbilityLanded (hits = heroes struck; 0 for a monster's heal or a
// charge whose target left); Healed (caught = quality CAUGHT or PERFECT).
struct HostEvent {
    int type = -1;
    int element = 0;
    int kills = 0;
    int damage = 0;
    bool weakness = false, attack = false, heal = false, runStart = false, boss = false, protectedHit = false,
         caught = false, causeCast = false;
    int hits = 0;
};

RaidMoments hostMoments(const HostEvent& e);

// ── The phone's moments ───────────────────────────────────────────────────────────────────────────────────────────

// Proto enum numbers (proto/runeraid/v1/messages.proto), pinned by the Swift, Kotlin and C# tests.
constexpr int kCastOk = 1, kCastNoPower = 2;                                                  // CastOutcome
constexpr int kPhaseLobby = 1, kPhaseRoom = 2, kPhaseDoors = 3, kPhaseBoss = 4, kPhaseResults = 5; // Phase
constexpr int kRoomKindBoss = 4;                                                              // RoomKind
constexpr int kOutcomeDefeat = 1, kOutcomeEnded = 2, kOutcomeVictory = 3;                     // RaidOutcome
constexpr int kLifeUp = 1, kLifeUnconscious = 2, kLifeDead = 3;                               // HeroLife
// A death seen in State up to this long before my CastResult kill was that kill: the kill plays as a hit.
constexpr int kKillMatchMs = 500;
constexpr int kMaxMonsters = 16; // State monsters beyond this are ignored

// One phone's Raid moments for its own hero (bot-mode phones too). Messages always play; State edges need a baseline,
// so the first State after a reset only primes the gate and a rejoin never plays stale moments.
// - cast (CastResult): OK with damage > 0 -> CAST_KILL(element) when kills > 0, else CAST_HIT(element, weakness);
//   NO_POWER -> CAST_NO_POWER; anything else nothing. A kill adds credits; a death in State uses one silently.
// - hurt: protectedHit (dodged, blocked, or a guard that isn't me took it) -> CAST_BLOCKED; damage > 0 -> HIT_ON_ME.
// - targeted -> TARGETED; healed (I sent or got it, amount > 0) -> CAST_HEAL; item (mine) -> LOOT_PICKUP.
// - phase: LOBBY resets. ROOM/BOSS with a newer room index: RUN_START (index 0) and/or BOSS_ENTER (kind or phase
//   BOSS), and the monster baseline starts again. The first room seen since a reset with index > 0 only records the
//   index, whichever of State and PhaseChange came first (a late joiner or a reconnect: no stale room sound).
//   RESULTS: VICTORY -> RUN_WON, DEFEAT -> RUN_LOST, once per run, and only after a ROOM/BOSS phase since the reset
//   (a reconnect into the results gets RESULTS as its first phase: a replay, silent).
// - results (RoomResults): ROOM_CLEARED once per room index, only for a room whose start this connection saw happen
//   (after an earlier room, or room 0 with or without LOBBY). A reconnect's first room above 0 may already have its
//   results open and the host replays them: silent, whether or not a State primed the detector first. Priming plays no
//   part here. Accepted (R21): a reconnect while room 0's results are open replays ROOM_CLEARED, as RUN_START (R10).
// - state: enraged false -> true ENRAGE; my life UP -> UNCONSCIOUS KNOCKED_OUT; a monster's hp > 0 -> 0
//   MONSTER_DEATH unless my kill credit covers it.
// Fixed storage, no allocation; one per phone; not thread-safe.
class PhoneRaid {
public:
    void reset();
    RaidMoments cast(int outcome, int element, bool weakness, int damage, int kills, int64_t nowMs);
    RaidMoments hurt(int damage, bool protectedHit);
    RaidMoments targeted();
    RaidMoments healed(bool mine, int amount);
    RaidMoments item(bool mine);
    RaidMoments phase(int phase, int roomIndex, int roomKind, int outcome);
    RaidMoments results(int roomIndex);
    // monsterHpPct: one hp_pct per monster; NULL is 0 monsters; beyond kMaxMonsters ignored.
    RaidMoments state(bool enraged, int myLife, const int* monsterHpPct, int monsters, int64_t nowMs);

private:
    static constexpr int kMaxDeaths = 8; // unexplained deaths kept for kill matching
    bool primed_ = false;
    bool enraged_ = false;
    int life_ = 0;
    int hp_[kMaxMonsters] = {};
    int hpCount_ = -1; // -1: no baseline (the next State sets one)
    int lastRoom_ = -1;
    int lastResults_ = -1;
    int roomEdge_ = -1; // the room whose start this connection saw happen; -1 none
    bool runOver_ = false;
    int killCredit_ = 0;
    int64_t deaths_[kMaxDeaths] = {};
    int deathCount_ = 0;
};

} // namespace rrsfx
