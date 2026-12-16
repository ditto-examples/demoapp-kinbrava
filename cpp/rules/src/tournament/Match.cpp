#include "Tournament.hpp"

namespace rr::tournament {
int64_t seed_for(int64_t seed, const string &use) {
    uint64_t h = UINT64_C(0xcbf29ce484222325);
    for (unsigned char c : use)
        h = (h ^ c) * UINT64_C(0x100000001b3);
    auto value = Random{uint64_t(seed) ^ h}.next() >> 2;
    return value ? int64_t(value) : 1;
}
int stage_seed(const J &b, const string &id) {
    return int(seed_for(num(b, "seed"), "arena:" + id) & INT32_MAX);
}
J seats(const J &b, const string &id) {
    auto m = by(get(b, "matches"), "id", id);
    if (m.is_null())
        return nullptr;
    int n = two(b) ? 2 : 1;
    J out = items();
    for (int side = 0; side < 2; ++side) {
        auto team = get(get(b, "teams"), str(m, side ? "teamB" : "teamA"));
        auto members = get(team, "members");
        if (!members.is_array() || int(members.size()) != n)
            return nullptr;
        for (const auto &p : members) {
            const auto e = get(get(b, "entrants"), p.get<string>());
            if (e.is_null())
                return nullptr;
            out.push_back({{"slot", out.size()},
                           {"playerId", e["playerId"]},
                           {"name", e["name"]},
                           {"heroClass", e["heroClass"]},
                           {"portraitId", std::to_string(num(e, "portraitId"))},
                           {"bot", yes(e, "bot")},
                           {"team", side}});
        }
    }
    return out;
}
J winner_team(const J &m) {
    auto w = get(m, "winner");
    if (!is(m, "DONE") || w.is_null())
        return nullptr;
    return w == get(m, "teamA") ? J(0) : w == get(m, "teamB") ? J(1) : J(nullptr);
}
bool correctable(const J &b, const string &id) {
    auto m = by(get(b, "matches"), "id", id);
    if (!is(m, "DONE") || get(m, "winner").is_null() || get(m, "teamA").is_null() ||
        get(m, "teamB").is_null())
        return false;
    auto fed = get(m, "feedsMatch");
    if (fed.is_null())
        return true;
    auto other = by(get(b, "matches"), "id", fed);
    return is(other, "PENDING") || is(other, "CALLED");
}
J change(const J &b, const string &cmd, const string &id, const J &side, const J &how) {
    auto matches = get(b, "matches", items()), m = by(matches, "id", id);
    auto changed = [](const J &rows, const J &champ = nullptr, bool reopen = false) -> J {
        return {{"matches", rows}, {"champion", champ}, {"reopen", reopen}};
    };
    if (cmd == "resume") {
        J rows = items();
        for (auto e : matches)
            if (is(e, "LIVE")) {
                e["status"] = "CALLED";
                rows.push_back(e);
            }
        return rows.empty() ? J(nullptr) : changed(rows);
    }
    if (cmd == "next") {
        if (!current(matches).is_null())
            return nullptr;
        m = next_match(matches);
        if (m.is_null() || seats(b, str(m, "id")).is_null())
            return nullptr;
        m["status"] = "CALLED";
        return changed(J::array({m}));
    }
    if (m.is_null())
        return nullptr;
    if (cmd == "live" || cmd == "replay" || cmd == "restart") {
        if (!is(m, cmd == "live" ? "CALLED" : "LIVE"))
            return nullptr;
        m["status"] = cmd == "live" ? "LIVE" : "CALLED";
        return changed(J::array({m}));
    }
    if (cmd == "correct") {
        if (!correctable(b, id) || (!side.is_null() && side != 0 && side != 1))
            return nullptr;
        auto winner = side.is_null() ? J(nullptr) : get(m, side == 0 ? "teamA" : "teamB");
        auto fed = get(m, "feedsMatch");
        if (!winner.is_null() && winner == get(m, "winner")) {
            if (how == "PLAYED" || how == get(m, "how"))
                return nullptr;
            m["how"] = how;
            return changed(J::array({m}), fed.is_null() ? winner : J(nullptr));
        }
        m["winner"] = winner;
        m["how"] = winner.is_null() ? J(nullptr) : how;
        if (winner.is_null())
            m["status"] = "PENDING";
        J rows = J::array({m});
        if (!fed.is_null()) {
            auto next = by(matches, "id", fed);
            next[num(m, "index") % 2 ? "teamB" : "teamA"] = winner;
            if (is(next, "CALLED"))
                next["status"] = "PENDING";
            rows.push_back(next);
        }
        return changed(rows, fed.is_null() ? winner : J(nullptr), fed.is_null() && winner.is_null());
    }
    bool forfeiting = cmd == "forfeit";
    if (cmd != "played" && !forfeiting)
        return nullptr;
    if (!is(m, "LIVE") && !(forfeiting && is(m, "CALLED")))
        return nullptr;
    if (side != 0 && side != 1)
        return nullptr;
    auto winner = get(m, (side == 0) != forfeiting ? "teamA" : "teamB");
    if (winner.is_null())
        return nullptr;
    auto after = advance(matches, id, winner, forfeiting ? "FORFEIT" : "PLAYED");
    if (matches == after)
        return nullptr;
    J diff = items();
    for (size_t i = 0; i < after.size(); ++i)
        if (matches[i] != after[i])
            diff.push_back(after[i]);
    return changed(diff, get(b, "champion").is_null() ? champion(after) : J(nullptr));
}
string substitute(string text, const string &key, const string &value) {
    size_t at = 0;
    while ((at = text.find(key, at)) != string::npos) {
        text.replace(at, key.size(), value);
        at += value.size();
    }
    return text;
}
J correction_sheet(const J &b, const string &id, const J &text) {
    if (!correctable(b, id))
        return nullptr;
    const auto s = seats(b, id);
    if (s.is_null())
        return nullptr;
    vector<string> names[2];
    for (const auto &e : s)
        names[num(e, "team")].push_back(str(e, "name"));
    string a = join(names[0], " & "), z = join(names[1], " & ");
    auto m = by(get(b, "matches"), "id", id);
    bool final = get(m, "feedsMatch").is_null();
    string wins = str(text, two(b) ? "changeTeamWins" : "changeWins");
    string confirm = str(text, two(b) ? (final ? "changeConfirmTeamFinalWins" : "changeConfirmTeamWins")
                                      : (final ? "changeConfirmFinalWins" : "changeConfirmWins"));
    J rows = items();
    for (int i = 0; i < 2; ++i) {
        auto render = [&](string message) {
            return substitute(substitute(message, "{name}", i ? z : a), "{team}", i ? z : a);
        };
        rows.push_back({{"team", i},
                        {"label", render(wins)},
                        {"confirmTitle", str(text, "changeConfirmTitle")},
                        {"confirmMessage", render(confirm)},
                        {"current", i == winner_team(m)}});
    }
    rows.push_back({{"team", nullptr},
                    {"label", str(text, "changeAgain")},
                    {"confirmTitle", str(text, "changeConfirmTitle")},
                    {"confirmMessage", str(text, "changeConfirmAgain")},
                    {"current", false}});
    return {{"title", substitute(substitute(str(text, "changeTitle"), "{a}", a), "{b}", z)},
            {"options", rows}};
}
} // namespace rr::tournament
