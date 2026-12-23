#include "rrscalars.h"
#include "RaidState.hpp"
#include <cstring>

namespace raid {
string Room::wing() const {
    if (currentWing)
        return *currentWing;
    const auto& rooms = profile().at("rooms");
    return rooms.empty() ? str(profile(), "bossWing") : str(rooms[0], "wing");
}
int Room::headCount() const {
    return max(1, int(std::count_if(seats.begin(), seats.end(), [](auto& s) { return !s.dead && !s.away; })));
}
int Room::partyPct(const char* key, int count) const {
    auto map = profile().find(key);
    return map == profile().end() ? 100 : map->value(std::to_string(count), 100);
}
Time Room::reviveWindow() const {
    Time v = ms(profile(), "reviveWindowMs");
    return v > 0 ? v : raid().at("reviveWindowMs").at(difficulty).get<Time>();
}
int Room::maxHp(const Json& def, int count) const {
    const auto& scaling = balance.at("scaling");
    auto factor = std::llround(scaling.at("hpBase").get<double>() * 100) +
                  count * std::llround(scaling.at("hpPerPlayer").get<double>() * 100);
    int base = int((num(def, "hp") * factor + 50) / 100);
    return max(1, base * (roomPct * partyPct("partyHpPct", count) / 100) / 100);
}
const Json& Room::bracket(int count) const {
    const auto& all = balance.at("scaling").at("brackets");
    for (auto i = all.rbegin(); i != all.rend(); ++i)
        if (num(*i, "players") <= count)
            return *i;
    return all.at(0);
}
Time Room::abilityInterval() const {
    int count = headCount();
    auto pct = num(bracket(count), "abilityEveryPct", 100) * partyPct("partyAbilityPct", count) / 100;
    return ms(profile(), "abilityEveryMs") * pct / 100;
}
Time Room::attackDelay(int count) {
    const auto& b = bracket(count);
    int pct = partyPct("partyAttackPct", count);
    return rng.between(ms(b, "attackEveryMinMs") * pct / 100, ms(b, "attackEveryMaxMs") * pct / 100);
}
int Room::power(const Seat& s, Time t) const {
    const auto& p = balance.at("power");
    return rr_power_available(s.power, s.anchor, num(p, "max"), num(p, "refillPerSecond"), t);
}
Seat* Room::seat(const string& id) {
    for (auto& s : seats)
        if (s.id == id)
            return &s;
    return nullptr;
}
bool Room::addPlayer(const string& id, const string& cls, Time now) {
    const auto* def = find_def(balance.at("classes"), cls);
    if (!def)
        return false;
    Seat* existing = seat(id);
    if (existing && (started || existing->cls == cls))
        return true;
    if (started)
        return false;
    Seat s;
    s.id = id;
    s.cls = cls;
    s.hp = s.maxHp = num(*def, "raidHp");
    s.deck = def->at("deck").get<vector<string>>();
    s.draw.configure(balance.at("effects"), rng.state, id);
    if (num(raid(), "handSize") == 4 && s.draw.quick) {
        for (const auto& key : s.deck) {
            const auto* card = find_def(balance.at("cards"), key);
            if (!card) return false;
            const auto& c = *card;
            s.draw.pool.push_back({key, num(c, "cost"), str(c, "target", "monster") == "monster"});
        }
        s.draw.deal(s.deck);
    }
    s.anchor = now;
    s.power = num(balance.at("power"), "start") * 1000;
    if (existing)
        *existing = std::move(s);
    else
        seats.push_back(std::move(s));
    return true;
}
void Room::tally() {
    if (started)
        return;
    difficulty = locked.value_or("normal");
    if (locked)
        return;
    int best = 0;
    for (auto d : {"easy", "normal", "hard"}) {
        int count =
            int(std::count_if(seats.begin(), seats.end(), [d](auto& s) { return s.vote && *s.vote == d; }));
        if (count > best) {
            best = count;
            difficulty = d;
        }
    }
}
void Room::hostPick(optional<string> pick) {
    pending = nullptr;
    if (started) {
        if (locked != pick)
            pending = {{"pick", nullable(pick)}};
    } else {
        locked = pick;
        tally();
    }
}
void Room::reset(Time now) {
    auto previous = std::move(seats);
    seats.clear();
    started = lost = ended = won = enraged = office = false;
    roomIndex = score = combos = totalDowns = 0;
    kind = "normal";
    currentWing.reset();
    lastTell.reset();
    cleared.reset();
    grunts.clear();
    elites.clear();
    monsters.clear();
    tell.reset();
    items.clear();
    results.reset();
    heals.clear();
    events.clear();
    for (const auto& s : previous) {
        addPlayer(s.id, s.cls, now);
        seats.back().vote = s.vote;
    }
    if (!pending.is_null())
        hostPick(optstr(pending, "pick"));
}
void Room::start(Time now, optional<string> roomKind) {
    const bool runStart = !started;
    if (between())
        leaveResults(now);
    const auto& p = profile();
    const auto& rooms = p.at("rooms");
    bool planned = roomIndex < int(rooms.size());
    currentWing = planned ? str(rooms[roomIndex], "wing")
                          : str(p, "bossWing", rooms.empty() ? "" : str(rooms.back(), "wing"));
    kind = roomKind.value_or(planned ? str(rooms[roomIndex], "kind") : "boss");
    int count = headCount();
    const auto& b = bracket(count);
    auto size = int(rng.between(num(b, "monstersMin"), num(b, "monstersMax")));
    const auto* boss = find_def(balance.at("monsters"), str(p, "boss"));
    if (!boss)
        throw std::invalid_argument("Unknown raid boss");
    if (!started) {
        gruntPool.clear();
        elitePool.clear();
        auto art = str(*boss, "art", str(*boss, "id"));
        for (const auto& d : balance.at("monsters")) {
            if (str(d, "group") != str(p, "group") || &d == boss || str(d, "art", str(d, "id")) == art)
                continue;
            if (str(d, "tier") == "grunt")
                gruntPool.push_back(&d);
            if (str(d, "tier") == "elite")
                elitePool.push_back(&d);
        }
        grunts = rng.shuffle(gruntPool);
        elites = rng.shuffle(elitePool);
    }
    vector<const Json*> defs;
    auto take = [&](auto& deck, const auto& pool) {
        if (deck.empty())
            deck = rng.shuffle(pool);
        if (!deck.empty()) {
            defs.push_back(deck.front());
            deck.erase(deck.begin());
        }
    };
    if (kind == "boss")
        defs.push_back(boss);
    else if (kind == "elite")
        take(elites, elitePool);
    while (int(defs.size()) < size && !(kind == "boss" && flag(p, "bossAlone")) && !gruntPool.empty())
        take(grunts, gruntPool);
    roomPct = (kind == "treasure" ? num(balance.at("treasure"), "hpPct") : 100) * num(p, "hpPct") / 100;
    scaledFor = count;
    monsters.clear();
    const auto& weak = balance.at("weakness");
    for (const auto* def : defs) {
        const Json* ws = &array(*def, "weaknesses");
        if (ws->empty()) {
            auto w = find_def(balance.at("wings"), str(*def, "wing"));
            if (!w)
                throw std::invalid_argument("Monster has no weakness cycle");
            ws = &w->at("weaknesses");
        }
        Time period = (ms(weak, "glowMs") + ms(weak, "darkMs")) * ws->size();
        auto origin = now - rng.between(0, period - 1);
        monsters.emplace_back(*def, maxHp(*def, count), origin, now + attackDelay(count));
        if (!array(*def, "abilities").empty() || optstr(*def, "signature"))
            monsters.back().nextAbility = now + ms(p, "firstAbilityMs");
    }
    tell.reset();
    quiet = 0;
    lastTell.reset();
    items.clear();
    cleared.reset();
    results.reset();
    roomDowns = 0;
    startTime = now;
    if (!started) {
        runTime = now;
        initialScore = score;
        initialCombos = combos;
        for (auto& s : seats) {
            s.room = {};
            s.run = {};
        }
    }
    enraged = false;
    started = true;
    emit("RoomStarted", {{"roomIndex", roomIndex}, {"kind", kind}, {"wing", wing()}, {"runStart", runStart}});
}
void Room::away(Seat& s, bool value, Time now) {
    if (s.away == value)
        return;
    // Settle due ticks before changing who is active or shifting the clock.
    advanceToHeals(now);
    if (!value && s.protection.ticks) s.protection.next += now - s.awaySince;
    s.away = value;
    if (value) {
        s.awaySince = now;
        if (s.unconscious() && !between())
            s.paused = max<Time>(1, s.unconsciousUntil - now);
    } else if (s.unconscious() && !between())
        s.unconsciousUntil = now + s.paused;
    int count = headCount();
    if (started && !lost && count != scaledFor && !monsters.empty()) {
        for (auto& m : monsters) {
            int hp = maxHp(*m.def, count);
            m.hp = m.hp <= 0 ? 0 : max(1, int((Time(m.hp) * hp + m.maxHp - 1) / m.maxHp));
            m.maxHp = hp;
        }
        scaledFor = count;
    }
    if (between())
        emit("ResultsUpdated", {{"roomIndex", roomIndex}});
}
void Room::regenerate(Time now) {
    if (cleared || over()) return;
    for (auto& s : seats) {
        auto& p = s.protection;
        while (s.active() && p.ticks && p.next <= now)
            heal(s, p.takeTick(), p.source, {});
    }
}
// A late host poll must not let a later attack erase a due heal. At each
// deadline tickAt resolves damage first, then all healing for that instant.
// Only visit deadlines with an active recipient. Away clocks are frozen.
void Room::advanceToHeals(Time through) {
    while (!cleared && !over() && !monsters.empty()) {
        optional<Time> next;
        for (const auto& s : seats) {
            const auto& p = s.protection;
            if (s.active() && p.ticks && p.next <= through && (!next || p.next < *next))
                next = p.next;
        }
        if (!next) return;
        tickAt(*next);
    }
}
bool Room::tick(Time now) {
    if (now > std::numeric_limits<Time>::min()) advanceToHeals(now - 1);
    return tickAt(now);
}
bool Room::tickAt(Time now) {
    if (over())
        return false;
    for (auto& s : seats)
        if (s.unconscious() && !s.away && !between() && s.unconsciousUntil <= now) {
            s.dead = true;
            s.belt.clear();
            for (auto& other : seats)
                if (other.guard == s.id)
                    other.guard.reset();
            emit("HeroDied", {{"id", s.id}});
        }
    if (!between()) {
        auto pendingHeals = heals;
        for (auto& h : pendingHeals)
            if (h.end <= now)
                resolve(h, "MISSED");
    }
    if (!cleared && !monsters.empty()) {
        if (!enraged && now >= startTime + clockLength()) {
            enraged = true;
            int pct = num(profile(), "enrageAttackPct");
            for (auto& m : monsters)
                if (m.hp > 0 && m.attack > now)
                    m.attack = now + (m.attack - now) * pct / 100;
            emit("Enraged", {{"roomIndex", roomIndex}});
        }
        for (int i = 0; i < int(monsters.size()); ++i)
            tickPoison(i, now);
        for (int i = 0; i < int(monsters.size()); ++i)
            basicAttack(i, now);
        abilities(now);
        regenerate(now);
        checkClear(now);
    }
    if (won)
        return false;
    if (started && !between() && std::any_of(seats.begin(), seats.end(), [](auto& s) { return !s.away; }) &&
        std::none_of(seats.begin(), seats.end(), [](auto& s) { return s.active(); })) {
        lost = true;
        heals.clear();
        tell.reset();
        emit("RaidLost", {{"roomIndex", roomIndex}, {"score", score}});
        return false;
    }
    if (!results)
        return false;
    if (!results->host && now - results->opened < ms(raid(), "resultsTimeoutMs")) {
        bool connected = false;
        for (auto& s : seats)
            if (!s.away) {
                connected = true;
                if (!results->continued.count(s.id))
                    return false;
            }
        if (!connected)
            return false;
    }
    ++roomIndex;
    start(now, std::nullopt);
    return true;
}
void Room::leaveResults(Time now) {
    auto at = results->opened;
    auto gap = max<Time>(0, now - at);
    for (auto& s : seats) {
        s.protection = {};
        s.power = rr_power_gain(power(s, at), num(balance.at("power"), "max"), num(raid(), "betweenRoomPower"));
        s.anchor = now;
        if (s.unconscious() && !s.away)
            s.unconsciousUntil = now + s.paused;
        for (auto v : {&s.block, &s.dodge, &s.guardUntil, &s.taunt})
            if (*v > at)
                *v += gap;
    }
    for (auto& h : heals)
        if (h.end > at)
            h.end += gap;
}
Json Room::command(const Json& q) {
    const auto op = str(q, "op");
    auto now = ms(q, "nowMs");
    string id = str(q, "id", str(q, "playerId"));
    if (op == "runRecord")
        return runRecord(q);
    if (op == "properties")
        return props();
    if (op == "view")
        return view(now);
    if (op == "results")
        return resultView(now);
    if (op == "drainEvents") {
        Json out = events;
        events.clear();
        return out;
    }
    if (op == "runStats") {
        Json out = Json::object();
        for (auto& s : seats)
            out[s.id] = s.run.json();
        return out;
    }
    if (op == "addPlayer")
        return addPlayer(id, str(q, "classId"), now);
    if (op == "removePlayer") {
        bool existed = seat(id) != nullptr;
        seats.erase(std::remove_if(seats.begin(), seats.end(), [&](auto& s) { return s.id == id; }),
                    seats.end());
        for (auto& s : seats)
            if (s.guard == id)
                s.guard.reset();
        if (existed && !started)
            tally();
    } else if (op == "requestDittoOffice" || op == "clearDittoOffice") {
        if (started ||
            (op == "requestDittoOffice" && !array(balance, "specialRuns").contains("ditto_office")))
            return false;
        office = op == "requestDittoOffice";
        return true;
    } else if (op == "setDifficulty") {
        if (!started)
            difficulty = locked.value_or(str(q, "difficulty"));
    } else if (op == "setHostDifficulty" || op == "lockDifficulty")
        hostPick(optstr(q, "pick"));
    else if (op == "vote") {
        auto s = seat(id);
        if (s && !started) {
            s->vote = str(q, "difficulty");
            tally();
        }
    } else if (op == "startRoom")
        start(now, optstr(q, "roomKind"));
    else if (op == "tick")
        return tick(now);
    else if (op == "end") {
        if (started) {
            ended = true;
            heals.clear();
            tell.reset();
        }
    } else if (op == "reset")
        reset(now);
    else if (op == "abilityDamage") {
        auto a = wire_def(array(balance, "abilities"), num(q, "abilityWireId"));
        return a ? abilityDamage(*a, num(q, "targetMaxHp")) : 0;
    } else if (op == "cast")
        return cast(id, num(q, "cardWireId"), now, num(q, "monsterIndex", -1), optstr(q, "targetPlayerId"));
    else if (op == "claimLoot") {
        auto s = seat(id);
        return s && claim(*s, num(q, "lootId"));
    } else if (op == "catchResult") {
        advanceToHeals(now);
        for (auto h : heals)
            if (h.id == num(q, "catchId") && h.to == id)
                return resolve(h, !flag(q, "success") ? "MISSED"
                                  : q.contains("accuracy") && q.at("accuracy").is_number() && q.at("accuracy").get<float>() >=
                                          balance.at("heal").at("perfectAccuracy").get<float>()
                                      ? "PERFECT"
                                      : "CAUGHT");
        return nullptr;
    } else if (op == "setAway") {
        if (auto s = seat(id))
            away(*s, flag(q, "away"), now);
    } else if (op == "continueRoom") {
        if (!between() || roomIndex != num(q, "roomIndex") || !seat(id) ||
            !results->continued.insert(id).second)
            return false;
        emit("ResultsUpdated", {{"roomIndex", roomIndex}});
        return true;
    } else if (op == "hostContinue") {
        if (!between() || results->host || (q.contains("roomIndex") && roomIndex != num(q, "roomIndex")))
            return false;
        results->host = true;
        return true;
    } else if (op == "knockOutForTest") {
        if (auto s = seat(id)) {
            s->hp = 0;
            knockDown(*s, now);
        }
    } else if (op == "setHeroHpForTest") {
        if (auto s = seat(id))
            s->hp = std::clamp(num(q, "hp"), 1, s->maxHp);
    } else if (op == "setMonsterHpForTest") {
        int i = num(q, "index");
        if (i >= 0 && i < int(monsters.size()))
            monsters[i].hp = std::clamp(num(q, "hp"), 0, monsters[i].maxHp);
    } else if (op == "clearRoomForTest") {
        for (auto& m : monsters)
            m.hp = 0;
        checkClear(now);
    } else
        throw std::invalid_argument("Unknown Raid operation: " + op);
    return nullptr;
}
} // namespace raid
struct rr_raid {
    raid::Room room;
};
rr_raid* rr_raid_create(const char* data, int32_t size, int64_t seed) {
    if (!data || size <= 0)
        return nullptr;
    try {
        return new rr_raid{raid::Room(raid::Json::parse(data, data + size), seed)};
    } catch (...) {
        return nullptr;
    }
}
char* rr_raid_command(rr_raid* r, const char* data, int32_t size) {
    try {
        raid::Json response;
        try {
            if (!r || !data || size <= 0)
                throw std::invalid_argument("Missing Raid request");
            response["value"] = r->room.command(raid::Json::parse(data, data + size));
        } catch (const std::exception& e) {
            response = {{"error", e.what()}};
        }
        auto output = response.dump();
        auto bytes = new char[output.size() + 1];
        return static_cast<char*>(std::memcpy(bytes, output.c_str(), output.size() + 1));
    } catch (...) {
        return nullptr;
    }
}
void rr_raid_free(char* data) { delete[] data; }
void rr_raid_destroy(rr_raid* r) { delete r; }
