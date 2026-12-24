#include "RaidState.hpp"
#include "../Text.hpp"

namespace raid {
Json Room::props() const {
    return {{"roomIndex", roomIndex},
            {"kind", kind},
            {"wing", wing()},
            {"started", started},
            {"score", score},
            {"combos", combos},
            {"knockdowns", totalDowns},
            {"lost", lost},
            {"ended", ended},
            {"won", won},
            {"enraged", enraged},
            {"difficulty", difficulty},
            {"lockedDifficulty", nullable(locked)},
            {"pendingHostDifficulty", pending},
            {"roomCount", roomCount()},
            {"playerCount", seats.size()},
            {"roomsCleared", roomIndex + int(cleared.has_value())},
            {"dittoOffice", office},
            {"runLabel", office ? "ditto_office" : difficulty}};
}
// Both host applications build the same record from the final room and the admitted seats.
Json Room::runRecord(const Json& request) {
    if (!started)
        return nullptr;
    const bool document = flag(request, "document");
    Json rows = document ? Json::object() : Json::array();
    std::set<string> team;
    bool bots = false;
    for (const auto& input : request.at("seats")) {
        string id = str(input, "playerId");
        const auto* player = seat(id);
        if (!player)
            continue;
        string hero = str(input, "heroId");
        if (rr_text::trim(hero).empty() || team.count(hero))
            hero = id;
        team.insert(hero);
        bool bot = flag(input, "isBot");
        bots |= bot;
        auto row = player->run.json();
        row["deviceCode"] = input.at("deviceCode");
        row["characterName"] = input.at("characterName");
        row["portraitId"] = input.at("portraitId");
        row["classId"] = player->cls;
        row["isBot"] = bot;
        auto hash = str(input, "codeHash");
        row["codeHash"] = bot || rr_text::trim(hash).empty() ? Json(nullptr) : Json(hash);
        if (document) {
            row["seat"] = rows.size();
            rows[hero] = std::move(row);
        } else {
            row["heroId"] = hero;
            rows.push_back(std::move(row));
        }
    }
    auto state = props();
    string event = str(request, "eventName");
    Json record = {{"startedAtMs", request.at("startedAtMs")}, {"endedAtMs", request.at("endedAtMs")},
                   {"tableLabel", str(request, "tableLabel")}, {"eventName", rr_text::trim(event).empty() ? Json(nullptr) : Json(event)},
                   {"score", score}, {"roomsCleared", state.at("roomsCleared")}, {"difficulty", state.at("runLabel")},
                   {"hasBots", bots}, {"team", team}, {"players", std::move(rows)}};
    if (document) {
        record["v"] = 1;
        record["_id"] = {{"hostCode", request.at("hostCode")}, {"runId", request.at("runId")}};
        record["outcome"] = won ? "won" : lost ? "lost" : "ended";
    } else {
        record["hostCode"] = request.at("hostCode");
        record["runId"] = request.at("runId");
        record["outcome"] = won ? "WON" : lost ? "LOST" : "ENDED";
    }
    return record;
}
Json Room::view(Time now) const {
    Json foes = Json::array(), heroes = Json::array(), loot = Json::array();
    auto active = currentTell(now);
    for (int i = 0; i < int(monsters.size()); ++i) {
        const auto& m = monsters[i];
        auto w = weakness(m, now);
        foes.push_back({{"index", i},
                        {"wireId", num(*m.def, "wireId")},
                        {"name", str(*m.def, "name")},
                        {"tier", str(*m.def, "tier")},
                        {"hp", m.hp},
                        {"maxHp", m.maxHp},
                        {"weakness", w.first},
                        {"glowing", m.hp > 0 && w.second},
                        {"frozen", m.hp > 0 && m.freezeUntil > now},
                        {"poisoned", m.hp > 0 && m.poison && now <= m.poison->until},
                        {"marked", m.hp > 0 && m.markPct > 0},
                        {"setups", m.hp > 0 ? m.chains.label(now) : ""},
                        {"boss", str(*m.def, "tier") == "boss"},
                        {"phaseTwo", m.phaseTwo},
                        {"telegraph", active && active->monster == i ? active->json() : Json(nullptr)}});
    }
    Time at = held(now);
    for (const auto& s : seats) {
        Json hand = Json::array();
        for (size_t i = 0; i < min(s.deck.size(), size_t(num(raid(), "handSize"))); ++i) {
            auto c = find_def(balance.at("cards"), s.deck[i]);
            if (!c)
                throw std::invalid_argument("Unknown card: " + s.deck[i]);
            hand.push_back(num(*c, "wireId"));
        }
        Time down =
            !s.unconscious() ? 0 : (s.away || between() ? s.paused : max<Time>(1, s.unconsciousUntil - now));
        heroes.push_back(
            {{"id", s.id},
             {"classId", s.cls},
             {"powerMilli", power(s, at)},
             {"hand", std::move(hand)},
             {"hp", s.hp},
             {"maxHp", s.maxHp},
             {"downMs", down},
             {"regenTicks", s.hp > 0 ? s.protection.ticks : 0},
             {"ward", s.hp > 0 && s.protection.wardEnd > at ? s.protection.ward : 0},
             {"blocking", s.block > at},
             {"dodging", s.dodge > at},
             {"guardedBy", s.guardUntil > at ? nullable(s.guard) : Json(nullptr)},
             {"taunting", s.taunt > at},
             {"life", s.dead            ? "DEAD"
                      : s.unconscious() ? "UNCONSCIOUS"
                                        : "UP"},
             {"reviveWindowMs", reviveWindow()},
             {"away", s.away},
             {"shieldMs", s.away ? max<Time>(0, ms(raid(), "awayShieldMs") - (now - s.awaySince)) : 0},
             {"belt", s.belt},
             {"lastHitBy", s.lastHit},
             {"vote", nullable(s.vote)},
             {"interruptReady", s.interrupts < num(raid(), "interruptsPerRun")}});
    }
    for (const auto& l : items)
        loot.push_back({{"lootId", l.id},
                        {"itemWireId", num(*l.def, "wireId")},
                        {"name", str(*l.def, "name")},
                        {"claimedBy", nullable(l.owner)}});
    return {{"roomIndex", roomIndex},
            {"kind", kind},
            {"wing", wing()},
            {"monsters", std::move(foes)},
            {"cleared", cleared.has_value()},
            {"players", std::move(heroes)},
            {"loot", std::move(loot)},
            {"score", score},
            {"combos", combos},
            {"knockdowns", totalDowns},
            {"lost", lost},
            {"difficulty", difficulty},
            {"roomMsLeft", started ? max<Time>(0, startTime + clockLength() - cleared.value_or(now)) : 0},
            {"enraged", enraged},
            {"won", won},
            {"roomCount", roomCount()}};
}

Json Room::resultView(Time now) const {
    if (!results || lost || ended)
        return nullptr;
    auto& r = *results;
    auto j = r.values;
    Json heroes = Json::array();
    int needed = 0, ready = 0;
    for (const auto& s : seats) {
        bool continued = r.continued.count(s.id) != 0;
        if (!s.away) {
            ++needed;
            ready += continued;
        }
        heroes.push_back({{"id", s.id},
                          {"classId", s.cls},
                          {"room", r.room.value(s.id, Stats{}.json())},
                          {"run", r.run.value(s.id, Stats{}.json())},
                          {"continued", continued},
                          {"away", s.away}});
    }
    j["heroes"] = std::move(heroes);
    j["needed"] = needed;
    j["ready"] = ready;
    j["msLeft"] = r.last ? 0 : max<Time>(0, r.opened + ms(raid(), "resultsTimeoutMs") - now);
    return j;
}

void Room::checkClear(Time now) {
    if (cleared || monsters.empty() ||
        std::any_of(monsters.begin(), monsters.end(), [](const Monster& m) { return m.hp > 0; }))
        return;
    cleared = now;
    tell.reset();
    bool boss = kind == "boss";
    if (boss)
        while (!heals.empty())
            resolve(heals.front(), "MISSED");
    int before = score;
    if (!roomDowns)
        addPoints(num(balance.at("scoring"), "cleanRoom"));
    emit("RoomCleared", {{"roomIndex", roomIndex}, {"clean", roomDowns == 0}, {"points", score - before}});
    if (kind == "treasure") {
        const auto& treasure = balance.at("treasure");
        for (auto& s : seats)
            if (!s.dead)
                heal(s, num(treasure, "partyHealPct"), std::nullopt, std::nullopt);
        int count = int(rng.between(num(treasure, "lootMin"), num(treasure, "lootMax")));
        const auto& drops = array(balance, "loot");
        for (int i = 0; i < count && !drops.empty(); ++i) {
            auto& d = drops.at(rng.below(drops.size()));
            items.push_back({nextLoot++, &d, std::nullopt});
            emit("LootDropped", {{"lootId", items.back().id}, {"itemWireId", num(d, "wireId")}});
        }
    }
    if (boss && std::none_of(seats.begin(), seats.end(), [](const Seat& s) { return s.dead; }))
        score += num(balance.at("scoring"), "fullClear");
    results.emplace();
    auto& r = *results;
    r.opened = now;
    r.last = boss;
    r.values = {{"roomIndex", roomIndex},
                {"kind", kind},
                {"wing", wing()},
                {"roomCount", roomCount()},
                {"roomPoints", score - initialScore},
                {"score", score},
                {"roomMs", now - startTime},
                {"runMs", now - runTime},
                {"combos", combos - initialCombos},
                {"runCombos", combos},
                {"lastRoom", boss}};
    r.room = r.run = Json::object();
    for (auto& s : seats) {
        r.room[s.id] = s.room.json();
        r.run[s.id] = s.run.json();
        s.room = {};
        if (!boss && s.unconscious() && !s.away)
            s.paused = max<Time>(1, s.unconsciousUntil - now);
    }
    initialScore = score;
    initialCombos = combos;
    emit("ResultsUpdated", {{"roomIndex", roomIndex}});
    if (boss) {
        won = true;
        heals.clear();
        emit("RaidWon", {{"score", score}});
    }
}
} // namespace raid
