#include "Tournament.hpp"
#include <cmath>
#include <limits>

namespace rr::tournament {
namespace {
J integer(const J &x, const char *key, bool narrow = false) {
    J v = get(x, key);
    if (!v.is_number())
        return nullptr;
    // Preserve whole timestamps exactly on platforms where long double has 53 significant bits.
    int64_t n;
    if (v.is_number_unsigned()) {
        auto positive = v.get<uint64_t>();
        n = positive > uint64_t(INT64_MAX) ? INT64_MAX : static_cast<int64_t>(positive);
    } else if (v.is_number_integer()) {
        n = v.get<int64_t>();
    } else {
        const double number = v.get<double>();
        if (!std::isfinite(number) || std::floor(number) != number)
            return nullptr;
        if (number >= 0x1p63)
            n = INT64_MAX;
        else if (number <= -0x1p63)
            n = INT64_MIN;
        else
            n = static_cast<int64_t>(number);
    }
    if (narrow && (n < INT32_MIN || n > INT32_MAX))
        return nullptr;
    return n;
}
J word(const J &x, const char *key) {
    const J value = get(x, key);
    return value.is_string() ? value : J(nullptr);
}
string upper(string s) {
    for (char &c : s)
        if (c >= 'a' && c <= 'z')
            c = char(c - 'a' + 'A');
    return s;
}
string lower(string s) {
    for (char &c : s)
        if (c >= 'A' && c <= 'Z')
            c = char(c - 'A' + 'a');
    return s;
}
J decoded(const J &v, const char *k, std::initializer_list<string> words) {
    string s = str(v, k);
    return std::find(words.begin(), words.end(), s) == words.end() ? J(nullptr) : J(upper(s));
}
J map_field(const J &v, const char *k) {
    J map = get(v, k);
    return map.is_object() ? map : object();
}
} // namespace
J entry_doc(const J &raw) {
    J id = get(raw, "_id"), at = integer(raw, "registeredAt"), result = object();
    for (auto key : {"tournamentId", "playerId"}) {
        result[key] = word(id, key);
        if (result[key].is_null())
            return nullptr;
    }
    for (auto key : {"heroId", "name", "heroClass"}) {
        result[key] = word(raw, key);
        if (result[key].is_null())
            return nullptr;
    }
    result["portraitId"] = integer(raw, "portraitId", true);
    if (result["portraitId"].is_null() || at.is_null())
        return nullptr;
    result["registeredAtMs"] = at;
    auto team_at = integer(raw, "teamAt");
    result["teamAtMs"] = team_at.is_null() ? at : team_at;
    for (auto k : {"peerKey", "deviceCode", "teamCode"})
        result[k] = str(raw, k);
    for (auto k : {"withdrawn", "bot", "teamCreator"})
        result[k] = yes(raw, k);
    for (auto k : {"rules", "protocol"})
        result[k] = integer(raw, k, true);
    return result;
}
J write_entry(const J &e) {
    J doc = e;
    doc["_id"] = {{"tournamentId", e.at("tournamentId")}, {"playerId", e.at("playerId")}};
    doc["v"] = 1;
    doc["registeredAt"] = e.at("registeredAtMs");
    doc["teamAt"] = e.at("teamAtMs");
    for (auto k : {"tournamentId", "playerId", "registeredAtMs", "teamAtMs"})
        doc.erase(k);
    return doc;
}
J tournament_doc(const J &raw) {
    J id = get(raw, "_id"), t = object(), f = word(raw, "format");
    t["tournamentId"] = word(id, "tournamentId");
    t["createdAtMs"] = integer(raw, "createdAt");
    t["status"] = decoded(raw, "status", {"registration", "running", "done", "cancelled"});
    t["hostPeerKey"] = word(raw, "hostPeerKey");
    t["hostName"] = word(raw, "hostName");
    t["seed"] = integer(raw, "seed");
    for (const auto &v : t)
        if (v.is_null())
            return nullptr;
    if (f != "1v1" && f != "2v2")
        return nullptr;
    t["format"] = f == "1v1" ? "ONE_V_ONE" : "TWO_V_TWO";
    for (auto k : {"rules", "protocol"})
        t[k] = integer(raw, k, true);
    for (auto k : {"eventName", "tableLabel"})
        t[k] = str(raw, k);
    t["updatedAtMs"] = integer(raw, "updatedAt");
    if (t["updatedAtMs"].is_null())
        t["updatedAtMs"] = t["createdAtMs"];
    t["champion"] = word(raw, "champion");
    t["startedAtMs"] = integer(raw, "startedAt");
    t["removed"] = object();
    t["entrants"] = object();
    t["teams"] = object();
    t["matches"] = items();
    const J removed = map_field(raw, "removed");
    for (auto it = removed.begin(); it != removed.end(); ++it) {
        auto at = integer(removed, it.key().c_str());
        if (!at.is_null())
            t["removed"][it.key()] = at;
    }
    const J entrants = map_field(raw, "entrants");
    for (const auto &[player, e] : entrants.items()) {
        J p = integer(e, "portraitId", true);
        if (p.is_null() || word(e, "name").is_null() || word(e, "heroClass").is_null())
            continue;
        t["entrants"][player] = {{"playerId", player},  {"heroId", str(e, "heroId")},
                                 {"name", e["name"]},   {"heroClass", e["heroClass"]},
                                 {"portraitId", p},     {"deviceCode", str(e, "deviceCode")},
                                 {"bot", yes(e, "bot")}};
        if (f == "1v1")
            t["teams"][player] = {{"id", player}, {"members", J::array({player})}, {"name", e["name"]}};
    }
    if (f == "2v2") {
        const J teams = map_field(raw, "teams");
        for (const auto &[key, v] : teams.items()) {
            J members = get(v, "members");
            if (!members.is_array() || members.empty())
                continue;
            vector<string> names;
            for (const auto &p : members)
                if (p.is_string() && t["entrants"].contains(p.get<string>()))
                    names.push_back(str(t["entrants"][p.get<string>()], "name"));
            if (names.size() == members.size())
                t["teams"][key] = {
                    {"id", key}, {"members", members}, {"name", str(v, "name", join(names, " & "))}};
        }
    }
    const J matches = map_field(raw, "matches");
    for (const auto &[key, v] : matches.items()) {
        J r = integer(v, "round", true), i = integer(v, "index", true),
          s = decoded(v, "status", {"pending", "called", "live", "done"});
        if (r.is_null() || i.is_null() || s.is_null())
            continue;
        J m = {{"id", key},
               {"round", r},
               {"index", i},
               {"status", s},
               {"how", decoded(v, "how", {"played", "forfeit", "test"})}};
        for (auto k : {"teamA", "teamB", "winner", "feedsMatch"})
            m[k] = word(v, k);
        t["matches"].push_back(m);
    }
    std::stable_sort(t["matches"].begin(), t["matches"].end(),
                     [](const J &a, const J &b) { return position(a) < position(b); });
    return t;
}
J write_match(J m, bool compact) {
    m.erase("id");
    m["status"] = lower(str(m, "status"));
    if (!get(m, "how").is_null())
        m["how"] = lower(str(m, "how"));
    if (compact)
        for (auto it = m.begin(); it != m.end();) {
            if (it->is_null())
                it = m.erase(it);
            else
                ++it;
        }
    return m;
}
} // namespace rr::tournament
