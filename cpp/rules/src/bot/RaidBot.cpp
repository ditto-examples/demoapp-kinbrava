#include "../../third_party/nlohmann/json.hpp"
#include "rrraid_bot.h"
#include "../CardEffects.hpp"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <set>
#include <string>
#include <vector>

namespace {
float product(float a, float b) {
    volatile float rounded = a * b;
    return rounded;
}

using Words = std::vector<int64_t>;
using Json = nlohmann::json;
using std::string;
using std::vector;
template <class T, class Pred> const T *first(const vector<T> &items, Pred pred) {
    auto i = std::find_if(items.begin(), items.end(), pred);
    return i == items.end() ? nullptr : &*i;
}
struct Random {
    uint64_t state;
    uint64_t next() {
        uint64_t v = (state += UINT64_C(0x9E3779B97F4A7C15));
        v = (v ^ (v >> 30)) * UINT64_C(0xBF58476D1CE4E5B9);
        v = (v ^ (v >> 27)) * UINT64_C(0x94D049BB133111EB);
        return v ^ (v >> 31);
    }
    int64_t below(uint64_t n) {
        if (!n)
            throw std::invalid_argument("Raid bot random bound");
        uint64_t limit = UINT64_MAX - UINT64_MAX % n;
        uint64_t v;
        do {
            v = next();
        } while (v >= limit);
        return static_cast<int64_t>(v % n);
    }
    int64_t range(int64_t a, int64_t b) {
        return a + below(b - a + 1);
    }
    double unit() {
        return (next() >> 11) * (1.0 / 9007199254740992.0);
    }
};
int64_t bits(float f) {
    uint32_t v;
    std::memcpy(&v, &f, sizeof(v));
    return v;
}
struct Card {
    int id, cost, damage, element;
    bool attack, ally, self, all, block, dodge, guard, taunt, freeze, heal, revive, party, weak;
    cards::Effect effect;
};
struct Skill {
    int64_t reaction_min, reaction_max, read_min, read_max;
    int mistake, reserve, success;
    bool combos, saves, grabs;
    double accuracy_min, accuracy_max;
};
struct Ability {
    string kind;
    int damage;
    bool signature;
};
struct Profile {
    int damage, enrage;
    bool lethal;
};
int element(const string &word) {
    static const vector<string> names{"", "physical", "fire", "ice", "holy", "poison", "nature", "shadow"};
    auto it = std::find(names.begin(), names.end(), word);
    return it == names.end() ? 0 : int(it - names.begin());
}
struct Balance {
    std::map<int, Card> cards;
    std::map<int, Ability> abilities;
    std::map<int, Profile> levels, special;
    std::map<string, bool> saves;
    vector<int> potions, surges;
    std::set<int> recovery;
    std::array<Skill, 4> skills{};
    int max_power, refill, belt, interrupt, guard_pct, heal_below, low;
    int64_t drag_min, drag_max, aim_every, timeout;
    explicit Balance(const Json &j) {
        const auto &bots = j.at("bots"), &raid = j.at("raid"), &power = j.at("power");
        max_power = power.at("max");
        refill = power.at("refillPerSecond");
        belt = raid.at("beltSlots");
        interrupt = raid.at("interruptWireId");
        guard_pct = j.at("effects").at("guardDamagePct");
        heal_below = bots.at("healBelowPct");
        low = bots.at("lowHpPct");
        drag_min = bots.at("dragMinMs");
        drag_max = bots.at("dragMaxMs");
        aim_every = bots.at("aimEveryMs");
        timeout = bots.at("inFlightTimeoutMs");
        std::map<string, int> ids;
        for (const auto &x : j.at("cards")) {
            int id = x.at("wireId");
            auto t = x.value("target", string("monster"));
            cards[id] = {id,
                         x.at("cost"),
                         x.value("damage", 0),
                         element(x.value("element", string{})),
                         t == "monster",
                         t == "ally" || t == "allyOrSelf",
                         t == "self" || t == "allyOrSelf",
                         x.value("targetsAll", false),
                         x.value("blockMs", 0) > 0,
                         x.value("dodgeMs", 0) > 0,
                         x.value("guardMs", 0) > 0,
                         x.value("tauntMs", 0) > 0,
                         x.value("freezeMs", 0) > 0,
                         x.value("healCatch", false),
                         x.value("revive", false),
                         x.value("partyHealPct", 0) > 0,
                         x.value("alwaysWeakness", false),
                         cards::Effect::read(x, j.at("effects"))};
            ids[x.at("id").get<string>()] = id;
        }
        for (const auto &x : j.at("classes")) {
            bool save = false;
            for (const auto &id : x.at("deck")) {
                auto &c = cards.at(ids.at(id.get<string>()));
                save |= c.heal || c.revive;
            }
            saves[x.at("id").get<string>()] = save;
        }
        for (const auto &x : j.value("loot", Json::array())) {
            if (x.value("healPct", 0) > 0)
                potions.push_back(x.at("wireId"));
            if (x.value("refillPower", false))
                surges.push_back(x.at("wireId"));
        }
        for (const auto &x : j.value("abilities", Json::array()))
            abilities[x.at("wireId")] = {x.at("kind"), x.at("damage"), x.value("signature", false)};
        vector<string> levels_order{"easy", "normal", "hard"}, skill_order{"masher", "casual", "good", "expert"};
        auto profile = [](const Json &p) {
            return Profile{p.at("damagePct"), p.at("enrageDamagePct"), p.value("lethalSignature", false)};
        };
        auto difficulties = j.value("difficulties", Json::object());
        for (size_t n = 0; n < levels_order.size(); ++n)
            if (difficulties.contains(levels_order[n]))
                levels[int(n) + 1] = profile(difficulties.at(levels_order[n]));
        auto specials = j.value("specialRuns", Json::object());
        for (const auto &m : j.at("monsters")) {
            int id = m.at("wireId");
            if (m.contains("recovery") && !m.at("recovery").is_null())
                recovery.insert(id);
            for (const auto &p : specials)
                if (p.contains("boss") && p["boss"] == m["id"]) {
                    special[id] = profile(p);
                    break;
                }
        }
        for (size_t i = 0; i < 4; ++i) {
            const auto &s = bots.at("skills").at(skill_order[i]);
            skills[i] = {s.at("reactionMinMs"),   s.at("reactionMaxMs"),    s.at("readMinMs"),
                         s.at("readMaxMs"),       s.at("mistakePct"),       s.at("reservePower"),
                         s.at("catchSuccessPct"), s.at("combos"),           s.at("saves"),
                         s.at("grabsLoot"),       s.at("catchAccuracyMin"), s.at("catchAccuracyMax")};
        }
    }
};
std::shared_ptr<const Balance> balance_for(const char *ptr, int size) {
    // Many seats and simulation runs share one immutable balance. Keep only the most recent configuration.
    static std::mutex mutex;
    static string previous;
    static std::shared_ptr<const Balance> cached;
    std::lock_guard<std::mutex> lock(mutex);
    if (!cached || previous.size() != size_t(size) || previous.compare(0, size, ptr, size) != 0) {
        auto parsed = std::make_shared<Balance>(Json::parse(ptr, ptr + size));
        previous.assign(ptr, size);
        cached = std::move(parsed);
    }
    return cached;
}
struct Hero {
    int slot, hp, max, life;
    bool away, shield, taunt, guard;
    int regen;
    int pct() const {
        return max > 0 ? int(int64_t(hp) * 100 / max) : 0;
    }
    bool covered() const {
        return shield || guard;
    }
};
struct Monster {
    int index;
    bool alive;
    int pct, glow;
    bool frozen, poison, marked;
    int ability;
    int64_t left;
    int target;
    bool boss;
    int damage, id;
    string setups;
    bool has(const string &name) const {
        return !name.empty() && setups.find(" " + name + " ") != string::npos;
    }
};
struct View {
    int slot = -1, power = 0, catch_id = -1;
    int64_t deadline = 0;
    bool interrupt = false, lethal = false;
    vector<Monster> monsters;
    vector<Hero> heroes;
    vector<int> hand, belt, loot;
    const Hero *me() const {
        return first(heroes, [&](auto &h) { return h.slot == slot; });
    }
    const Monster *living() const {
        return first(monsters, [](auto &m) { return m.alive; });
    }
    bool winding() const {
        return first(monsters, [](auto &m) { return m.ability != 0; });
    }
    bool load(const int64_t *f, int n) {
        if (n < 11 || !f)
            return false;
        slot = int(f[0]);
        power = int(f[1]);
        catch_id = int(f[2]);
        deadline = f[3];
        interrupt = f[4];
        lethal = f[5];
        for (int i = 6; i < 11; ++i)
            if (f[i] < 0 || f[i] > n)
                return false;
        const auto fixed = 11 + 14 * f[6] + 9 * f[7] + f[8] + f[9] + f[10];
        if (fixed > n)
            return false;
        auto p = f + 11;
        monsters.clear();
        heroes.clear();
        auto remaining = n - fixed;
        for (int i = 0; i < f[6]; ++i) {
            if (p[13] < 0 || p[13] > remaining) return false;
            remaining -= p[13];
            monsters.push_back({int(p[0]), bool(p[1]), int(p[2]), int(p[3]), bool(p[4]), bool(p[5]), bool(p[6]),
                                int(p[7]), p[8], int(p[9]), bool(p[10]), int(p[11]), int(p[12]), " " + string(p + 14, p + 14 + p[13])});
            p += 14 + p[13];
        }
        if (remaining) return false;
        for (int i = 0; i < f[7]; ++i, p += 9)
            heroes.push_back(
                {int(p[0]), int(p[1]), int(p[2]), int(p[3]), bool(p[4]), bool(p[5]), bool(p[6]), bool(p[7]), int(p[8])});
        hand.assign(p, p + f[8]);
        p += f[8];
        belt.assign(p, p + f[9]);
        p += f[9];
        loot.assign(p, p + f[10]);
        return true;
    }
};
enum MoveKind { None = -1, Wait, CardMove, Potion, Grab, Catch, Interrupt };
struct Move {
    MoveKind kind = Wait;
    int id = 0, monster = -1, hero = -1;
    bool hit = false;
    float accuracy = 0;
};
Move attack(const Card &c, int enemy = -1, int ally = -1) {
    return {CardMove, c.id, enemy, ally};
}
struct Brain {
    std::shared_ptr<const Balance> owned_balance;
    const Balance &balance;
    int level;
    const Skill &skill;
    bool has_saves, perfect, ignore = false, last_counter = false, after_hit = false, slam_seen = false;
    Random rng;
    std::map<int, std::pair<int, bool>> telegraphs;
    std::map<int, int64_t> guarded;
    std::set<int> recoveries;
    Brain(std::shared_ptr<const Balance> n, int level, const string &cls, int64_t seed, bool perfect)
        : owned_balance(std::move(n)), balance(*owned_balance), level(level), skill(balance.skills.at(level)),
          has_saves(balance.saves.at(cls)), perfect(perfect), rng{uint64_t(seed)} {}
    bool mistake() {
        return !perfect && rng.below(100) < skill.mistake;
    }
    bool wants(const View &v) const {
        return skill.grabs && !v.loot.empty() && int(v.belt.size()) < balance.belt && v.me() && v.me()->life == 1;
    }
    int potion(const View &v, const vector<int> &kind) const {
        const auto *p =
            first(kind, [&](int id) { return std::find(v.belt.begin(), v.belt.end(), id) != v.belt.end(); });
        return p ? *p : -1;
    }
    template <class Pred> const Card *find(const View &v, Pred pred, bool affordable = true) const {
        for (int id : v.hand) {
            auto i = balance.cards.find(id);
            if (i == balance.cards.end())
                continue;
            const auto &c = i->second;
            if ((!affordable || c.cost * 1000 <= v.power) && pred(c))
                return &c;
        }
        return nullptr;
    }
    Move counted(Move m) {
        last_counter = true;
        return m;
    }
    Move counter(const View &v, int64_t now);
    Move decide(const View &v, int64_t now);
};

Move Brain::counter(const View &v, int64_t /*now*/) {
    last_counter = false;
    auto me = v.me();
    if (level == 0 || !me || me->life != 1)
        return {None};
    // Roll the skill mistake once per telegraph, even when many state updates carry it.
    for (auto i = telegraphs.begin(); i != telegraphs.end();) {
        auto m =
            first(v.monsters, [&](auto &m) { return m.index == i->first && m.alive && m.ability == i->second.first; });
        if (!m)
            i = telegraphs.erase(i);
        else
            ++i;
    }
    const auto *m = first(v.monsters, [](auto &m) { return m.alive && m.ability && !m.frozen; });
    const auto ab = m ? balance.abilities.find(m->ability) : balance.abilities.end();
    int health = potion(v, balance.potions);
    if (ab == balance.abilities.end()) {
        if (after_hit && !v.winding()) {
            after_hit = false;
            if (health >= 0 && me->hp < me->max)
                return counted({Potion, health});
        }
        return {None};
    }
    const Ability &ability = ab->second;
    if (ability.kind == "heal")
        recoveries.insert(m->id);
    auto seen = telegraphs.find(m->index);
    if (seen == telegraphs.end())
        seen = telegraphs.emplace(m->index, std::make_pair(m->ability, mistake())).first;
    if (seen->second.second || (level == 1 && m->left < 1000))
        return {None};
    int64_t drag = skill.reaction_max + 90 + balance.drag_max + 200;
    bool can_drag = m->left >= drag, can_tap = m->left >= skill.reaction_max + 90 + 200;
    auto later = [&](const Card &c) {
        int64_t missing = c.cost * 1000LL - v.power;
        return missing > 0 && balance.refill > 0 && level != 1 && m->left - missing / balance.refill >= drag;
    };
    const Card *freeze = can_drag ? find(v, [](auto &c) { return c.attack && c.freeze; }) : nullptr;
    const bool interrupt = v.interrupt && can_tap;
    auto frozen = [&]() { return counted(attack(*freeze, freeze->all ? -1 : m->index)); };
    if (ability.kind == "heal") {
        if (ignore)
            return {None};
        if (interrupt)
            return counted({Interrupt, 0, m->index});
        return freeze ? frozen() : Move{None};
    }
    bool slam = ability.kind == "slam" || m->target == -1;
    if (slam)
        slam_seen = true;
    auto lethal = [&](const Hero &h) {
        return (ability.signature && v.lethal) || (m->damage > 0 && m->damage >= h.hp);
    };
    bool keep = balance.recovery.count(m->id) && !recoveries.count(m->id);
    if (slam || m->target == v.slot || (me->taunt && ability.kind == "charge")) {
        if (me->shield || (!slam && me->guard))
            return {None};
        auto def = [](const Card &c) { return (c.block || c.dodge) && c.self; };
        if (can_drag)
            if (auto c = find(v, def))
                return counted(attack(*c));
        if (interrupt && (lethal(*me) || (!keep && ability.signature)))
            return counted({Interrupt, 0, m->index});
        if (freeze)
            return frozen();
        if (find(v, [&](auto &c) { return def(c) && later(c); }, false))
            return counted({Wait});
        if (health >= 0 && !slam)
            after_hit = true;
        return {None};
    }
    auto mate = first(v.heroes, [&](auto &h) { return h.slot == m->target && h.life == 1 && !h.away; });
    if (!mate || mate->covered() || first(v.heroes, [](auto &h) { return h.life == 1 && h.taunt; }))
        return {None};
    bool guard_ok = m->damage <= 0 || int64_t(m->damage) * balance.guard_pct / 100 < me->hp;
    int taunt_hit = ability.signature && v.lethal ? std::max(m->damage, me->max) : m->damage;
    bool taunt_ok = taunt_hit <= 0 || taunt_hit < me->hp;
    if (can_drag) {
        if (auto c = find(v, [&](auto &c) { return c.guard && guard_ok; }))
            return counted(attack(*c, -1, mate->slot));
        if (auto c = find(v, [](auto &c) { return c.block && c.ally; }))
            return counted(attack(*c, -1, mate->slot));
        if (auto c = find(v, [&](auto &c) { return c.taunt && taunt_ok; }))
            return counted(attack(*c));
    }
    if (interrupt && !keep && lethal(*mate))
        return counted({Interrupt, 0, m->index});
    if (freeze)
        return frozen();
    if (find(
            v,
            [&](auto &c) {
                return ((c.guard && guard_ok) || (c.taunt && taunt_ok) || (c.block && c.ally)) && later(c);
            },
            false))
        return counted({Wait});
    return {None};
}

Move Brain::decide(const View &v, int64_t now) {
    last_counter = false;
    auto me = v.me();
    if (!me || me->life != 1)
        return {};
    auto foe = v.living();
    if (level == 0) {
        auto c = find(v, [](auto &c) { return c.attack; });
        return foe && c ? attack(*c, c->all ? -1 : foe->index) : Move{};
    }
    if (v.catch_id >= 0 && now < v.deadline) {
        bool hit = rng.below(100) < skill.success;
        double acc = skill.accuracy_min + rng.unit() * (skill.accuracy_max - skill.accuracy_min);
        return {Catch, 0, -1, -1, hit, hit ? float(acc) : 0.f};
    }
    auto reply = counter(v, now);
    if (reply.kind != None)
        return reply;
    const Hero *down = nullptr, *low = nullptr;
    bool has_mate = false;
    for (const auto &h : v.heroes)
        if (h.slot != v.slot && !h.away && h.life != 3) {
            has_mate = true;
            if (h.life == 2 && (!down || h.slot < down->slot))
                down = &h;
            if (h.life == 1 && h.pct() < balance.heal_below && (!low || h.pct() < low->pct()))
                low = &h;
        }
    int health = potion(v, balance.potions);
    if (skill.saves && down && !mistake()) {
        if (auto c = find(v, [](auto &c) { return c.revive; }))
            return attack(*c, -1, down->slot);
        if (auto c = find(v, [](auto &c) { return c.heal; }))
            return attack(*c, -1, down->slot);
        if (health >= 0)
            return {Potion, health, -1, down->slot};
    }
    if (me->pct() < balance.heal_below && (!low || me->pct() <= low->pct()))
        if (auto c = find(v, [](auto &c) { return c.heal && c.self; }))
            if (!mistake())
                return attack(*c);
    // Regen cannot rescue a downed hero. Don't reset a running heal or
    // choose a stronger ally when the caster needs the ticks more.
    if (skill.combos) {
        const Hero *patient = me->pct() < balance.heal_below && !me->regen ? me : nullptr;
        for (const auto &h : v.heroes)
            if (h.life == 1 && !h.away && !h.regen && h.pct() < balance.heal_below &&
                (!patient || h.pct() < patient->pct()))
                patient = &h;
        if (patient) {
            if (auto c = find(v, [&](const Card &c) { return c.effect.regen && (c.ally || c.effect.party || patient == me); }))
                return attack(*c, -1, patient == me || c->effect.party ? -1 : patient->slot);
        }
    }
    if (low && !mistake()) {
        if (auto c = find(v, [](auto &c) { return c.heal; }))
            return attack(*c, -1, low->slot);
        if (!low->covered()) {
            if (auto c = find(v, [](auto &c) { return c.block && c.ally; }))
                return attack(*c, -1, low->slot);
            if (!guarded.count(low->slot) || now - guarded[low->slot] >= 12000) {
                if (auto c = find(v, [](auto &c) { return c.guard; })) {
                    guarded[low->slot] = now;
                    return attack(*c, -1, low->slot);
                }
            }
        }
    }
    // With three Warlock supports, playing the only attack forces another
    // quick attack forever. Save up for a ward or mirror to free a draw slot.
    if (foe && v.hand.size() == 4 && std::count_if(v.hand.begin(), v.hand.end(), [&](int id) {
            auto it = balance.cards.find(id);
            if (it == balance.cards.end()) return false;
            const auto &c = it->second;
            return !c.attack && (c.effect.ward || c.effect.reflectMs || c.effect.hpCost);
        }) == 3) {
        auto protection = [](const Card &c) { return c.self && (c.effect.ward || c.effect.reflectMs); };
        if (auto c = find(v, protection))
            return attack(*c);
        if (find(v, protection, false))
            return {Wait};
    }
    // A healer reserves enough power for a save while another hero is in the room.
    int reserve = has_saves && has_mate ? skill.reserve * 1000 : 0;
    auto attackable = [&](const Card &c) { return c.attack && c.damage > 0 && v.power - c.cost * 1000 >= reserve; };
    if (slam_seen && !v.winding()) {
        slam_seen = false;
        if (foe && first(v.heroes, [](auto &h) { return h.life == 1 && !h.away && h.hp < h.max; }))
            if (auto c = find(v, [](auto &c) { return c.attack && c.party; }))
                return attack(*c);
    }
    const Card *best_weak = nullptr, *best_combo = nullptr, *best = nullptr;
    int weak_target = -1, combo_target = -1, live = 0;
    const Card *payoff = nullptr;
    int payoff_target = -1, payoff_damage = 0;
    const Monster *weakest = nullptr;
    for (const auto &m : v.monsters) {
        if (!m.alive)
            continue;
        ++live;
        if (!weakest || m.pct < weakest->pct)
            weakest = &m;
        const Card *combo = nullptr;
        for (int id : v.hand) {
            auto i = balance.cards.find(id);
            if (i == balance.cards.end())
                continue;
            auto &c = i->second;
            if (!attackable(c))
                continue;
            if (!c.all && (c.weak || (m.glow && m.glow == c.element)) && (!best_weak || c.damage > best_weak->damage)) {
                best_weak = &c;
                weak_target = m.index;
            }
            if (skill.combos && !c.all) {
                const auto &e = c.effect;
                int extra = m.has(e.spend) ? e.bonus : m.has(e.alternate) ? e.altBonus : 0;
                if ((extra || m.has("Hunt")) && c.damage + extra > payoff_damage) {
                    payoff = &c;
                    payoff_target = m.index;
                    payoff_damage = c.damage + extra;
                }
            }
            if (best_combo || !skill.combos)
                continue;
            if (m.frozen) {
                if (c.element == 1 && (!combo || combo->element != 1))
                    combo = &c;
                else if (c.element == 2 && !combo)
                    combo = &c;
            } else if (m.poison) {
                if (c.element == 2 && !combo)
                    combo = &c;
            } else if (m.marked && !c.all && (!combo || c.damage > combo->damage))
                combo = &c;
        }
        if (combo && !best_combo) {
            best_combo = combo;
            combo_target = m.index;
        }
    }
    if (best_weak && !mistake())
        return attack(*best_weak, weak_target);
    if (payoff && !mistake())
        return attack(*payoff, payoff_target);
    if (best_combo && !mistake())
        return attack(*best_combo, best_combo->all ? -1 : combo_target);
    if (me->pct() < balance.low && !me->covered()) {
        if (auto c = find(v, [](auto &c) { return (c.block || c.dodge) && c.self; }))
            return attack(*c);
        if (health >= 0)
            return {Potion, health};
    }
    if (live) {
        auto value = [&](const Card &c) { return std::make_pair(c.damage * (c.all ? live : 1), -c.cost); };
        for (int id : v.hand) {
            auto i = balance.cards.find(id);
            if (i == balance.cards.end())
                continue;
            auto &c = i->second;
            if (attackable(c) && (!best || value(c) > value(*best)))
                best = &c;
        }
        if (best)
            return attack(*best, best->all ? -1 : weakest->index);
        int surge = potion(v, balance.surges);
        if (surge >= 0 && v.power < 2000)
            return {Potion, surge};
    }
    return {};
}

// A delivered state is a snapshot; power and telegraph timers advance on the player's own clock.
struct Gesture {
    int id, kind, wire, monster, hero;
    int64_t start, press, release, wobble;
    bool hit;
};
struct Planned {
    Move move;
    Gesture gesture;
    bool counter;
};
enum OutputKind { Aim, Cast, Item, AnswerCatch, Continue };
struct Player {
    Brain &brain;
    int slot = -1, phase = 0, difficulty = 0, catch_id = -1, last_tick = 0, room_index = 0;
    bool refused = false, fresh = false, has_state = false, enraged = false;
    int64_t fresh_tick = 0, state_at = 0, catch_deadline = 0, last_aim = -1000000, in_flight_at = 0;
    int stops = 0, continue_room = -1, continued = -1, results = -1;
    uint32_t next_cast, in_flight = 0, seq = 0;
    int next_gesture = 1;
    View state;
    std::deque<Gesture> recent;
    std::optional<Planned> plan;
    std::optional<Gesture> continuation;
    Words output;

    explicit Player(Brain &b) : brain(b), next_cast(uint32_t(1 + b.rng.below(0x3fff0000))) {}
    void emit(OutputKind kind, int64_t id = 0, int64_t first = 0, int64_t second = 0, int64_t third = 0) {
        output.insert(output.end(), {kind, ++seq, slot < 0 ? 0 : slot, id, first, second, third});
    }
    void new_raid() {
        brain.recoveries.clear();
        results = -1;
        room_index = 0;
        continuation.reset();
        continue_room = -1;
        continued = -1;
        difficulty = 0;
        has_state = false;
        last_tick = 0;
        catch_id = -1;
        if (plan)
            stops = 3;
        plan.reset();
        in_flight = 0;
        fresh = false;
        recent.clear();
    }
    void need_state() {
        fresh = true;
        // The cast result and state travel on independent streams. Wait for a state
        // two ticks newer before spending the same power or picking the same loot again.
        fresh_tick = int64_t(last_tick) + 2;
    }
    bool playing() const {
        return slot >= 0 && !refused && phase != 1 && phase != 5 && has_state;
    }
    void remember(Gesture g) {
        recent.push_back(g);
        if (recent.size() > 8)
            recent.pop_front();
    }
    void on_results(int room, bool last, bool counted, int64_t now) {
        if (slot < 0 || room < room_index)
            return;
        if (last) {
            continuation.reset();
            return;
        }
        results = std::max(results, room);
        if (counted) {
            continued = std::max(continued, room);
            if (continue_room == room)
                continuation.reset();
            return;
        }
        if (room <= continued || (continuation && continue_room == room))
            return;
        int64_t at = now + brain.rng.range(brain.skill.read_min, brain.skill.read_max);
        Gesture g{next_gesture++, 5, room, -1, -1, at, at, at + 90, brain.rng.below(1 << 20), true};
        continuation = g;
        continue_room = room;
        remember(g);
    }
    bool gave_up(int64_t now) const {
        return results >= 0 && (continued >= results ||
                                (continuation && continue_room == results && now >= continuation->release + 8000));
    }
    View view(int64_t now) const {
        auto v = state;
        int64_t elapsed = std::max<int64_t>(0, now - state_at);
        v.slot = slot;
        v.catch_id = now < catch_deadline ? catch_id : -1;
        v.deadline = catch_deadline;
        v.power = int(std::min<int64_t>(brain.balance.max_power * 1000LL, v.power + elapsed * brain.balance.refill));
        const Profile *profile = nullptr;
        for (const auto &m : v.monsters) {
            auto p = brain.balance.special.find(m.id);
            if (p != brain.balance.special.end()) {
                profile = &p->second;
                break;
            }
        }
        auto d = brain.balance.levels.find(difficulty);
        if (!profile && d != brain.balance.levels.end())
            profile = &d->second;
        v.lethal = profile && profile->lethal;
        for (auto &m : v.monsters) {
            if (!m.frozen)
                m.left = std::max<int64_t>(0, m.left - elapsed);
            auto a = brain.balance.abilities.find(m.ability);
            if (!profile || a == brain.balance.abilities.end() || a->second.kind == "heal")
                continue;
            m.damage = int(int64_t(a->second.damage) * profile->damage * (enraged ? profile->enrage : 100) / 10000);
            if (a->second.signature && profile->lethal) {
                auto target = first(v.heroes, [&](auto &h) { return h.slot == (m.target < 0 ? slot : m.target); });
                if (target)
                    m.damage = std::max(m.damage, target->max);
            }
        }
        return v;
    }
    void cancel() {
        if (!plan)
            return;
        int id = plan->gesture.id;
        recent.erase(std::remove_if(recent.begin(), recent.end(), [id](const auto &g) { return g.id == id; }),
                     recent.end());
        plan.reset();
    }
    void schedule(Move m, const View &v, int64_t now, bool counter = false) {
        int64_t start = now + brain.rng.range(brain.skill.reaction_min, brain.skill.reaction_max);
        int64_t wob = brain.rng.below(1 << 20);
        Gesture g{next_gesture++, 0, m.id, m.monster, m.hero, start, start, start + 90, wob, true};
        switch (m.kind) {
        case CardMove: {
            auto &card = brain.balance.cards.at(m.id);
            if (g.monster < 0 && card.attack && v.living())
                g.monster = v.living()->index;
            if (g.hero < 0 && !card.attack)
                g.hero = slot;
            break;
        }
        case Potion:
            g.kind = 1;
            if (g.hero < 0)
                g.hero = slot;
            break;
        case Grab:
            g.kind = 2;
            break;
        case Catch:
            g.kind = 3;
            g.wire = v.catch_id;
            g.hero = slot;
            g.hit = m.hit;
            g.start = g.press = std::max(now, std::min(start, v.deadline - 180));
            g.release = g.press + 90;
            break;
        case Interrupt:
            g.kind = 4;
            g.wire = brain.balance.interrupt;
            break;
        default:
            return;
        }
        if (g.kind < 2) {
            g.press = start + 90;
            g.release = g.press + brain.rng.range(brain.balance.drag_min, brain.balance.drag_max);
        }
        remember(g);
        plan = Planned{m, g, counter};
    }
    void act(int64_t now) {
        auto p = *plan;
        const auto &g = p.gesture;
        const auto &m = p.move;
        if (now < g.release) {
            if (g.kind >= 2 || now < g.press || now - last_aim < brain.balance.aim_every)
                return;
            last_aim = now;
            auto it = std::find(state.hand.begin(), state.hand.end(), g.wire);
            size_t i = it == state.hand.end() ? 0 : size_t(it - state.hand.begin());
            float x0 = (i + 0.5f) / std::max<size_t>(1, state.hand.size()), x1 = .5f, y1 = .3f;
            if (g.monster >= 0) {
                x1 = (g.monster + .5f) / std::max<size_t>(1, state.monsters.size());
                y1 = .25f;
            } else if (g.hero >= 0) {
                x1 = (g.hero + .5f) / std::max<size_t>(1, state.heroes.size());
                y1 = .55f;
            }
            float t = std::clamp(float(now - g.press) / std::max<int64_t>(1, g.release - g.press), 0.f, 1.f);
            // Aim is sent as protobuf floats. Round each product separately so a fused
            // multiply-add on ARM cannot change a replay's coordinates by one ULP.
            float wob = rr_raid_bot_wobble(int32_t(g.wobble), t);
            float x = x0 + product(x1 - x0, t) + wob;
            float y = .9f + product(y1 - .9f, t);
            emit(Aim, g.wire, bits(std::clamp(x, 0.f, 1.f)), bits(y));
            return;
        }
        plan.reset();
        if (m.kind == Grab) {
            emit(Item, m.id, now);
            need_state();
            return;
        }
        if (m.kind == Catch) {
            if (catch_id >= 0 && now < catch_deadline)
                emit(AnswerCatch, catch_id, m.hit, bits(m.accuracy));
            catch_id = -1;
            return;
        }
        if (m.kind == CardMove || m.kind == Potion) {
            emit(Aim);
            stops = 2;
        }
        in_flight = next_cast++;
        in_flight_at = now;
        emit(Cast, in_flight, m.kind == Interrupt ? brain.balance.interrupt : m.id, m.monster,
             m.kind == Potion && m.hero == slot ? -1 : m.hero);
    }
    void tick(int64_t now) {
        recent.erase(std::remove_if(recent.begin(), recent.end(), [now](auto &g) { return g.release < now - 4000; }),
                     recent.end());
        if (stops > 0) {
            --stops;
            emit(Aim);
        }
        View v;
        if (playing())
            v = view(now);
        if (continuation) {
            bool grabbing =
                playing() && !gave_up(now) && ((plan && plan->move.kind == Grab) || fresh || brain.wants(v));
            if (now >= continuation->release && slot >= 0 && !refused && !grabbing) {
                emit(Continue, continuation->wire);
                continued = std::max(continued, continuation->wire);
                continuation.reset();
            }
        }
        if (!playing()) {
            plan.reset();
            return;
        }
        if (!v.me() || v.me()->life != 1) {
            if (plan) {
                cancel();
                emit(Aim);
            }
            return;
        }
        bool catching = v.catch_id >= 0;
        if (catching && plan && plan->move.kind != Catch) {
            if (now >= plan->gesture.press)
                emit(Aim);
            cancel();
        }
        // Only treasure and outstanding heal catches can be played between rooms.
        if (results >= 0 && !catching) {
            if (plan) {
                if (plan->move.kind == Grab && !gave_up(now)) {
                    act(now);
                    return;
                }
                if (now >= plan->gesture.press)
                    emit(Aim);
                cancel();
            }
            if (!fresh && !gave_up(now) && brain.wants(v))
                schedule({Grab, v.loot.front()}, v, now);
            return;
        }
        if (plan && !plan->counter && plan->move.kind != Catch && !catching) {
            Move c = brain.counter(v, now);
            if (c.kind != None) {
                if (now >= plan->gesture.press)
                    emit(Aim);
                cancel();
                if (c.kind != Wait)
                    schedule(c, v, now, true);
            }
        }
        if (plan) {
            act(now);
            return;
        }
        if (in_flight && now - in_flight_at >= brain.balance.timeout) {
            in_flight = 0;
            need_state();
        }
        if (!catching && (in_flight || fresh))
            return;
        auto m = brain.decide(v, now);
        if ((results < 0 || m.kind == Catch) && m.kind != Wait)
            schedule(m, v, now, brain.last_counter);
    }
};
} // namespace

float rr_raid_bot_wobble(int32_t seed, float t) {
    auto sine = [](float x) { return static_cast<float>(std::sin(static_cast<double>(x))); };
    return sine(product(t, 9.4f) + float(seed % 628) / 100.f) * .02f * sine(t * 3.14159265f);
}

struct rr_raid_bot {
    Brain brain;
    std::unique_ptr<Player> player;
    Words result;
    rr_raid_bot(std::shared_ptr<const Balance> balance, int level, const string &hero, int64_t seed, bool perfect,
                bool client)
        : brain(std::move(balance), level, hero, seed, perfect), player(client ? new Player(brain) : nullptr) {}
};
rr_raid_bot *rr_raid_bot_create(const char *balance, int32_t size, int32_t skill, const char *hero, int64_t seed,
                                int32_t perfect, int32_t player) {
    if (!balance || size <= 0 || !hero || skill < 0 || skill >= 4)
        return nullptr;
    try {
        return new rr_raid_bot(balance_for(balance, size), skill, hero, seed, perfect, player);
    } catch (...) {
        return nullptr;
    }
}
void rr_raid_bot_destroy(rr_raid_bot *b) {
    delete b;
}
const int64_t *rr_raid_bot_step(rr_raid_bot *bot, int32_t op, int64_t now, int64_t a, int64_t b, int64_t c,
                                const int64_t *fields, int32_t length, int32_t *count) {
    if (!count)
        return nullptr;
    *count = -1;
    if (!bot || length < 0 || (length > 0 && !fields))
        return nullptr;
    try {
        auto &brain = bot->brain;
        auto &out = bot->result;
        out.clear();
        if (op >= RRB_DECIDE && op <= RRB_WANTS_LOOT) {
            View v;
            if (!v.load(fields, length))
                return nullptr;
            if (op == RRB_WANTS_LOOT)
                out = {brain.wants(v)};
            else {
                Move m = op == RRB_DECIDE    ? brain.decide(v, now)
                         : op == RRB_COUNTER ? brain.counter(v, now)
                         : brain.wants(v)    ? Move{Grab, v.loot.front()}
                                             : Move{};
                out = {m.kind, m.id, m.monster, m.hero, m.hit, bits(m.accuracy), brain.last_counter};
            }
        } else
            switch (op) {
            case RRB_RESET_BRAIN:
                brain.recoveries.clear();
                break;
            case RRB_IGNORE_RECOVERY:
                brain.ignore = a;
                break;
            case RRB_REACTION:
                out = {brain.rng.range(brain.skill.reaction_min, brain.skill.reaction_max)};
                break;
            case RRB_READ:
                out = {brain.rng.range(brain.skill.read_min, brain.skill.read_max)};
                break;
            case RRB_DRAG:
                out = {brain.rng.range(brain.balance.drag_min, brain.balance.drag_max)};
                break;
            case RRB_RANDOM:
                if (a <= 0)
                    return nullptr;
                out = {brain.rng.below(a)};
                break;
            default: {
                if (!bot->player)
                    return nullptr;
                auto &p = *bot->player;
                switch (op) {
                case RRB_WELCOME:
                    p.last_tick = 0;
                    p.fresh = false;
                    [[fallthrough]];
                case RRB_SEATED:
                    p.slot = int(a);
                    p.refused = false;
                    break;
                case RRB_REFUSED:
                case RRB_RESET_PLAYER:
                    p.slot = -1;
                    p.phase = 0;
                    p.refused = op == RRB_REFUSED;
                    p.new_raid();
                    break;
                case RRB_PHASE:
                    p.phase = int(a);
                    if (a == 2) {
                        if (b > p.continue_room)
                            p.continuation.reset();
                        p.room_index = int(b);
                        if (b > p.results)
                            p.results = -1;
                    }
                    if (a == 1 || a == 5)
                        p.new_raid();
                    else if (c >= 1 && c <= 3)
                        p.difficulty = int(c);
                    break;
                case RRB_STATE:
                    if (p.has_state && a < p.last_tick)
                        break;
                    if (!p.state.load(fields, length))
                        return nullptr;
                    p.enraged = b;
                    p.has_state = true;
                    p.state_at = now;
                    p.last_tick = int(a);
                    if (a >= p.fresh_tick)
                        p.fresh = false;
                    break;
                case RRB_ACK:
                    if (p.in_flight && uint32_t(a) == p.in_flight) {
                        p.in_flight = 0;
                        p.need_state();
                    }
                    break;
                case RRB_RESULTS: {
                    bool continued = false;
                    for (int i = 0; i < length; ++i)
                        if (fields[i] == p.slot)
                            continued = true;
                    p.on_results(int(a), bool(b), continued, now);
                    break;
                }
                case RRB_CATCH:
                    p.catch_id = int(a);
                    p.catch_deadline = now + b;
                    break;
                case RRB_TICK:
                    p.output.clear();
                    p.tick(now);
                    out.swap(p.output);
                    break;
                case RRB_GESTURES:
                    for (auto &g : p.recent)
                        out.insert(out.end(), {g.id, g.kind, g.wire, g.monster, g.hero, g.start, g.press, g.release,
                                               g.wobble, g.hit});
                    break;
                default:
                    return nullptr;
                }
            }
            }
        *count = int32_t(out.size());
        return out.data();
    } catch (...) {
        return nullptr;
    }
}
