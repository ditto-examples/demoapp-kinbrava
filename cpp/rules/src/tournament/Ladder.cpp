#include "Tournament.hpp"

namespace rr::tournament {
using std::to_string;
J estimate(int n, bool doubles, const J &balance) {
    if (n < (doubles ? 4 : 2) || n > 32 || (n & (n - 1)))
        return nullptr;
    const J arena = get(balance, "arena");
    int teams = n / (doubles ? 2 : 1), matches = teams - 1;
    int64_t minutes = std::max<int64_t>(
        5, (matches * (num(arena, "matchMs") + num(arena, "countdownMs") + 40000) + 150000) / 300000 * 5);
    return to_string(n) + " players · " + (doubles ? to_string(teams) + " teams · " : "") +
           to_string(matches) + (matches == 1 ? " match" : " matches") + " · about " + to_string(minutes) +
           " minutes";
}
J freeze(const J &v, const J &balance) {
    const J t = v.at("tournament"), accepted = v.at("accepted");
    if (!is(t, "REGISTRATION") || !yes(fill(int(accepted.size()), two(t)), "full"))
        return nullptr;
    J entrants = object(), teams = object(), ids = items();
    for (const auto &e : accepted) {
        string id = str(e, "playerId");
        J hero = object();
        for (auto k : {"playerId", "heroId", "heroClass", "portraitId", "deviceCode", "bot"})
            hero[k] = e.at(k);
        hero["name"] = hero_name(e, balance);
        entrants[id] = hero;
        if (!two(t))
            teams[id] = {{"id", id}, {"members", J::array({id})}, {"name", hero["name"]}};
    }
    if (two(t)) {
        auto drawn = pair_solos(take_entries(v.at("toPair")), seed_for(num(t, "seed"), "pair"));
        for (const auto &team : combined(v.at("teams"), drawn))
            teams[str(team, "id")] = named_team(team, accepted, balance);
    }
    for (const auto &[id, team] : teams.items())
        ids.push_back(id);
    return {{"entrants", entrants},
            {"teams", teams},
            {"matches", bracket_draw(ids, seed_for(num(t, "seed"), "draw"))},
            {"champion", nullptr},
            {"format", t.at("format")},
            {"seed", t.at("seed")}};
}
J bracket_of(const J &t) {
    if (!is(t, "RUNNING") && !is(t, "DONE"))
        return nullptr;
    const auto teams = get(t, "teams"), entrants = get(t, "entrants"), matches = get(t, "matches");
    size_t n = teams.size();
    if (n < 2 || n > 32 || (n & (n - 1)) || matches.size() != n - 1)
        return nullptr;
    std::set<string> members, ids, r1;
    int finals = 0;
    for (const auto &team : teams) {
        const auto players = get(team, "members");
        if (players.empty())
            return nullptr;
        for (const auto &p : players)
            if (!p.is_string() || !entrants.contains(p.get<string>()) ||
                !members.insert(p.get<string>()).second)
                return nullptr;
    }
    for (const auto &m : matches) {
        if (!ids.insert(str(m, "id")).second)
            return nullptr;
        auto feed = get(m, "feedsMatch");
        if (feed.is_null())
            ++finals;
        else {
            auto to = by(matches, "id", feed);
            if (to.is_null() || num(to, "round") != num(m, "round") + 1 ||
                num(to, "index") != num(m, "index") / 2)
                return nullptr;
        }
        for (auto k : {"teamA", "teamB", "winner"}) {
            auto who = get(m, k);
            if (!who.is_null() && (!who.is_string() || !teams.contains(who.get<string>())))
                return nullptr;
        }
        if (num(m, "round") == 1)
            for (auto k : {"teamA", "teamB"}) {
                auto who = get(m, k);
                if (!who.is_string() || !r1.insert(who.get<string>()).second)
                    return nullptr;
            }
    }
    if (finals != 1 || r1.size() != n)
        return nullptr;
    J b = object();
    for (auto k : {"entrants", "teams", "matches", "champion", "format", "seed"})
        b[k] = get(t, k);
    return b;
}
namespace {
J team(const J &b, const J &id) {
    return id.is_string() ? get(b.at("teams"), id.get<string>()) : J(nullptr);
}
J name(const J &b, const J &id) {
    return get(team(b, id), "name");
}
J champ(const J &b) {
    return get(b, "champion", champion(b.at("matches")));
}
J named_side(const J &b, const J &m, bool side_b, bool opponent) {
    auto who = name(b, get(m, side_b ? "teamB" : "teamA"));
    if (!who.is_null())
        return who;
    for (const auto &feeder : b.at("matches"))
        if (get(feeder, "feedsMatch") == get(m, "id") && (num(feeder, "index") % 2 == 1) == side_b) {
            auto x = name(b, get(feeder, "teamA")), y = name(b, get(feeder, "teamB"));
            if (!x.is_null() && !y.is_null())
                return string(opponent ? "the winner of " : "Winner of ") + x.get<string>() + " / " +
                       y.get<string>();
            break;
        }
    return opponent ? "an opponent still to be decided" : "To be decided";
}
string pair_text(string text, const string &a, const string &b) {
    return substitute(substitute(text, "{a}", a), "{b}", b);
}
int last_round(const J &b) {
    int n = 0;
    for (const auto &m : b.at("matches"))
        n = std::max(n, int(num(m, "round")));
    return n;
}
} // namespace
J lobby_line(const J &t) {
    if (!is(t, "RUNNING") && !is(t, "DONE"))
        return nullptr;
    J b = bracket_of(t);
    if (is(t, "DONE")) {
        auto c = b.is_null() ? J(nullptr) : name(b, champ(b));
        return c.is_null() ? "Over" : "Over · Champion: " + c.get<string>();
    }
    auto next = next_match(get(b, "matches"));
    if (next.is_null())
        return "Started";
    int last = last_round(b);
    return num(next, "round") == last
               ? "Started · the final"
               : "Started · round " + to_string(num(next, "round")) + " of " + to_string(last);
}
J champions_line(const J &t, const J &text) {
    auto b = bracket_of(t);
    if (b.is_null() || !is(t, "DONE"))
        return nullptr;
    for (const auto &m : b.at("matches"))
        if (get(m, "feedsMatch").is_null()) {
            auto w = get(m, "winner"), a = name(b, w),
                 z = name(b, get(m, w == get(m, "teamA") ? "teamB" : "teamA"));
            if (a.is_null() || z.is_null())
                return nullptr;
            return substitute(substitute(str(text, "championsLine"), "{team}", a.get<string>()), "{other}",
                              z.get<string>());
        }
    return nullptr;
}
J ladder(const J &t, const J &player, const J &text) {
    auto b = bracket_of(t);
    if (b.is_null())
        return nullptr;
    auto &matches = b.at("matches");
    bool host = player.is_null(), done = is(t, "DONE");
    J mine = nullptr;
    for (const auto &tm : b.at("teams"))
        if (has(tm.at("members"), player)) {
            mine = get(tm, "id");
            break;
        }
    auto my_match = [&](const J &m) {
        return !mine.is_null() && (get(m, "teamA") == mine || get(m, "teamB") == mine);
    };
    J upcoming = nullptr, lost = nullptr, on = nullptr, myon = nullptr, waiting = items(), chain = items();
    int last = last_round(b);
    for (const auto &m : matches) {
        if (is(m, "LIVE") || is(m, "CALLED")) {
            if (on.is_null())
                on = m;
            if (myon.is_null() && my_match(m))
                myon = m;
        } else
            waiting.push_back(m);
        if (!my_match(m))
            continue;
        if (num(m, "round") == 1 && chain.empty()) {
            J step = m;
            while (!step.is_null() && chain.size() < matches.size()) {
                chain.push_back(step.at("id"));
                if (is(step, "DONE") && get(step, "winner") != mine)
                    break;
                step = by(matches, "id", get(step, "feedsMatch"));
            }
        }
        if (!is(m, "DONE") && (upcoming.is_null() || position(m) < position(upcoming)))
            upcoming = m;
        if (is(m, "DONE") && get(m, "winner") != mine &&
            (lost.is_null() || num(m, "round") > num(lost, "round")))
            lost = m;
    }
    J next = done ? J(nullptr) : next_match(waiting), next_line = nullptr, champion_id = champ(b),
      champ_name = name(b, champion_id);
    if (!next.is_null())
        next_line = string(host ? "NEXT: " : "Next: ") + str(team(b, get(next, "teamA")), "name") +
                    " against " + str(team(b, get(next, "teamB")), "name");
    std::map<int, J> groups;
    J path = items();
    for (const auto &m : matches) {
        auto a = get(m, "teamA"), z = get(m, "teamB"), winner = get(m, "winner");
        J side = nullptr, tag = nullptr, line = nullptr;
        if (!winner.is_null()) {
            if (winner == a)
                side = "A";
            if (winner == z)
                side = "B";
        }
        if (is(m, "CALLED"))
            tag = "UP";
        if (is(m, "LIVE"))
            tag = "LIVE";
        if (is(m, "DONE") && get(m, "how") == "FORFEIT" && !winner.is_null() && !a.is_null() && !z.is_null())
            line = pair_text(str(text, "beatByForfeit"), name(b, winner).get<string>(),
                             name(b, winner == a ? z : a).get<string>());
        bool in_chain = has(chain, m.at("id"));
        J row = {{"id", m.at("id")},
                 {"a", named_side(b, m, false, false)},
                 {"b", named_side(b, m, true, false)},
                 {"winner", side},
                 {"next", m.at("id") == get(next, "id")},
                 {"mine", in_chain},
                 {"live", is(m, "LIVE")},
                 {"tag", tag},
                 {"line", line},
                 {"sideA", get(team(b, a), "members", items())},
                 {"sideB", get(team(b, z), "members", items())}};
        groups[int(num(m, "round"))].push_back(row);
        if (in_chain)
            path.push_back(row);
    }
    J rounds = items();
    for (const auto &[r, rows] : groups)
        rounds.push_back({{"title", r == last ? "FINAL" : "ROUND " + to_string(r)}, {"matches", rows}});
    if (host)
        return {{"title",
                 string("PVP TOURNAMENT · ") + (two(t) ? "2V2" : "1V1") + (done ? " · OVER" : " · STARTED")},
                {"championName", champ_name},
                {"nextLine", next_line},
                {"rounds", rounds}};
    J up = nullptr, now_line = nullptr, partner = nullptr;
    if (!myon.is_null()) {
        auto other = name(b, get(myon, get(myon, "teamA") == mine ? "teamB" : "teamA"));
        if (!other.is_null())
            up = {{"matchId", myon.at("id")},
                  {"live", is(myon, "LIVE")},
                  {"line", substitute(str(text, is(myon, "LIVE") ? "upLive" : "upCalled"), "{name}",
                                      other.get<string>())}};
    }
    for (const auto &m : matches)
        if (is(m, "LIVE") && get(m, "id") != get(myon, "id")) {
            auto a = name(b, get(m, "teamA")), z = name(b, get(m, "teamB"));
            if (!a.is_null() && !z.is_null())
                now_line = pair_text(str(text, "nowPlaying"), a.get<string>(), z.get<string>());
            break;
        }
    if (two(t) && !mine.is_null())
        for (const auto &p : team(b, mine).at("members").get<vector<string>>())
            if (p != player) {
                partner = "Your partner: " + str(b.at("entrants").at(p), "name");
                break;
            }
    string state, line;
    if (mine.is_null()) {
        state = done ? "OVER" : "NOT_IN";
        line = done ? "This tournament is over." : "This tournament has started. Follow the ladder below.";
    } else if (champion_id == mine) {
        state = "CHAMPION";
        line = two(t) ? "Your team is the champion!" : "You're the champion!";
    } else if (!upcoming.is_null()) {
        auto n = before(matches, mine).get<int>();
        state = "IN";
        line = "Your next match: " +
               (num(upcoming, "round") == last ? "the final" : "round " + to_string(num(upcoming, "round"))) +
               " against " + named_side(b, upcoming, get(upcoming, "teamA") == mine, true).get<string>() +
               ", " +
               (n == 0   ? "up next"
                : n == 1 ? "1 match from now"
                         : to_string(n) + " matches from now");
    } else if (!lost.is_null()) {
        state = "OUT";
        line = string(two(t) ? "Your team is" : "You're") + " out in " +
               (num(lost, "round") == last ? "the final" : "round " + to_string(num(lost, "round"))) +
               ". Thanks for playing!";
    } else {
        state = "NOT_IN";
        line = "This tournament has started. Follow the ladder below.";
        partner = nullptr;
        path = items();
        for (auto &r : rounds)
            for (auto &m : r.at("matches"))
                m["mine"] = false;
    }
    return {{"state", state},
            {"line", line},
            {"partnerLine", partner},
            {"nextLine", next_line},
            {"championLine", champ_name.is_null() ? J(nullptr) : J("Champion: " + champ_name.get<string>())},
            {"path", path},
            {"rounds", rounds},
            {"up", up},
            {"nowLine", now_line},
            {"canWatch", !on.is_null() && !mine.is_null() && myon.is_null() &&
                             !yes(b.at("entrants").at(player.get<string>()), "bot")}};
}
J ladder(const J &t, const J &player) {
    return ladder(t, player, words(false));
}
} // namespace rr::tournament
