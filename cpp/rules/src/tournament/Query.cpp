#include "Tournament.hpp"
#include "rrtournament.h"
#include <cstring>
namespace rr::tournament {
J query(const J &q) {
    const string op = str(q, "op");
    if (op.empty())
        return desktop(q);
    if (op == "hostRows" || op == "testAdvance" || op == "resumeCard" || op == "correctionLine")
        return ladder_extra(q);
    if (op == "staffPanel")
        return staff_panel(q);
    if (op == "words")
        return words(yes(q, "host"));
    if (op == "tournamentDoc")
        return tournament_doc(get(q, "raw"));
    if (op == "entryDoc")
        return entry_doc(get(q, "raw"));
    if (op == "writeEntry")
        return write_entry(q.at("entry"));
    if (op == "normalizeCode")
        return normalized(str(q, "code"));
    if (op == "makeCode") return make_code(q);
    if (op == "drawTeams") return draw_teams(q.at("entries"),two(q),num(q,"seed"));
    if (op == "fewestSameClass") {
        std::map<string,int> counts;
        int largest = 0;
        for (const auto &id : q.at("classes")) largest = std::max(largest,++counts[id.get<string>()]);
        return std::max(0,(2*largest-int(q.at("classes").size()))/2);
    }
    if (op == "bracketSizes") {
        J sizes = items();
        for (int size = two(q) ? 4 : 2; size <= 32; size *= 2) sizes.push_back(size);
        return sizes;
    }
    if (op == "matchCount") return num(q,"teams")-1;
    if (op == "fill")
        return fill(int(num(q, "count")), two(q));
    if (op == "fillLine")
        return fill_line(int(num(q, "count")), two(q));
    if (op == "draw")
        return bracket_draw(q.at("teams"), num(q, "seed"));
    if (op == "pairSolos")
        return pair_solos(q.at("entries"), num(q, "seed"));
    if (op == "split")
        return split(q.at("entries"));
    if (op == "before")
        return before(q.at("matches"), q.at("team"));
    if (op == "advance")
        return advance(q.at("matches"), str(q, "match"), q.at("winner"), q.at("how"));
    if (op == "champion")
        return champion(q.at("matches"));
    if (op == "next")
        return next_match(q.at("matches"));
    if (op == "seedFor")
        return seed_for(num(q, "seed"), str(q, "use"));
    if (op == "estimate")
        return estimate(int(num(q, "count")), two(q), q.at("balance"));
    if (op == "view")
        return registration_view(q.at("t"), q.at("entries"));
    if (op == "board")
        return reg_board(q.at("view"), q.at("balance"));
    if (op == "status")
        return phone_status(q.at("view"), str(q, "player"), int(num(q, "rules")), int(num(q, "protocol")),
                            q.at("balance"));
    if (op == "lobby")
        return lobby(q.at("tournaments"), q.at("entries"), q);
    if (op == "joinCheck")
        return join_check(q.at("view"), str(q, "code"), str(q, "player"));
    if (op == "joinLine") {
        auto s = join_line(str(q, "check"));
        return s.empty() ? J(nullptr) : J(s);
    }
    if (op == "newCodes")
        return new_codes(q.at("t"), q.at("entries"), int(num(q, "count")), num(q, "seed"));
    if (op == "nextEntry")
        return next_entry(q);
    if (op == "freeze")
        return freeze(q.at("view"), q.at("balance"));
    if (op == "bracket")
        return bracket_of(q.at("t"));
    if (op == "ladder")
        return ladder(q.at("t"), get(q, "player"), get(q, "text", words(false)));
    if (op == "championsLine")
        return champions_line(q.at("t"), get(q, "text", words(true)));
    if (op == "lobbyLine")
        return lobby_line(q.at("t"));
    if (op == "current")
        return current(q.at("b").at("matches"));
    if (op == "seats")
        return seats(q.at("b"), str(q, "match"));
    if (op == "stageSeed")
        return stage_seed(q.at("b"), str(q, "match"));
    if (op == "change")
        return change(q.at("b"), str(q, "cmd"), str(q, "match"), get(q, "side"), get(q, "how", "PLAYED"));
    if (op == "correctable")
        return correctable(q.at("b"), str(q, "match"));
    if (op == "correctionSheet")
        return correction_sheet(q.at("b"), str(q, "match"), get(q, "text", words(true)));
    if (op == "winnerTeam")
        return winner_team(by(q.at("b").at("matches"), "id", get(q, "match")));
    return screen_rule(q);
}
} // namespace rr::tournament
char *rr_tournament_query(const char *data, int32_t size) {
    using namespace rr::tournament;
    try {
        J response;
        try {
            need(data && size >= 0, "Missing tournament request");
            response["value"] = query(J::parse(data, data + size));
        } catch (const std::exception &ex) {
            response = {{"error", ex.what()}};
        }
        auto encoded = response.dump();
        char *result = new char[encoded.size() + 1];
        return static_cast<char *>(std::memcpy(result, encoded.c_str(), encoded.size() + 1));
    } catch (...) {
        return nullptr;
    }
}
void rr_tournament_free(char *result) {
    delete[] result;
}
