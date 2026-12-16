// The host's Raid moments: one Raid rules event (cpp/rules drainEvents) -> the Raid cues the Director plays.
// Stateless and pure; every event of the room counts, host bots included. The hosts parse the rules' JSON and hand
// over a HostEvent, so rrsfx never links the rules.
#pragma once
#include "rrsfx/Sfx.h"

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
// heal); MonsterDied (causeCard); MonsterAttack (damage, protectedHit = blocked, dodged or a guard took it);
// Healed (caught = quality CAUGHT or PERFECT).
struct HostEvent {
    int type = -1;
    int element = 0;
    int kills = 0;
    int damage = 0;
    bool weakness = false, attack = false, heal = false, runStart = false, boss = false, protectedHit = false,
         caught = false, causeCard = false;
};

RaidMoments hostMoments(const HostEvent& e);

} // namespace rrsfx
