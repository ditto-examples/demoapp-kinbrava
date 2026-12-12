#include "Tournament.hpp"
#include "../Text.hpp"

namespace rr::tournament {
string normalized(const string &input) {
    auto code = rr_text::trim(input);
    for (auto &c : code)
        if (c >= 'a' && c <= 'z')
            c = char(c - 'a' + 'A');
    return code.size() == 4 && code.find_first_not_of("ACDEFHJKMNPRTUVWXY") == string::npos ? code : string{};
}
J fill(int count, bool doubles) {
    int n = std::max(count, 0), next = 32, smaller = 0;
    bool full = false;
    for (int size = doubles ? 4 : 2; size <= 32; size *= 2) {
        if (size < n)
            smaller = size;
        else {
            next = size;
            full = size == n;
            break;
        }
    }
    return {{"registered", n},
            {"full", full},
            {"nextSize", next},
            {"missing", std::max(0, next - n)},
            {"smallerSize", smaller ? J(smaller) : J(nullptr)},
            {"over", smaller ? n - smaller : 0},
            {"atCapacity", n >= 32}};
}
static J team(vector<string> ids, bool prebuilt) {
    std::sort(ids.begin(), ids.end());
    return {{"id", join(ids, "+")}, {"members", ids}, {"prebuilt", prebuilt}};
}
J split(const J &entries) {
    std::map<string, J> grouped;
    for (const auto &e : entries) {
        auto code = normalized(str(e, "teamCode"));
        if (!code.empty())
            grouped[code].push_back(e);
    }
    J teams = items(), rest = items(), demoted = items();
    std::set<string> used;
    auto place = [](const J &e) {
        return std::make_tuple(!yes(e, "creator"), num(e, "registeredAtMs"), str(e, "playerId"));
    };
    for (auto &[code, g] : grouped) {
        if (g.size() < 2)
            continue;
        std::stable_sort(g.begin(), g.end(), [&](const J &a, const J &b) { return place(a) < place(b); });
        auto a = str(g[0], "playerId"), b = str(g[1], "playerId");
        teams.push_back(team({a, b}, true));
        used.insert(a);
        used.insert(b);
        for (size_t i = 2; i < g.size(); ++i)
            demoted.push_back(g[i]["playerId"]);
    }
    for (const auto &e : entries)
        if (!used.count(str(e, "playerId")))
            rest.push_back(e);
    std::sort(rest.begin(), rest.end(), [](const J &a, const J &b) { return a["playerId"] < b["playerId"]; });
    std::sort(teams.begin(), teams.end(), [](const J &a, const J &b) { return a["id"] < b["id"]; });
    std::sort(demoted.begin(), demoted.end());
    return {{"teams", teams}, {"rest", rest}, {"demoted", demoted}};
}
J pair_solos(J solos, int64_t seed) {
    need(solos.size() % 2 == 0, "Pairing needs an even number of players");
    std::stable_sort(solos.begin(), solos.end(),
                     [](const J &a, const J &b) { return a["playerId"] < b["playerId"]; });
    Random{uint64_t(seed)}.shuffle(solos);
    std::map<string, vector<string>> groups;
    for (const auto &e : solos)
        groups[str(e, "classId")].push_back(str(e, "playerId"));
    J out = items();
    while (true) {
        vector<string> classes;
        for (const auto &[cls, ids] : groups)
            if (!ids.empty())
                classes.push_back(cls);
        if (classes.empty())
            break;
        std::stable_sort(classes.begin(), classes.end(),
                         [&](const auto &a, const auto &b) { return groups[a].size() > groups[b].size(); });
        auto pop = [&](const string &cls) {
            auto &ids = groups[cls];
            auto id = ids.front();
            ids.erase(ids.begin());
            return id;
        };
        auto a = pop(classes[0]);
        auto b = pop(classes.size() > 1 ? classes[1] : classes[0]);
        out.push_back(team({a, b}, false));
    }
    return out;
}
J draw_teams(const J &entries, bool doubles, int64_t seed) {
    need(yes(fill(int(entries.size()),doubles),"full"),
        std::to_string(entries.size()) + " players do not fill a bracket");
    if (doubles) {
        auto s = split(entries);
        return {{"teams",combined(s.at("teams"),pair_solos(s.at("rest"),seed))},{"demoted",s.at("demoted")}};
    }
    J teams = items();
    for (const auto &e : entries) teams.push_back(team({str(e,"playerId")},false));
    std::sort(teams.begin(),teams.end(),[](const J &a,const J &b){return a.at("id") < b.at("id");});
    return {{"teams",teams},{"demoted",items()}};
}
static string match_id(int r, int i) {
    return "r" + std::to_string(r) + "m" + std::to_string(i);
}
J bracket_draw(J ids, int64_t seed) {
    const auto n = ids.size();
    need(n >= 2 && n <= 32 && (n & (n - 1)) == 0, "Bracket size must be a power of two from 2 to 32");
    std::sort(ids.begin(), ids.end());
    need(std::adjacent_find(ids.begin(), ids.end()) == ids.end(), "Team ids must be distinct");
    Random{uint64_t(seed)}.shuffle(ids);
    J out = items();
    for (int r = 1, count = int(n / 2); count; count /= 2, ++r)
        for (int i = 0; i < count; i++) {
            out.push_back({{"id", match_id(r, i)},
                           {"round", r},
                           {"index", i},
                           {"teamA", r == 1 ? ids[2 * i] : J(nullptr)},
                           {"teamB", r == 1 ? ids[2 * i + 1] : J(nullptr)},
                           {"status", "PENDING"},
                           {"how", nullptr},
                           {"winner", nullptr},
                           {"feedsMatch", count == 1 ? J(nullptr) : J(match_id(r + 1, i / 2))}});
        }
    return out;
}
static bool ready(const J &m) {
    return !is(m, "DONE") && !get(m, "teamA").is_null() && !get(m, "teamB").is_null();
}
J next_match(const J &matches) {
    J best = nullptr;
    for (const auto &m : matches)
        if (ready(m) && (best.is_null() || position(m) < position(best)))
            best = m;
    return best;
}
J current(const J &matches) {
    J best = nullptr;
    for (const auto &m : matches)
        if ((is(m, "CALLED") || is(m, "LIVE")) && (best.is_null() || position(m) < position(best)))
            best = m;
    return best;
}
J advance(J matches, const string &id, const J &winner, const J &how) {
    auto m = by(matches, "id", id);
    if (m.is_null() || !ready(m) || (winner != get(m, "teamA") && winner != get(m, "teamB")))
        return matches;
    for (auto &other : matches) {
        if (other["id"] == id) {
            other["winner"] = winner;
            other["how"] = how;
            other["status"] = "DONE";
        } else if (other["id"] == get(m, "feedsMatch"))
            other[num(m, "index") % 2 ? "teamB" : "teamA"] = winner;
    }
    return matches;
}
J champion(const J &matches) {
    for (const auto &m : matches)
        if (get(m, "feedsMatch").is_null() && is(m, "DONE"))
            return get(m, "winner");
    return nullptr;
}
J before(const J &matches, const J &team) {
    J mine = nullptr;
    for (const auto &m : matches)
        if (!is(m, "DONE") && (get(m, "teamA") == team || get(m, "teamB") == team) &&
            (mine.is_null() || position(m) < position(mine)))
            mine = m;
    if (mine.is_null())
        return nullptr;
    int n = 0;
    for (const auto &m : matches)
        if (!is(m, "DONE") && position(m) < position(mine))
            ++n;
    return n;
}
} // namespace rr::tournament
