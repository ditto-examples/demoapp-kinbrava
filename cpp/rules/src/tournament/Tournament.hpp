#pragma once

#include "../../third_party/nlohmann/json.hpp"
#include <algorithm>
#include <array>
#include <cstdint>
#include <map>
#include <set>
#include <stdexcept>
#include <string>
#include <tuple>
#include <vector>

namespace rr::tournament {
using J = nlohmann::json;
using std::string;
using std::vector;

inline J items() {
    return J::array();
}
inline J object() {
    return J::object();
}
inline J get(const J &x, const string &k, J fallback = nullptr) {
    auto it = x.find(k);
    return it != x.end() && !it->is_null() ? *it : fallback;
}
inline string str(const J &x, const string &k, const string &fallback = {}) {
    auto it = x.find(k);
    return it != x.end() && it->is_string() ? it->get<string>() : fallback;
}
inline int64_t num(const J &x, const string &k, int64_t fallback = 0) {
    auto it = x.find(k);
    return it != x.end() && it->is_number_integer() ? it->get<int64_t>() : fallback;
}
inline bool yes(const J &x, const string &k) {
    return get(x, k) == true;
}
inline bool has(const J &list, const J &value) {
    return std::find(list.begin(), list.end(), value) != list.end();
}
inline J by(const J &list, const string &key, const J &id) {
    for (const auto &x : list)
        if (get(x, key) == id)
            return x;
    return nullptr;
}
inline void need(bool ok, const string &message = "The tournament changed") {
    if (!ok)
        throw std::invalid_argument(message);
}
inline J combined(J a, const J &b) {
    for (const auto &e : b)
        a.push_back(e);
    return a;
}
inline string join(const vector<string> &parts, const string &separator) {
    string out;
    for (size_t i = 0; i < parts.size(); ++i) {
        if (i)
            out += separator;
        out += parts[i];
    }
    return out;
}
inline string format(const J &t) {
    return str(t, "format") == "TWO_V_TWO" ? "2v2" : "1v1";
}
inline bool two(const J &t) {
    return format(t) == "2v2";
}
inline bool is(const J &t, const string &status) {
    return str(t, "status") == status;
}
inline auto position(const J &m) {
    return std::make_pair(num(m, "round"), num(m, "index"));
}
struct Random {
    uint64_t state;
    uint64_t next() {
        uint64_t z = (state += UINT64_C(0x9e3779b97f4a7c15));
        z = (z ^ (z >> 30)) * UINT64_C(0xbf58476d1ce4e5b9);
        z = (z ^ (z >> 27)) * UINT64_C(0x94d049bb133111eb);
        return z ^ (z >> 31);
    }
    size_t bound(size_t n) {
        uint64_t limit = UINT64_MAX - UINT64_MAX % n, r;
        do {
            r = next();
        } while (r >= limit);
        return size_t(r % n);
    }
    void shuffle(J &list) {
        for (size_t i = list.size(); i > 1; --i)
            std::swap(list[i - 1], list[bound(i)]);
    }
};
string normalized(const string &code);
J fill(int count, bool two);
J split(const J &entries);
J make_code(const J &q);
J draw_teams(const J &entries, bool doubles, int64_t seed);
J pair_solos(J solos, int64_t seed);
J bracket_draw(J team_ids, int64_t seed);
J next_match(const J &matches);
J current(const J &matches);
J advance(J matches, const string &id, const J &winner, const J &how);
J champion(const J &matches);
J before(const J &matches, const J &team);
J seats(const J &b, const string &id);
J change(const J &b, const string &cmd, const string &match, const J &team, const J &how = "PLAYED");
bool correctable(const J &b, const string &id);
int stage_seed(const J &b, const string &id);
J registration_view(const J &t, const J &entries);
J next_entry(const J &q);
J reg_board(const J &v, const J &balance);
J lobby(const J &tournaments, const J &entries, const J &q);
J freeze(const J &v, const J &balance);
J ladder(const J &t, const J &player);
J correction_sheet(const J &b, const string &id, const J &texts);
J screen_rule(const J &q);
J query(const J &q);
int64_t seed_for(int64_t seed, const string &use);
string class_name(const string &id, const J &balance);
string hero_name(const J &entry, const J &balance);
J bracket_of(const J &t);
string fill_line(int count, bool doubles);
J join_check(const J &view, string code, const string &player);
J new_codes(const J &t, const J &entries, int count, int64_t seed);
J tournament_doc(const J &raw);
J entry_doc(const J &raw);
J write_entry(const J &e);
J write_match(J m, bool compact);
J desktop(const J &q);
string substitute(string text, const string &key, const string &value);
J estimate(int n, bool doubles, const J &balance);
J winner_team(const J &m);
J lobby_line(const J &t);
const J &words(bool host);
J named_team(const J &team, const J &live, const J &balance);
J take_entries(const J &live);
string join_line(const string &result);
J phone_status(const J &view, const string &player, int rules, int protocol, const J &balance);
J ladder(const J &t, const J &player, const J &text);
J champions_line(const J &t, const J &text);
J staff_panel(const J &q);
J ladder_extra(const J &q);
} // namespace rr::tournament
