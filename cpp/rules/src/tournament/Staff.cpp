#include "Tournament.hpp"

namespace rr::tournament {
using std::to_string;
namespace {
std::array<string, 2> sides(const J &seats) {
    std::array<vector<string>, 2> names;
    for (const auto &seat : seats)
        names.at(num(seat, "team")).push_back(str(seat, "name"));
    return {join(names[0], " & "), join(names[1], " & ")};
}
string named(string text, const string &who) {
    return substitute(substitute(text, "{name}", who), "{team}", who);
}
int64_t seconds_up(int64_t ms) {
    return ms <= 0 ? 0 : ms / 1000 + (ms % 1000 > 0);
}
string clock_text(string text, int64_t ms) {
    auto seconds = seconds_up(ms);
    auto ss = to_string(seconds % 60);
    if (ss.size() == 1)
        ss = "0" + ss;
    return substitute(substitute(text, "{m}", to_string(seconds / 60)), "{ss}", ss);
}
J array_at(const J &values, int i) {
    return i >= 0 && values.is_array() && size_t(i) < values.size() ? values[i] : J(nullptr);
}
int health(const J &live, const J &seats, int side) {
    auto team = array_at(get(live, "teamPerMille"), side);
    if (team.is_number_integer())
        return std::clamp(team.get<int>() / 10, 0, 100);
    int64_t sum = 0;
    int count = 0;
    auto hp = get(live, "hpPerMille");
    for (const auto &seat : seats)
        if (num(seat, "team") == side) {
            auto share = array_at(hp, int(num(seat, "slot")));
            if (!share.is_number_integer())
                return 0;
            sum += share.get<int>();
            ++count;
        }
    return count ? int(std::clamp<int64_t>(sum / count / 10, 0, 100)) : 0;
}
string outcome_line(const J &outcome, const J &s, const J &b, const J &text) {
    auto win = get(outcome, "winnerTeam");
    if (win != 0 && win != 1)
        return str(text, "replayLine");
    bool forfeit = get(outcome, "how") == "FORFEIT";
    auto key = two(b) ? (forfeit ? "teamWinsByForfeit" : "teamWins") : (forfeit ? "winsByForfeit" : "wins");
    return named(str(text, key), sides(s)[win.get<int>()]);
}
} // namespace
J staff_panel(const J &q) {
    const auto &b = q.at("b");
    const auto &text = q.at("text");
    const auto &matches = b.at("matches");
    if (!get(b, "champion").is_null() || !champion(matches).is_null())
        return nullptr;
    auto live = get(q, "live"), outcome = get(live, "outcome"), saving = get(q, "saving"),
         last = get(q, "lastMatchId");
    bool locked = !saving.is_null();
    J status = locked ? get(text, saving == "SAVING" ? "saving" : "stillSaving") : J(nullptr);
    auto m = current(matches);
    J panel = {{"title", nullptr},
               {"seatLines", items()},
               {"button", nullptr},
               {"statusLine", status},
               {"forfeit", items()},
               {"restart", false},
               {"changeResult", last.is_string() && correctable(b, last.get<string>()) ? last : J(nullptr)},
               {"locked", locked}};
    if (m.is_null()) {
        auto next = next_match(matches);
        if (next.is_null() || seats(b, str(next, "id")).is_null())
            return nullptr;
        panel["button"] = "NEXT_MATCH";
        if (!locked && last.is_string() && !outcome.is_null()) {
            auto past = seats(b, last.get<string>());
            if (!past.is_null())
                panel["statusLine"] = outcome_line(outcome, past, b, text);
        }
        return panel;
    }
    auto roster = seats(b, str(m, "id"));
    if (roster.is_null())
        return nullptr;
    auto names = sides(roster);
    panel["title"] = substitute(substitute(str(text, "now"), "{a}", names[0]), "{b}", names[1]);
    bool ready = true, expired[2] = {};
    std::map<string, J> states;
    for (const auto &st : get(q, "seats"))
        states[str(st, "playerId")] = st;
    for (const auto &s : roster) {
        const auto &st = states[str(s, "playerId")];
        bool connected = st.is_null() || yes(st, "connected");
        bool bot = yes(s, "bot"), here = bot || yes(st, "ready");
        auto left = get(st, "noShowMsLeft");
        ready &= bot || (here && connected);
        expired[num(s, "team")] |= !here && left.is_number_integer() && left.get<int64_t>() <= 0;
        string line;
        if (bot)
            line = str(text, "seatBot");
        else if (!connected)
            line = str(text, "seatLost");
        else if (here)
            line = str(text, "seatReady");
        else if (left.is_null())
            line = str(text, "seatWaiting");
        else if (left.get<int64_t>() > 0)
            line = clock_text(str(text, "seatNoShow"), left.get<int64_t>());
        else
            line = clock_text(str(text, "seatWaited"), num(st, "waitedMs", 60000));
        panel["seatLines"].push_back(substitute(line, "{name}", str(s, "name")));
    }
    bool final = get(m, "feedsMatch").is_null();
    auto key = two(b) ? (final ? "forfeitTeamFinalMessage" : "forfeitTeamMessage")
                      : (final ? "forfeitFinalMessage" : "forfeitMessage");
    for (int i = 0; i < 2; ++i)
        panel["forfeit"].push_back(
            {{"team", i},
             {"label", named(str(text, two(b) ? "forfeitTeamButton" : "forfeitButton"), names[i])},
             {"title", named(str(text, two(b) ? "forfeitTeamTitle" : "forfeitTitle"), names[i])},
             {"message", substitute(str(text, key), "{other}", names[1 - i])},
             {"highlighted", expired[i]}});
    if (is(m, "CALLED")) {
        panel["button"] = ready ? "START_MATCH" : "START_MATCH_WAITING";
        if (!locked && yes(q, "restarted"))
            panel["statusLine"] = get(text, "restartedLine");
        else if (!locked && !outcome.is_null() && get(outcome, "winnerTeam").is_null())
            panel["statusLine"] = get(text, "replayLine");
    } else {
        panel["restart"] = true;
        panel["changeResult"] = nullptr;
        if (!locked && !live.is_null()) {
            if (!outcome.is_null())
                panel["statusLine"] = outcome_line(outcome, roster, b, text);
            else if (yes(live, "countdown"))
                panel["statusLine"] =
                    substitute(str(text, "startingIn"), "{n}", to_string(seconds_up(num(live, "msLeft"))));
            else {
                string line = clock_text(str(text, "liveLine"), num(live, "msLeft"));
                line = substitute(substitute(line, "{a}", names[0]), "{b}", names[1]);
                panel["statusLine"] = substitute(substitute(line, "{pa}", to_string(health(live, roster, 0))),
                                                 "{pb}", to_string(health(live, roster, 1)));
            }
        }
    }
    return panel;
}
J ladder_extra(const J &q) {
    const auto op = str(q, "op");
    if (op == "correctionLine") {
        const auto &now = q.at("b");
        auto before = get(q, "before"), me = get(q, "player"), mine = J(nullptr), last = J(nullptr);
        const auto &text = q.at("text");
        if (before.is_null())
            return nullptr;
        for (const auto &t : now.at("teams"))
            if (has(t.at("members"), me)) {
                mine = t.at("id");
                break;
            }
        if (mine.is_null())
            return nullptr;
        for (const auto &m : before.at("matches"))
            if (is(m, "DONE") && (get(m, "teamA") == mine || get(m, "teamB") == mine) &&
                (last.is_null() || position(last) < position(m)))
                last = m;
        if (last.is_null())
            return nullptr;
        auto m = by(now.at("matches"), "id", get(last, "id"));
        if (m.is_null())
            return nullptr;
        if (!is(m, "DONE"))
            return get(text, "resultReplay");
        auto winner = get(m, "winner");
        if (winner.is_null() || winner == get(last, "winner"))
            return nullptr;
        auto loser = get(m, winner == get(m, "teamA") ? "teamB" : "teamA");
        if (!loser.is_string())
            return nullptr;
        auto a = get(now.at("teams"), winner.get<string>()), z = get(now.at("teams"), loser.get<string>());
        if (a.is_null() || z.is_null())
            return nullptr;
        return substitute(substitute(str(text, "resultChanged"), "{a}", str(a, "name")), "{b}",
                          str(z, "name"));
    }
    auto b = get(q, "b");
    if (b.is_null())
        b = bracket_of(q.at("t"));
    if (b.is_null())
        return op == "hostRows" ? items() : J(nullptr);
    const auto &matches = b.at("matches");
    const auto &teams = b.at("teams");
    const auto &entrants = b.at("entrants");
    if (op == "hostRows") {
        J rows = items();
        for (const auto &m : matches)
            if (num(m, "round") == 1)
                for (auto k : {"teamA", "teamB"}) {
                    auto tm = get(teams, str(m, k));
                    for (const auto &p : tm.at("members")) {
                        const auto &e = entrants.at(p.get<string>());
                        auto name = str(tm, "name"), id = str(tm, "id");
                        rows.push_back({{"playerId", p},
                                        {"name", e.at("name")},
                                        {"classId", e.at("heroClass")},
                                        {"portraitId", e.at("portraitId")},
                                        {"bot", yes(e, "bot")},
                                        {"teamLine", two(b) ? "Team: " + name : ""},
                                        {"overLimit", false},
                                        {"className", class_name(str(e, "heroClass"), q.at("balance"))},
                                        {"teamId", two(b) ? id : ""},
                                        {"teamName", two(b) ? name : ""}});
                    }
                }
        return rows;
    }
    if (op == "testAdvance") {
        auto t = q.at("t");
        if (!is(t, "RUNNING"))
            return nullptr;
        auto count = num(q, "count");
        J after = matches;
        auto person = [&](const J &tid) {
            auto tm = teams.at(tid.get<string>());
            return std::any_of(tm.at("members").begin(), tm.at("members").end(), [&](const auto &p) {
                return !yes(entrants.at(p.template get<string>()), "bot");
            });
        };
        int played = 0;
        while (count < 0 || played < count) {
            auto m = next_match(after);
            if (m.is_null())
                break;
            auto a = get(m, "teamA"), z = get(m, "teamB");
            bool pa = person(a), pz = person(z);
            bool a_wins =
                pa != pz ? pa != yes(q, "botsWin")
                         : Random{uint64_t(seed_for(num(b, "seed"), "test:" + str(m, "id")))}.bound(2) == 0;
            after = advance(after, str(m, "id"), a_wins ? a : z, "TEST");
            ++played;
        }
        if (!played)
            return nullptr;
        J changed = items();
        for (size_t i = 0; i < matches.size(); ++i)
            if (matches[i] != after[i])
                changed.push_back(after[i]);
        return {{"matches", changed},
                {"champion", get(b, "champion").is_null() ? champion(after) : J(nullptr)},
                {"reopen", false}};
    }
    const auto &text = q.at("text");
    if (matches.empty() || !get(b, "champion").is_null() || !champion(matches).is_null())
        return nullptr;
    int rounds = 0;
    for (const auto &m : matches)
        rounds = std::max(rounds, int(num(m, "round")));
    auto m = current(matches);
    if (m.is_null())
        m = next_match(matches);
    string line = substitute(str(text, "resumeLine"), "{format}", str(text, two(b) ? "twoVTwo" : "oneVOne"));
    line = substitute(substitute(substitute(line, "{n}", to_string(entrants.size())), "{r}",
                                 to_string(num(m, "round", rounds))),
                      "{rounds}", to_string(rounds));
    J next = nullptr, a = get(teams, str(m, "teamA")), z = get(teams, str(m, "teamB"));
    if (!m.is_null() && !a.is_null() && !z.is_null())
        next = substitute(
            substitute(str(text, is(m, "LIVE") ? "resumeInterrupted" : "resumeNext"), "{a}", str(a, "name")),
            "{b}", str(z, "name"));
    return {{"title", text.at("resumeTitle")}, {"line", line}, {"next", next}};
}
} // namespace rr::tournament
