#include "rrsfx/Raid.h"

namespace rrsfx {
namespace {
constexpr const char* kNames[] = {"RoomStarted",      "CastLanded",   "MonsterDied",      "MonsterAttack", "AbilityTelegraph",
                                  "AbilityLanded",    "AbilityInterrupted", "Healed",     "HeroDown",      "ItemUsed",
                                  "LootClaimed",      "RoomCleared",  "Enraged",          "PhaseTwo",      "MonsterRecovered",
                                  "RaidWon",          "RaidLost"};

void add(RaidMoments& m, RaidKind kind, int element = 0, bool weakness = false) {
    if (m.count >= kMaxRaidCues) return;
    RaidCue& c = m.items[m.count++];
    c.kind = static_cast<int>(kind);
    c.element = element;
    c.weakness = weakness;
}
} // namespace

int hostType(std::string_view name) {
    for (int i = 0; i < static_cast<int>(sizeof kNames / sizeof kNames[0]); ++i)
        if (name == kNames[i]) return i;
    return -1;
}

RaidMoments hostMoments(const HostEvent& e) {
    RaidMoments m;
    switch (e.type) {
    case static_cast<int>(HostType::RoomStarted):
        if (e.runStart) add(m, RaidKind::RunStart);
        if (e.boss) add(m, RaidKind::BossEnter);
        break;
    case static_cast<int>(HostType::CastLanded):
        if (e.attack) {
            if (e.kills > 0) add(m, RaidKind::CastKill, e.element);
            else add(m, RaidKind::CastHit, e.element, e.weakness);
        } else {
            add(m, e.heal ? RaidKind::CastHeal : RaidKind::OwnCast);
        }
        break;
    case static_cast<int>(HostType::MonsterDied):
        if (!e.causeCast) add(m, RaidKind::MonsterDeath); // a cast's kill (card or splash): its CAST_KILL has the death
        break;
    case static_cast<int>(HostType::MonsterAttack):
        if (e.protectedHit) add(m, RaidKind::CastBlocked);
        else if (e.damage > 0) add(m, RaidKind::HitOnMe);
        break;
    case static_cast<int>(HostType::AbilityTelegraph): add(m, RaidKind::Targeted); break;
    case static_cast<int>(HostType::AbilityLanded):
        if (e.hits > 0) add(m, RaidKind::MonsterAbility); // a heal or a fizzled charge struck nobody
        break;
    case static_cast<int>(HostType::AbilityInterrupted): add(m, RaidKind::CastBlocked); break;
    case static_cast<int>(HostType::Healed):
        if (e.caught) add(m, RaidKind::CastHeal); // otherwise the cast already played
        break;
    case static_cast<int>(HostType::HeroDown): add(m, RaidKind::KnockedOut); break;
    case static_cast<int>(HostType::ItemUsed): add(m, RaidKind::OwnCast); break;
    case static_cast<int>(HostType::LootClaimed): add(m, RaidKind::LootPickup); break;
    case static_cast<int>(HostType::RoomCleared): add(m, RaidKind::RoomCleared); break;
    case static_cast<int>(HostType::Enraged):
    case static_cast<int>(HostType::PhaseTwo): add(m, RaidKind::Enrage); break;
    case static_cast<int>(HostType::MonsterRecovered): add(m, RaidKind::CastHeal); break;
    case static_cast<int>(HostType::RaidWon): add(m, RaidKind::RunWon); break;
    case static_cast<int>(HostType::RaidLost): add(m, RaidKind::RunLost); break;
    default: break;
    }
    return m;
}

} // namespace rrsfx
