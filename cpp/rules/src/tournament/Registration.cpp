#include "Tournament.hpp"
#include "../Text.hpp"

namespace rr::tournament {
using std::to_string;
namespace {
const char *full = "This tournament is full.";
bool blank(const string &s) {
    return rr_text::trim(s).empty();
}
auto place(const J &e) {
    return std::make_pair(num(e, "registeredAtMs"), str(e, "playerId"));
}
string bracket_name(int n, bool doubles) {
    return doubles ? to_string(n / 2) + " teams" : to_string(n);
}
J team_of(const J &teams, const J &id) {
    for (const auto &t : teams)
        if (has(get(t, "members"), id))
            return t;
    return nullptr;
}
J live_of(const J &v) {
    return combined(v.at("accepted"), v.at("overLimit"));
}
string reg_title(const J &t) {
    return two(t) ? "PVP TOURNAMENT · 2V2" : "PVP TOURNAMENT · 1V1";
}
struct TeamInfo {
    J all, counted;
    string code;
    bool demoted;
};
TeamInfo info(const J &v, const J &e, const J &all) {
    auto id = get(e, "playerId");
    return {team_of(all, id), team_of(v.at("teams"), id), normalized(str(e, "teamCode")),
            has(v.at("demoted"), id)};
}
} // namespace
J take_entries(const J &live) {
    J takers = items();
    for (const auto &e : live)
        takers.push_back({{"playerId", e.at("playerId")},
                          {"classId", e.at("heroClass")},
                          {"teamCode", e.at("teamCode")},
                          {"registeredAtMs", e.at("registeredAtMs")},
                          {"creator", yes(e, "teamCreator")}});
    return takers;
}
string class_name(const string &id, const J &balance) {
    auto name = str(by(get(balance, "classes"), "id", id), "name");
    return id.empty() || blank(name) ? "Hero" : name;
}
string hero_name(const J &e, const J &balance) {
    auto name = str(e, "name");
    return blank(name) ? class_name(str(e, "heroClass"), balance) : name;
}
J named_team(const J &team, const J &live, const J &balance) {
    J members = items();
    for (const auto &id : team.at("members"))
        members.push_back(by(live, "playerId", id));
    auto order = [&](const J &e) {
        return std::make_pair(yes(team, "prebuilt") && !yes(e, "teamCreator"), place(e));
    };
    std::stable_sort(members.begin(), members.end(),
                     [&](const auto &a, const auto &b) { return order(a) < order(b); });
    J ids = items();
    vector<string> names;
    for (const auto &e : members) {
        ids.push_back(e.at("playerId"));
        names.push_back(hero_name(e, balance));
    }
    return {{"id", team.at("id")}, {"members", ids}, {"name", join(names, " & ")}};
}
J registration_view(const J &t, const J &entries) {
    J accepted = items(), over = items(), teams = items(), solos = items(), demoted = items(), live = items();
    std::map<string, J> by_player;
    for (const auto &e : entries) {
        if (get(t, "rules").is_null() || get(t, "protocol").is_null() ||
            get(e, "tournamentId") != get(t, "tournamentId") || yes(e, "withdrawn") ||
            get(t, "removed").contains(str(e, "playerId")) || get(e, "rules") != get(t, "rules") ||
            get(e, "protocol") != get(t, "protocol"))
            continue;
        auto rank = [](const J &p) {
            J result = items();
            for (auto k : {"registeredAtMs", "teamAtMs", "heroId", "name", "heroClass", "portraitId",
                           "teamCode", "peerKey", "deviceCode", "bot", "teamCreator"})
                result.push_back(get(p, k));
            return result;
        };
        auto &chosen = by_player[str(e, "playerId")];
        if (chosen.is_null() || rank(e) > rank(chosen))
            chosen = e;
    }
    for (auto &[id, e] : by_player)
        live.push_back(e);
    std::sort(live.begin(), live.end(), [](const auto &a, const auto &b) { return place(a) < place(b); });
    for (const auto &e : live)
        (accepted.size() < 32 ? accepted : over).push_back(e);
    if (two(t)) {
        const J all = split(take_entries(live));
        demoted = all.at("demoted");
        for (const auto &tm : all.at("teams"))
            if (std::all_of(tm.at("members").begin(), tm.at("members").end(),
                            [&](const auto &id) { return !by(accepted, "playerId", id).is_null(); }))
                teams.push_back(tm);
        for (const auto &e : accepted)
            if (team_of(teams, e.at("playerId")).is_null())
                solos.push_back(e);
        std::sort(solos.begin(), solos.end(),
                  [](const auto &a, const auto &b) { return a.at("playerId") < b.at("playerId"); });
    }
    return {{"tournament", t}, {"accepted", accepted}, {"overLimit", over},
            {"teams", teams},  {"toPair", solos},      {"demoted", demoted}};
}
string fill_line(int count, bool doubles) {
    int n = std::clamp(count, 0, 32);
    if (!n)
        return "No one registered yet";
    auto f = fill(n, doubles);
    string head = to_string(n) + " registered · ", name = bracket_name(int(num(f, "nextSize")), doubles);
    if (yes(f, "full"))
        return head + "bracket of " + name + " ready" + (yes(f, "atCapacity") ? " · tournament full" : "");
    auto miss = num(f, "missing");
    return head + to_string(miss) + " more" + (doubles ? (miss == 1 ? " player" : " players") : "") +
           (miss == 1 ? " fills" : " fill") + " a bracket of " + name;
}
J join_check(const J &v, string typed, const string &player) {
    auto code = normalized(typed);
    if (code.empty()) {
        auto letters = rr_text::trim(typed);
        return letters.size() == 4 &&
                       letters.find_first_not_of("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ") ==
                           string::npos
                   ? "NO_SUCH_TEAM"
                   : "BAD_CODE";
    }
    int n = 0;
    for (const auto &e : live_of(v))
        if (normalized(str(e, "teamCode")) == code) {
            if (get(e, "playerId") == player)
                return "OWN_TEAM";
            ++n;
        }
    return n == 0 ? "NO_SUCH_TEAM" : n == 1 ? "OK" : "TEAM_FULL";
}
string join_line(const string &check) {
    if (check == "BAD_CODE")
        return "A team code is 4 letters.";
    if (check == "NO_SUCH_TEAM")
        return "No team with that code.";
    return check == "TEAM_FULL" ? "That team is already full." : "";
}
namespace {
string unique_code(Random &rng, std::set<string> &taken) {
    constexpr char alphabet[] = "ACDEFHJKMNPRTUVWXY";
    for (;;) {
        string code;
        for (int i = 0; i < 4; ++i) code += alphabet[rng.bound(sizeof(alphabet)-1)];
        if (taken.insert(code).second) return code;
    }
}
}
J make_code(const J &q) {
    auto taken = q.at("taken").get<std::set<string>>();
    Random rng{uint64_t(num(q,"state"))};
    std::set<string> valid;
    for (const auto &s : taken) if (!s.empty() && normalized(s) == s) valid.insert(s);
    need(valid.size() < 18*18*18*18, "No team codes available");
    string code = unique_code(rng,valid);
    return {{"code",code},{"state",int64_t(rng.state)}};
}
J new_codes(const J &t, const J &entries, int count, int64_t seed) {
    std::set<string> taken;
    for (const auto &e : entries)
        if (get(e, "tournamentId") == get(t, "tournamentId"))
            taken.insert(normalized(str(e, "teamCode")));
    taken.erase("");
    constexpr size_t capacity = 18*18*18*18;
    need(count <= 0 || size_t(count) <= capacity - taken.size(), "No team codes available");
    Random rng{uint64_t(seed)};
    J out = items();
    while (int(out.size()) < count) out.push_back(unique_code(rng,taken));
    return out;
}
J next_entry(const J &q) {
    J prev = get(q, "previous"), v = get(q, "view"), t = get(v, "tournament"), hero = q.at("hero");
    auto tid = q.at("tournamentId"), player = q.at("playerId");
    if (get(prev, "tournamentId") != tid || get(prev, "playerId") != player || yes(prev, "withdrawn"))
        prev = nullptr;
    string code = yes(q, "withdrawn") ? "" : normalized(str(q, "teamCode", str(prev, "teamCode")));
    bool same = !prev.is_null() && normalized(str(prev, "teamCode")) == code;
    int64_t floor = INT64_MIN, regmax = INT64_MIN, teammax = INT64_MIN;
    if (get(t, "tournamentId") == tid) {
        floor = num(t, "createdAtMs");
        for (const auto &e : live_of(v))
            if (e.at("playerId") != player) {
                regmax = std::max(regmax, num(e, "registeredAtMs"));
                if (!code.empty() && normalized(str(e, "teamCode")) == code)
                    teammax = std::max(teammax, num(e, "teamAtMs"));
            }
    }
    auto time = [&](int64_t highest) {
        return std::max({floor, num(q, "nowMs"), int64_t(uint64_t(highest) + 1)});
    };
    J e = {{"heroId", str(hero, "heroId")},
           {"heroClass", str(hero, "heroClass")},
           {"name", str(hero, "name")},
           {"portraitId", num(hero, "portraitId")},
           {"peerKey", str(hero, "peerKey")},
           {"deviceCode", str(hero, "deviceCode")},
           {"tournamentId", tid},
           {"playerId", player},
           {"registeredAtMs", prev.is_null() ? time(regmax) : std::max(floor, num(prev, "registeredAtMs"))},
           {"withdrawn", yes(q, "withdrawn")},
           {"rules", q.at("rules")},
           {"protocol", q.at("protocol")},
           {"teamCode", code},
           {"teamAtMs", same ? std::max(floor, num(prev, "teamAtMs")) : time(teammax)},
           {"bot", false},
           {"teamCreator", !code.empty() && (yes(q, "createsTeam") || (same && yes(prev, "teamCreator")))}};
    return e;
}
J phone_status(const J &v, const string &player, int rules, int protocol, const J &balance) {
    const auto &t = v.at("tournament");
    const auto &accepted = v.at("accepted");
    const auto &over = v.at("overLimit");
    J live = live_of(v), me = by(live, "playerId", player);
    J s = {{"state", "CLOSED"},    {"teamState", "NONE"},   {"line", ""},
           {"teamLine", nullptr},  {"teamCode", ""},        {"canRegister", false},
           {"canWithdraw", false}, {"canLeaveTeam", false}, {"canPickTeam", false},
           {"canPlaySolo", false}, {"canCreateTeam", false}};
    if (!is(t, "REGISTRATION")) {
        s["line"] = is(t, "CANCELLED") ? "This tournament was cancelled."
                    : is(t, "RUNNING") ? "This tournament has started."
                                       : "This tournament is over.";
        return s;
    }
    if (get(t, "rules") != rules || get(t, "protocol") != protocol) {
        s["state"] = "NEEDS_UPDATE";
        s["canWithdraw"] = !me.is_null();
        s["line"] = me.is_null() ? "Update Rune Raid on this phone and the host to enter this tournament."
                                 : "This phone and the host run different versions of Rune Raid. Update both "
                                   "to play, or WITHDRAW to free your place.";
        return s;
    }
    if (get(t, "removed").contains(player)) {
        s["state"] = "REMOVED";
        s["line"] = "The organiser removed your entry. Ask at the booth.";
        return s;
    }
    if (me.is_null()) {
        if (accepted.size() >= 32) {
            s["state"] = "FULL";
            s["line"] = full;
            return s;
        }
        s["line"] = two(t) ? "Pick a hero, then make a team, join one or play solo."
                           : "Pick a hero and press REGISTER.";
        s["state"] = "NOT_REGISTERED";
        s["canRegister"] = true;
        for (auto key : {"canPickTeam", "canPlaySolo", "canCreateTeam"})
            s[key] = two(t);
        return s;
    }
    bool counted = !by(accepted, "playerId", player).is_null();
    s["canWithdraw"] = true;
    s["state"] = counted ? "REGISTERED" : "FULL";
    if (counted)
        s["line"] = "You're in.";
    else {
        auto it =
            std::find_if(over.begin(), over.end(), [&](const auto &e) { return e.at("playerId") == player; });
        s["line"] = string(full) + " " +
                    (over.size() == 1
                         ? "You're next in line if a place opens."
                         : "You're number " + to_string(it - over.begin() + 1) + " in line if places open.");
    }
    if (!two(t))
        return s;
    auto tm = info(v, me, split(take_entries(live)).at("teams"));
    string state;
    if (tm.demoted) {
        state = "DEMOTED";
        s["teamLine"] = "That team is already full. You're registered solo.";
    } else if (!tm.all.is_null() && (!counted || !tm.counted.is_null())) {
        state = "TEAM";
        s["teamLine"] = "Team: " + str(named_team(tm.all, live, balance), "name");
    } else if (!tm.all.is_null()) {
        state = "PARTNER_ON_WAITING_LIST";
        s["teamLine"] = "Your partner is on the waiting list · code " + tm.code;
    } else if (!tm.code.empty()) {
        state = "WAITING_FOR_PARTNER";
        s["teamLine"] =
            "Waiting for your partner · code " + tm.code +
            (accepted.size() >= 32 ? " · The tournament is full: only a player already in the 32 can join you"
                                   : "");
    } else if (counted) {
        state = "SOLO";
        s["teamLine"] = "Solo: we'll pair you with another class if we can.";
    } else
        state = "NONE";
    bool waiting = state == "PARTNER_ON_WAITING_LIST" || state == "WAITING_FOR_PARTNER",
         holds = waiting || state == "TEAM";
    s["teamState"] = state;
    s["teamCode"] = holds ? tm.code : "";
    s["canLeaveTeam"] = holds;
    if (counted) {
        s["canPickTeam"] = state != "TEAM";
        s["canCreateTeam"] = state != "TEAM" && !waiting;
        s["canPlaySolo"] = state != "TEAM" && state != "SOLO";
    }
    return s;
}
J reg_board(const J &v, const J &balance) {
    const auto &t = v.at("tournament");
    const auto &accepted = v.at("accepted");
    const auto &solos = v.at("toPair");
    int n = int(accepted.size());
    bool doubles = two(t);
    J f = fill(n, doubles), live = live_of(v);
    string count = fill_line(n, doubles);
    if (!yes(f, "full") && !get(f, "smallerSize").is_null())
        count += ", or remove " + to_string(num(f, "over")) + " to play a bracket of " +
                 bracket_name(int(num(f, "smallerSize")), doubles);
    bool ready = is(t, "REGISTRATION") && yes(f, "full");
    J start = nullptr, teams_line = nullptr, solos_line = nullptr, rows = items();
    if (n && is(t, "REGISTRATION"))
        start = ready ? estimate(n, doubles, balance) : words(true).at("startLocked");
    if (n && doubles) {
        vector<string> parts;
        auto teams = v.at("teams").size();
        if (teams)
            parts.push_back(to_string(teams) + (teams == 1 ? " team ready" : " teams ready"));
        if (!solos.empty())
            parts.push_back(to_string(solos.size()) + (solos.size() == 1 ? " solo player" : " solo players") +
                            " (paired at the start)");
        teams_line = join(parts, " · ");
    }
    if (!solos.empty()) {
        std::map<string, int> counts;
        for (const auto &e : solos)
            ++counts[str(e, "heroClass")];
        vector<string> parts;
        for (const auto &c : get(balance, "classes")) {
            auto id = str(c, "id");
            if (counts.count(id)) {
                parts.push_back(to_string(counts[id]) + " " + str(c, "name"));
                counts.erase(id);
            }
        }
        int unknown = 0;
        for (const auto &[id, num] : counts)
            unknown += num;
        if (unknown)
            parts.push_back(to_string(unknown) + " Hero");
        solos_line = "Solos: " + join(parts, " · ");
    }
    J all = doubles ? split(take_entries(live)).at("teams") : items();
    for (const auto &e : live) {
        auto tm = info(v, e, all);
        bool over = rows.size() >= accepted.size();
        string team_name = tm.counted.is_null() ? "" : str(named_team(tm.counted, live, balance), "name"),
               line;
        if (doubles) {
            if (tm.demoted)
                line = "Solo (team was full)";
            else if (!tm.counted.is_null())
                line = "Team: " + team_name;
            else if (!tm.all.is_null())
                line = over ? "Team: " + str(named_team(tm.all, live, balance), "name")
                            : "Partner on the waiting list · " + tm.code;
            else if (!tm.code.empty())
                line = "Waiting for a partner · " + tm.code;
            else if (!over)
                line = "Solo";
        }
        if (over)
            line = string("Over the limit of 32") + (line.empty() ? "" : " · " + line);
        rows.push_back({{"playerId", e.at("playerId")},
                        {"name", hero_name(e, balance)},
                        {"classId", e.at("heroClass")},
                        {"portraitId", e.at("portraitId")},
                        {"bot", yes(e, "bot")},
                        {"teamLine", line},
                        {"overLimit", over},
                        {"className", class_name(str(e, "heroClass"), balance)},
                        {"teamId", str(tm.counted, "id")},
                        {"teamName", team_name}});
    }
    string status = is(t, "REGISTRATION") ? "REGISTRATION OPEN"
                    : is(t, "RUNNING")    ? "STARTED"
                    : is(t, "DONE")       ? "OVER"
                                          : "CANCELLED";
    return {{"title", reg_title(t) + " · " + status},
            {"countLine", count},
            {"teamsLine", teams_line},
            {"solosLine", solos_line},
            {"canStart", ready},
            {"startLine", start},
            {"rows", rows},
            {"steps", J::array({"Open Rune Raid on your phone", "Press TOURNAMENT",
                                doubles ? "Pick a hero, then CREATE A TEAM, JOIN A TEAM or PLAY SOLO"
                                        : "Pick a hero and press REGISTER"})}};
}
J lobby(const J &tournaments, const J &entries, const J &q) {
    auto player = str(q, "player");
    J fresh = items(), cards = items();
    std::map<string, std::pair<int64_t, string>> latest;
    for (const auto &t : tournaments) {
        if (num(t, "createdAtMs") < num(q, "now") - 86400000)
            continue;
        fresh.push_back(t);
        auto key = str(t, "hostPeerKey");
        auto stamp = std::make_pair(num(t, "createdAtMs"), str(t, "tournamentId"));
        if (!latest.count(key) || stamp > latest[key])
            latest[key] = stamp;
    }
    for (const auto &t : fresh) {
        if (is(t, "CANCELLED"))
            continue;
        auto id = str(t, "tournamentId"), host = str(t, "hostPeerKey");
        bool near = has(get(q, "peers"), host), mine = false, joinable = false;
        J line;
        if (is(t, "REGISTRATION")) {
            if (id != latest[host].second && !std::any_of(entries.begin(), entries.end(), [&](const auto &e) {
                    return e.at("tournamentId") == id && e.at("playerId") == player && !yes(e, "withdrawn");
                }))
                continue;
            auto v = registration_view(t, entries);
            mine = !by(live_of(v), "playerId", player).is_null();
            if (!near && !mine)
                continue;
            joinable = get(t, "rules") == q.at("rules") && get(t, "protocol") == q.at("protocol");
            line = joinable ? fill_line(int(v.at("accepted").size()), two(t)) : "Needs update";
        } else {
            mine = t.at("entrants").contains(player);
            if (!mine && (is(t, "DONE") || !near))
                continue;
            line = lobby_line(t);
            if (line.is_null())
                line = "Started";
        }
        vector<string> parts;
        for (auto k : {"tableLabel", "eventName"})
            if (!blank(str(t, k)))
                parts.push_back(str(t, k));
        cards.push_back({{"tournamentId", id},
                         {"format", t.at("format")},
                         {"title", reg_title(t)},
                         {"place", parts.empty() ? str(t, "hostName") : join(parts, " · ")},
                         {"line", line},
                         {"joinable", joinable},
                         {"mine", mine},
                         {"createdAtMs", t.at("createdAtMs")},
                         {"stage", t.at("status")}});
    }
    std::stable_sort(cards.begin(), cards.end(), [](const J &a, const J &b) {
        auto x = num(a, "createdAtMs"), y = num(b, "createdAtMs");
        return x == y ? str(a, "tournamentId") < str(b, "tournamentId") : x > y;
    });
    return cards;
}
} // namespace rr::tournament
