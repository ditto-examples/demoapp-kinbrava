#include "TestMain.h"
#include "rrsfx/Raid.h"

#include "rrraid.h"
#include "../../rules/third_party/nlohmann/json.hpp"

#include <fstream>
#include <memory>
#include <set>
#include <string>

using namespace rrsfx;
using Json = nlohmann::json;

namespace {
HostEvent ev(HostType t) {
    HostEvent e;
    e.type = static_cast<int>(t);
    return e;
}
bool one(const RaidMoments& m, RaidKind k, int element = 0, bool weakness = false) {
    return m.count == 1 && m.items[0].kind == static_cast<int>(k) && m.items[0].element == element &&
           m.items[0].weakness == weakness;
}
const int kFire = 1;
} // namespace

TEST(roomStartedRunStartAndBoss) {
    HostEvent e = ev(HostType::RoomStarted);
    CHECK(hostMoments(e).count == 0);
    e.runStart = true;
    CHECK(one(hostMoments(e), RaidKind::RunStart));
    e.runStart = false;
    e.boss = true;
    CHECK(one(hostMoments(e), RaidKind::BossEnter));
    e.runStart = true;
    const RaidMoments both = hostMoments(e);
    CHECK(both.count == 2);
    CHECK(both.items[0].kind == static_cast<int>(RaidKind::RunStart));
    CHECK(both.items[1].kind == static_cast<int>(RaidKind::BossEnter));
}

TEST(castLandedAttackHitAndKill) {
    HostEvent e = ev(HostType::CastLanded);
    e.attack = true;
    e.element = kFire;
    e.weakness = true;
    CHECK(one(hostMoments(e), RaidKind::CastHit, kFire, true));
    e.kills = 2;
    CHECK(one(hostMoments(e), RaidKind::CastKill, kFire, false));
    e.heal = true; // an attack card that also heals (Holy Nova) is still an attack
    e.kills = 0;
    e.weakness = false;
    CHECK(one(hostMoments(e), RaidKind::CastHit, kFire, false));
}

TEST(castLandedSupportHealOrCast) {
    HostEvent e = ev(HostType::CastLanded);
    e.heal = true;
    CHECK(one(hostMoments(e), RaidKind::CastHeal));
    e.heal = false;
    CHECK(one(hostMoments(e), RaidKind::OwnCast));
}

TEST(cardDeathIsTheCastKills) {
    HostEvent e = ev(HostType::MonsterDied);
    e.causeCard = true;
    CHECK(hostMoments(e).count == 0);
    e.causeCard = false;
    CHECK(one(hostMoments(e), RaidKind::MonsterDeath));
}

TEST(monsterAttackBlockedHitOrNothing) {
    HostEvent e = ev(HostType::MonsterAttack);
    CHECK(hostMoments(e).count == 0);
    e.damage = 5;
    CHECK(one(hostMoments(e), RaidKind::HitOnMe));
    e.protectedHit = true;
    CHECK(one(hostMoments(e), RaidKind::CastBlocked));
    e.damage = 0;
    CHECK(one(hostMoments(e), RaidKind::CastBlocked));
}

TEST(abilityMoments) {
    CHECK(one(hostMoments(ev(HostType::AbilityTelegraph)), RaidKind::Targeted));
    CHECK(one(hostMoments(ev(HostType::AbilityLanded)), RaidKind::MonsterAbility));
    CHECK(one(hostMoments(ev(HostType::AbilityInterrupted)), RaidKind::CastBlocked));
}

TEST(healedOnlyWhenCaught) {
    HostEvent e = ev(HostType::Healed);
    CHECK(hostMoments(e).count == 0);
    e.caught = true;
    CHECK(one(hostMoments(e), RaidKind::CastHeal));
}

TEST(heroItemLootRoom) {
    CHECK(one(hostMoments(ev(HostType::HeroDown)), RaidKind::KnockedOut));
    CHECK(one(hostMoments(ev(HostType::ItemUsed)), RaidKind::OwnCast));
    CHECK(one(hostMoments(ev(HostType::LootClaimed)), RaidKind::LootPickup));
    CHECK(one(hostMoments(ev(HostType::RoomCleared)), RaidKind::RoomCleared));
}

TEST(enrageAndPhaseTwo) {
    CHECK(one(hostMoments(ev(HostType::Enraged)), RaidKind::Enrage));
    CHECK(one(hostMoments(ev(HostType::PhaseTwo)), RaidKind::Enrage));
}

TEST(recoveredHeals) { CHECK(one(hostMoments(ev(HostType::MonsterRecovered)), RaidKind::CastHeal)); }

TEST(runEnd) {
    CHECK(one(hostMoments(ev(HostType::RaidWon)), RaidKind::RunWon));
    CHECK(one(hostMoments(ev(HostType::RaidLost)), RaidKind::RunLost));
}

TEST(unknownTypePlaysNothing) {
    CHECK(hostType("ResultsUpdated") == -1);
    CHECK(hostType("Splash") == -1);
    CHECK(hostType("") == -1);
    CHECK(hostType("CastLanded") == static_cast<int>(HostType::CastLanded));
    HostEvent e;
    e.type = 99;
    CHECK(hostMoments(e).count == 0);
    e.type = -1;
    CHECK(hostMoments(e).count == 0);
}

// Drives a real room and checks the strings the rules emit against the table here.
TEST(hostTypeNamesAreTheRulesNames) {
    std::ifstream file(RRSFX_BALANCE_JSON);
    CHECK(file.good());
    Json balance = Json::parse(file);
    const std::string bytes = balance.dump();
    std::unique_ptr<rr_raid, decltype(&rr_raid_destroy)> raid(
        rr_raid_create(bytes.data(), static_cast<int32_t>(bytes.size()), 7), rr_raid_destroy);
    CHECK(raid != nullptr);
    if (raid == nullptr) return;
    auto run = [&](Json q) {
        const std::string b = q.dump();
        std::unique_ptr<char, decltype(&rr_raid_free)> text(
            rr_raid_command(raid.get(), b.data(), static_cast<int32_t>(b.size())), rr_raid_free);
        CHECK(text != nullptr);
        Json reply = text ? Json::parse(text.get()) : Json::object();
        CHECK(!reply.contains("error"));
        return reply.contains("value") ? reply.at("value") : Json();
    };
    run({{"op", "addPlayer"}, {"id", "a"}, {"classId", "mage"}, {"nowMs", 0}});
    run({{"op", "drainEvents"}});
    run({{"op", "startRoom"}, {"nowMs", 0}});
    run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 1}});
    Json view = run({{"op", "view"}, {"nowMs", 0}});
    int wire = -1;
    for (auto& p : view.at("players"))
        if (p.at("id") == "a")
            for (int w : p.at("hand")) {
                for (auto& c : balance.at("cards"))
                    if (c.at("wireId") == w && (!c.contains("target") || c.at("target") == "monster") && wire < 0) wire = w;
            }
    CHECK(wire >= 0);
    run({{"op", "cast"}, {"id", "a"}, {"cardWireId", wire}, {"nowMs", 0}, {"monsterIndex", 0}});
    const Json events = run({{"op", "drainEvents"}});
    std::set<std::string> seen;
    for (auto& e : events) seen.insert(e.at("type").get<std::string>());
    CHECK(seen.count("MonsterDied") == 1 && seen.count("CastLanded") == 1);
    for (const char* name : {"RoomStarted", "CastLanded", "MonsterDied", "MonsterAttack", "AbilityTelegraph", "AbilityLanded",
                             "AbilityInterrupted", "Healed", "HeroDown", "ItemUsed", "LootClaimed", "RoomCleared", "Enraged",
                             "PhaseTwo", "MonsterRecovered", "RaidWon", "RaidLost"})
        CHECK(hostType(name) >= 0);
    // Every event the room emitted that the table names maps to the same type; the rest are not host moments.
    for (const std::string& s : seen)
        CHECK(hostType(s) >= 0 || s == "Splash" || s == "PoisonTick" || s == "CatchPrompt" || s == "HeroUp" ||
              s == "HeroDied" || s == "LootDropped" || s == "ResultsUpdated" || s == "RoomStarted");
}
