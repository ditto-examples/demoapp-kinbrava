#pragma once
#include "../../third_party/nlohmann/json.hpp"
#include "rrraid.h"
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>
#include <memory>
#include <optional>
#include <set>
#include <string>
#include <vector>

namespace raid {
using Json = nlohmann::json;
using Time = int64_t;
using std::max;
using std::min;
using std::optional;
using std::string;
using std::vector;
inline int num(const Json& data, const char* key, int fallback = 0) { return data.value(key, fallback); }
inline Time ms(const Json& data, const char* key, Time fallback = 0) { return data.value(key, fallback); }
inline string str(const Json& data, const char* key, string fallback = {}) {
    auto p = data.find(key);
    return p != data.end() && p->is_string() ? p->get<string>() : fallback;
}
inline bool flag(const Json& data, const char* key) { return data.value(key, false); }
inline const Json& array(const Json& data, const char* key) {
    static const Json empty = Json::array();
    auto p = data.find(key);
    return p == data.end() ? empty : *p;
}
inline Json nullable(const optional<string>& value) { return value ? Json(*value) : Json(nullptr); }
inline optional<string> optstr(const Json& data, const char* key) {
    auto p = data.find(key);
    return p != data.end() && p->is_string() ? optional<string>(p->get<string>()) : std::nullopt;
}
inline const Json* find_def(const Json& defs, const string& id) {
    for (const auto& d : defs)
        if (d.at("id") == id)
            return &d;
    return nullptr;
}
inline const Json* wire_def(const Json& defs, int id) {
    for (const auto& d : defs)
        if (d.at("wireId") == id)
            return &d;
    return nullptr;
}
struct Random {
    uint64_t state;
    uint64_t next() {
        auto z = state += UINT64_C(0x9E3779B97F4A7C15);
        z = (z ^ (z >> 30)) * UINT64_C(0xBF58476D1CE4E5B9);
        z = (z ^ (z >> 27)) * UINT64_C(0x94D049BB133111EB);
        return z ^ (z >> 31);
    }
    uint64_t below(uint64_t n) {
        if (!n)
            throw std::invalid_argument("Empty random range");
        uint64_t r, limit = UINT64_MAX - UINT64_MAX % n;
        do {
            r = next();
        } while (r >= limit);
        return r % n;
    }
    Time between(Time a, Time b) {
        if (b < a) throw std::invalid_argument("Empty random range");
        auto span = uint64_t(b) - uint64_t(a) + 1;
        return span == 0 ? Time(next()) : Time(uint64_t(a) + below(span));
    }
    template <class T> vector<T> shuffle(vector<T> v) {
        for (size_t i = v.size(); i > 1; --i)
            std::swap(v[i - 1], v[below(i)]);
        return v;
    }
};
struct Stats {
    int damage = 0, healing = 0, saves = 0;
    Json json() const { return {{"damage", damage}, {"healing", healing}, {"saves", saves}}; }
};
struct Seat {
    string id, cls;
    int hp = 0, maxHp = 0, power = 0, lastHit = -1, interrupts = 0;
    Time anchor = 0, unconsciousUntil = 0, paused = 0, awaySince = 0, block = 0, dodge = 0, guardUntil = 0,
         taunt = 0;
    bool dead = false, away = false;
    optional<string> guard, vote;
    vector<string> deck;
    vector<int> belt;
    Stats room, run;
    bool up() const { return hp > 0 && !dead; }
    bool unconscious() const { return hp <= 0 && !dead; }
    bool active() const { return up() && !away; }
};
struct Setup {
    string by;
    Time at;
};
struct Poison {
    string by;
    Time at, next, until;
    int perTick;
};
struct Monster {
    const Json* def;
    int hp, maxHp, markPct = 0, uses = 0;
    Time cycle, attack, freezeUntil = 0, nextAbility = 0;
    bool recovered = false, phaseTwo = false;
    optional<Setup> frozenBy, ice, mark, lastAttack;
    optional<Poison> poison;
    Monster(const Json& d, int health, Time origin, Time firstAttack)
        : def(&d), hp(health), maxHp(health), cycle(origin), attack(firstAttack) {}
};
struct Heal {
    int id;
    string from, to;
    Time end;
};
struct Loot {
    int id;
    const Json* def;
    optional<string> owner;
};
struct Tell {
    int monster, ability;
    optional<string> target;
    Time start, end, counted;
    Json json() const {
        return {{"monsterIndex", monster},
                {"abilityWireId", ability},
                {"targetId", nullable(target)},
                {"startMs", start},
                {"landsAtMs", end}};
    }
};
struct Results {
    Time opened = 0;
    bool last = false, host = false;
    std::set<string> continued;
    Json values, room, run;
};
class Room {
    friend struct PracticeRaid;
  public:
    Room(Json b, int64_t seed) : balance(std::move(b)), rng{uint64_t(seed)} {
        auto& p = balance.at("difficulties");
        for (auto key : {"easy", "normal", "hard"})
            (void)p.at(key);
    }
    Json command(const Json&);
    Json sampleHit(const Json &request, bool poisonTick);

  private:
    Json balance;
    Random rng;
    vector<Seat> seats;
    vector<Monster> monsters;
    vector<Heal> heals;
    vector<Loot> items;
    vector<const Json*> gruntPool, elitePool, grunts, elites;
    vector<Json> events;
    optional<Results> results;
    optional<Tell> tell;
    Time quiet = 0, startTime = 0, runTime = 0;
    optional<Time> lastTell, cleared;
    int nextCatch = 1, nextLoot = 1, roomIndex = 0, roomDowns = 0, totalDowns = 0, roomPct = 100,
        scaledFor = 1;
    int score = 0, combos = 0, initialScore = 0, initialCombos = 0;
    bool started = false, lost = false, won = false, ended = false, enraged = false, office = false;
    string difficulty = "normal", kind = "normal";
    optional<string> currentWing, locked;
    Json pending = nullptr;
    const Json& profile() const {
        return office ? balance.at("specialRuns").at("ditto_office")
                      : balance.at("difficulties").at(difficulty);
    }
    const Json& raid() const { return balance.at("raid"); }
    bool over() const { return ended || lost || won; }
    bool between() const { return results && !results->last && !over(); }
    Time held(Time t) const { return between() ? results->opened : t; }
    string wing() const;
    int headCount() const;
    int roomCount() const { return int(profile().at("rooms").size()) + 1; }
    int partyPct(const char*, int) const;
    Time clockLength() const { return ms(profile(), kind == "boss" ? "bossClockMs" : "roomClockMs"); }
    Time reviveWindow() const;
    int maxHp(const Json&, int) const;
    const Json& bracket(int) const;
    Time attackDelay(int);
    Time abilityInterval() const;
    int power(const Seat&, Time) const;
    Seat* seat(const string&);
    bool addPlayer(const string&, const string&, Time);
    void tally();
    void hostPick(optional<string>);
    void reset(Time);
    void start(Time, optional<string>);
    bool tick(Time);
    void away(Seat&, bool, Time);
    std::pair<string, bool> weakness(const Monster&, Time) const;
    Json view(Time) const;
    Json props() const;
    Json runRecord(const Json& request);
    Json resultView(Time) const;
    void leaveResults(Time);
    void checkClear(Time);
    void addPoints(int p) {
        score += kind == "elite" ? p * num(balance.at("scoring"), "eliteRoomPct") / 100 : p;
    }
    int killPoints(const Monster&, Time) const;
    void credit(const string&, int, int = 0, int = 0);
    void knockDown(Seat&, Time);
    Json cast(const string&, int, Time, int, optional<string>);
    bool pay(Seat&, const Json&, Time);
    Json attack(Seat&, const Json&, Time, int);
    Json support(Seat&, const Json&, Time, optional<string>);
    int heal(Seat&, int, optional<string>, optional<string>);
    int resolve(Heal, const string&);
    bool claim(Seat&, int);
    void tickPoison(int, Time);
    Json useItem(Seat&, const Json&, optional<string>, Time);
    void hitMonster(int, Seat&, const Json&, Time, Json&, bool *backstabbed = nullptr);
    Json strike(int, Seat&, int, bool, Time);
    void basicAttack(int, Time);
    int abilityDamage(const Json&, int) const;
    optional<Tell> currentTell(Time) const;
    void abilities(Time);
    void tellOver(int, Time);
    void phaseTwo(int);
    void land(const Tell&, Time);
    void emit(const char* type, Json e) {
        e["type"] = type;
        events.push_back(std::move(e));
    }
};
inline Json outcome(const string& status, int wire) { return {{"status", status}, {"cardWireId", wire}}; }
} // namespace raid
