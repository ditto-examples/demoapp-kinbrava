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
    e.causeCast = true;
    CHECK(hostMoments(e).count == 0);
    e.causeCast = false;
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
    HostEvent landed = ev(HostType::AbilityLanded);
    landed.hits = 2;
    CHECK(one(hostMoments(landed), RaidKind::MonsterAbility));
    CHECK(one(hostMoments(ev(HostType::AbilityInterrupted)), RaidKind::CastBlocked));
}

// A monster's heal ability (and a charge whose target left) lands with no hits: no hero was struck, no hit sound.
TEST(abilityLandedWithNoHitsIsSilent) {
    HostEvent e = ev(HostType::AbilityLanded);
    CHECK(hostMoments(e).count == 0);
    e.hits = 1;
    CHECK(one(hostMoments(e), RaidKind::MonsterAbility));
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

namespace {
// A real rr_raid room for the host tests below.
struct Room {
    Json balance;
    std::unique_ptr<rr_raid, decltype(&rr_raid_destroy)> raid{nullptr, rr_raid_destroy};
    Room() {
        std::ifstream file(RRSFX_BALANCE_JSON);
        balance = Json::parse(file);
        const std::string bytes = balance.dump();
        raid.reset(rr_raid_create(bytes.data(), static_cast<int32_t>(bytes.size()), 7));
    }
    Json run(Json q) {
        const std::string b = q.dump();
        std::unique_ptr<char, decltype(&rr_raid_free)> text(
            rr_raid_command(raid.get(), b.data(), static_cast<int32_t>(b.size())), rr_raid_free);
        CHECK(text != nullptr);
        Json reply = text ? Json::parse(text.get()) : Json::object();
        CHECK(!reply.contains("error"));
        return reply.contains("value") ? reply.at("value") : Json();
    }
    Json hand(const std::string& id, long long now) {
        const Json view = run({{"op", "view"}, {"nowMs", now}});
        for (auto& p : view.at("players"))
            if (p.at("id") == id) return p.at("hand");
        return Json::array();
    }
    int cheapestAttack(const std::string& id, long long now) {
        int best = -1, bestCost = 0;
        for (int w : hand(id, now))
            for (auto& c : balance.at("cards"))
                if (c.at("wireId") == w && (!c.contains("target") || c.at("target") == "monster") &&
                    (best < 0 || c.at("cost").get<int>() < bestCost)) {
                    best = w;
                    bestCost = c.at("cost").get<int>();
                }
        return best;
    }
    // Rotates the deck with attack casts until `wire` is in the hand (as cpp/rules RaidEventsTest's bring).
    long long bring(const std::string& id, int wire, long long now) {
        for (int step = 0; step < 12; ++step) {
            for (int w : hand(id, now))
                if (w == wire) return now;
            now += 3000;
            run({{"op", "cast"}, {"id", id}, {"cardWireId", cheapestAttack(id, now)}, {"nowMs", now}, {"monsterIndex", 0}});
            run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 1000000}});
        }
        CHECK(false);
        return now;
    }
};

// One drained rules event as both hosts read it (Swift TableHost.hostSoundEvent, MonoGame RaidHostSounds.From).
HostEvent asHost(const Json& e) {
    HostEvent h;
    h.type = hostType(e.at("type").get<std::string>());
    if (h.type == static_cast<int>(HostType::CastLanded)) {
        h.attack = e.value("attack", false);
        h.kills = e.value("kills", 0);
        h.heal = e.value("heal", false);
    } else if (h.type == static_cast<int>(HostType::MonsterDied)) {
        h.causeCast = e.value("cause", "") != "poison";
    }
    return h;
}
int deathCues(const Json& events) {
    int n = 0;
    for (auto& e : events) {
        const RaidMoments m = hostMoments(asHost(e));
        for (int i = 0; i < m.count; ++i)
            if (m.items[i].kind == static_cast<int>(RaidKind::MonsterDeath) ||
                m.items[i].kind == static_cast<int>(RaidKind::CastKill))
                ++n;
    }
    return n;
}
} // namespace

// A Steam Burst splash kill: the rules emit MonsterDied cause "splash" and count the kill in the cast's CastLanded
// kills, so the host plays one death (the cast's CAST_KILL), not two.
TEST(steamBurstSplashKillPlaysOneDeath) {
    Room room;
    CHECK(room.raid != nullptr);
    if (room.raid == nullptr) return;
    room.run({{"op", "addPlayer"}, {"id", "a"}, {"classId", "mage"}, {"nowMs", 0}});
    room.run({{"op", "addPlayer"}, {"id", "b"}, {"classId", "mage"}, {"nowMs", 0}});
    room.run({{"op", "startRoom"}, {"nowMs", 0}});
    // A mage's frost_lance (ice, 202) then the other seat's firebolt (fire, 201): STEAM_BURST.
    long long now = room.bring("a", 202, 0);
    now = room.bring("b", 201, now);
    now = room.bring("a", 202, now);
    room.run({{"op", "setMonsterHpForTest"}, {"index", 1}, {"hp", 1}});
    room.run({{"op", "setMonsterHpForTest"}, {"index", 0}, {"hp", 100000}});
    room.run({{"op", "drainEvents"}});
    room.run({{"op", "cast"}, {"id", "a"}, {"cardWireId", 202}, {"nowMs", now}, {"monsterIndex", 0}});
    room.run({{"op", "cast"}, {"id", "b"}, {"cardWireId", 201}, {"nowMs", now + 100}, {"monsterIndex", 0}});
    const Json events = room.run({{"op", "drainEvents"}});
    bool splashDeath = false;
    for (auto& e : events) splashDeath = splashDeath || (e.at("type") == "MonsterDied" && e.at("cause") == "splash");
    CHECK(splashDeath);
    CHECK(deathCues(events) == 1);
}
