#include "Tournament.hpp"

namespace rr::tournament {
namespace {
string wire_status(const J &obj) {
    auto s = str(obj, "status");
    for (auto &c : s)
        if (c >= 'A' && c <= 'Z')
            c = char(c - 'A' + 'a');
    return s;
}
J booth(const J &q, const J &ts, const J &es) {
    auto cmd = str(q, "action").substr(6);
    const auto &hero = q.at("hero");
    auto host = str(hero, "peerKey"), owned = str(q, "ownedTournament");
    const auto &balance = q.at("balance");
    auto now = q.at("now");
    J t = nullptr;
    for (const auto &v : ts)
        if (!is(v, "CANCELLED")) {
            if (!owned.empty()) {
                if (str(v, "tournamentId") == owned) {
                    t = v;
                    break;
                }
            } else if (str(v, "hostPeerKey") == host &&
                       (t.is_null() || num(v, "createdAtMs") > num(t, "createdAtMs")))
                t = v;
        }
    string id = str(t, "tournamentId");
    auto doc = [&](J body) {
        body["_id"] = {{"eventId", "dev"}, {"tournamentId", id}};
        body["updatedAt"] = now;
        return body;
    };
    if (cmd == "open") {
        need(t.is_null() || is(t, "DONE"));
        auto f = str(q, "format");
        need(f == "1v1" || f == "2v2", "Unknown tournament format");
        id = q.at("newId").get<string>();
        auto seed = num(q, "newSeed");
        need(!id.empty() && seed > 0 && seed <= INT32_MAX, "Missing tournament id or seed");
        return doc({{"v", 1},
                    {"format", f},
                    {"status", "registration"},
                    {"rules", q.at("rules")},
                    {"protocol", q.at("protocol")},
                    {"hostPeerKey", host},
                    {"hostName", str(hero, "name")},
                    {"tableLabel", str(hero, "tableLabel")},
                    {"eventName", str(hero, "eventName")},
                    {"seed", seed},
                    {"createdAt", now}});
    }
    if (t.is_null()) {
        need(cmd == "view");
        return object();
    }
    J v = registration_view(t, es), b = bracket_of(t), m = current(get(b, "matches"));
    bool compatible = get(t, "rules") == q.at("rules") && get(t, "protocol") == q.at("protocol");
    J host_fields = {{"hostPeerKey", host}, {"hostName", str(hero, "name")}};
    if (cmd == "view") {
        J ids = items(), corrections = nullptr;
        if (b.is_null())
            for (const auto &e : v.at("accepted"))
                ids.push_back(e.at("playerId"));
        else {
            for (const auto &[key, e] : b.at("entrants").items())
                ids.push_back(key);
            corrections = object();
            for (const auto &match : b.at("matches")) {
                auto key = str(match, "id");
                if (correctable(b, key))
                    corrections[key] = correction_sheet(b, key, words(true));
            }
        }
        return {{"id", id},
                {"hostPeerKey", get(t, "hostPeerKey")},
                {"compatible", compatible},
                {"status", wire_status(t)},
                {"board", reg_board(v, balance)},
                {"ladder", ladder(t, nullptr)},
                {"champion", champions_line(t, words(true))},
                {"current", get(m, "id")},
                {"phase", m.is_null() ? J(nullptr) : J(wire_status(m))},
                {"seats", m.is_null() ? J(nullptr) : seats(b, str(m, "id"))},
                {"stageSeed", m.is_null() ? J(nullptr) : J(stage_seed(b, str(m, "id")))},
                {"entrants", ids},
                // The frozen bracket's people by player id (name, class, portrait), for the bracket's portraits.
                {"people", b.is_null() ? J(nullptr) : b.at("entrants")},
                {"format", format(t)},
                {"corrections", corrections}};
    }
    need(get(q, "id") == id);
    if (cmd == "cancel")
        return doc({{"status", "cancelled"}});
    need(compatible, "This tournament requires a different game version");
    if (cmd == "adoptRegistration") {
        need(is(t, "REGISTRATION"));
        return doc(host_fields);
    }
    if (cmd == "remove") {
        need(is(t, "REGISTRATION"));
        return doc({{"removed", {{q.at("entrant").get<string>(), now}}}});
    }
    if (cmd == "start") {
        auto frozen = freeze(v, balance);
        need(!frozen.is_null(), "The bracket is no longer full.");
        auto entrants = frozen.at("entrants"), teams = frozen.at("teams");
        for (auto &e : entrants)
            e.erase("playerId");
        for (auto &tm : teams)
            tm.erase("id");
        J matches = object();
        for (const auto &item : frozen.at("matches"))
            matches[str(item, "id")] = write_match(item, true);
        J body = {{"status", "running"}, {"startedAt", now}, {"entrants", entrants}, {"matches", matches}};
        if (two(t))
            body["teams"] = teams;
        return doc(body);
    }
    need(!b.is_null(), "The bracket changed. Check this match again.");
    auto id_match = str(q, "match");
    auto side = num(q, "side", -1);
    auto op = cmd == "result" ? (side < 0 ? "replay" : "played") : cmd;
    auto delta = change(b, op, id_match, side < 0 ? J(nullptr) : J(side));
    J body = cmd == "resume" ? host_fields : object();
    if (cmd == "resume" && delta.is_null())
        return doc(body);
    need(!delta.is_null(), "The bracket changed. Check this match again.");
    for (const auto &item : delta.at("matches"))
        body["matches"][str(item, "id")] = write_match(item, false);
    if (!get(delta, "champion").is_null()) {
        body["champion"] = delta.at("champion");
        body["status"] = "done";
    }
    if (yes(delta, "reopen")) {
        body["champion"] = nullptr;
        body["status"] = "running";
    }
    return doc(body);
}
} // namespace
J desktop(const J &request) {
    J q = request;
    const auto &balance = q.at("balance");
    q["rules"] = balance.at("version");
    const auto &hero = get(q, "hero");
    auto action = str(q, "action"), player = str(q, "player");
    J ts = items(), es = items();
    for (const auto &raw : get(q, "tournaments")) {
        auto t = tournament_doc(raw);
        if (!t.is_null())
            ts.push_back(t);
    }
    for (const auto &raw : get(q, "entries")) {
        auto e = entry_doc(raw);
        if (!e.is_null())
            es.push_back(e);
    }
    if (action.rfind("booth/", 0) == 0)
        return booth(q, ts, es);
    if (action == "followHero" || action == "withdrawAll") {
        J out = items();
        if (action == "withdrawAll") {
            for (auto e : es)
                if (get(e, "playerId") == player && !yes(e, "withdrawn") &&
                    is(by(ts, "tournamentId", get(e, "tournamentId")), "REGISTRATION")) {
                    e["withdrawn"] = true;
                    out.push_back(write_entry(e));
                }
            return out;
        }
        for (const auto &t : ts) {
            if (!is(t, "REGISTRATION") || get(t, "rules") != q.at("rules") ||
                get(t, "protocol") != q.at("protocol"))
                continue;
            J prev = nullptr;
            for (const auto &e : es)
                if (get(e, "playerId") == player && get(e, "tournamentId") == get(t, "tournamentId") &&
                    !yes(e, "withdrawn"))
                    prev = e;
            if (prev.is_null() || get(prev, "rules") != get(t, "rules") ||
                get(prev, "protocol") != get(t, "protocol"))
                continue;
            J patch = object();
            bool dirty = false;
            for (auto k : {"heroId", "heroClass", "name", "portraitId"}) {
                patch[k] = get(hero, k);
                dirty |= get(prev, k) != patch[k];
            }
            if (!dirty)
                continue;
            auto v = registration_view(t, es);
            if (by(combined(v.at("accepted"), v.at("overLimit")), "playerId", player).is_null())
                continue;
            patch["_id"] = {{"tournamentId", t.at("tournamentId")}, {"playerId", player}};
            out.push_back(patch);
        }
        return out;
    }
    J cards = lobby(ts, es, q), t = by(ts, "tournamentId", str(q, "id"));
    if (t.is_null())
        return {{"lobby", cards}};
    auto v = registration_view(t, es),
         mine = phone_status(v, player, int(num(q, "rules")), int(num(q, "protocol")), balance);
    if (action == "view") {
        auto b = bracket_of(t), m = current(get(b, "matches"));
        J verdicts = nullptr, correction = nullptr;
        if (!b.is_null()) {
            verdicts = object();
            // Each side's team name and how the result came, for the phone's result and forfeit lines.
            auto team_name = [&](const J &match, const char *key) {
                auto id = get(match, key);
                return id.is_string() ? get(get(b.at("teams"), id.get<string>()), "name") : J(nullptr);
            };
            for (const auto &match : b.at("matches"))
                verdicts[str(match, "id")] = {{"status", wire_status(match)},
                                              {"winner", winner_team(match)},
                                              {"how", get(match, "how")},
                                              {"names", {team_name(match, "teamA"), team_name(match, "teamB")}}};
            // The booth changed my last result since the previous look (the caller passes that look's bracket).
            if (!get(q, "before").is_null())
                correction = ladder_extra({{"op", "correctionLine"},
                                           {"before", q.at("before")},
                                           {"b", b},
                                           {"player", player},
                                           {"text", words(false)}});
        }
        return {{"lobby", cards},
                {"board", reg_board(v, balance)},
                {"mine", mine},
                {"verdicts", verdicts},
                {"ladder", ladder(t, player)},
                {"seats", m.is_null() ? J(nullptr) : seats(b, str(m, "id"))},
                {"bracket", b},
                {"correction", correction},
                {"host", t.at("hostPeerKey")},
                {"status", wire_status(t)},
                {"format", format(t)}};
    }
    need(is(t, "REGISTRATION") && get(t, "rules") == q.at("rules") && get(t, "protocol") == q.at("protocol"));
    string code;
    if (action == "join") {
        need(yes(mine, "canPickTeam"));
        auto check = join_check(v, str(q, "team"), player).get<string>();
        need(check == "OK", join_line(check));
        code = normalized(str(q, "team"));
    } else if (action == "create") {
        need(yes(mine, "canCreateTeam"));
        code = new_codes(t, es, 1, num(q, "now"))[0].get<string>();
    } else if (action == "solo")
        need(yes(mine, "canPlaySolo") || yes(mine, "canLeaveTeam"));
    else if (action == "register")
        need(yes(mine, "canRegister") && !two(t));
    else if (action == "withdraw")
        need(yes(mine, "canWithdraw"));
    else
        throw std::invalid_argument("Unknown registration action");
    J prev = nullptr;
    for (const auto &e : es)
        if (get(e, "playerId") == player && get(e, "tournamentId") == get(t, "tournamentId")) {
            prev = e;
            break;
        }
    return write_entry(next_entry({{"previous", prev},
                                   {"tournamentId", t.at("tournamentId")},
                                   {"playerId", player},
                                   {"hero", hero},
                                   {"teamCode", code},
                                   {"withdrawn", action == "withdraw"},
                                   {"rules", q.at("rules")},
                                   {"protocol", q.at("protocol")},
                                   {"nowMs", q.at("now")},
                                   {"view", v},
                                   {"createsTeam", action == "create"}}));
}
} // namespace rr::tournament
